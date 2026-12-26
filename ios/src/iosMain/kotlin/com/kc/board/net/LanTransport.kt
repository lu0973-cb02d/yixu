package com.kc.board.net

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.kc.board.shared.table.TableGame
import java.io.toBytes
import kotlin.concurrent.AtomicInt
import kotlin.concurrent.Volatile
import kotlinx.cinterop.*
import platform.Foundation.*
import platform.darwin.NSObject
import platform.darwin.freeifaddrs
import platform.darwin.getifaddrs
import platform.darwin.ifaddrs
import platform.posix.*

/**
 * Rooms on the same Wi-Fi or hotspot, speaking exactly what the Android app does: the DNS-SD service `_kboard._tcp`
 * named `KB2-<code>-<letter>-<instance>`, and over TCP four bytes of length before each frame (zero as a keep-alive).
 * Everything here runs on the main thread except the blocking socket calls, which have threads of their own.
 */
internal class LanTransport(
    @Suppress("UNUSED_PARAMETER") context: Context, private val events: NearbyEvents,
    private val endpoints: (List<LanEndpoint>) -> Unit = {},
    private val warning: (String) -> Unit = {},
) : RoomTransport {
    private val main = Handler(Looper.getMainLooper())
    private var closing = false
    @Volatile private var server = -1
    private val links = LinkedHashSet<SocketLink>()
    private val directory = RoomDirectory<NSNetService>(events)
    private var browser: NSNetServiceBrowser? = null
    private var browsing: Browsing? = null
    private var published: NSNetService? = null
    private var publishing: Publishing? = null
    private var resolving: NSNetService? = null
    private var resolver: Resolving? = null

    private fun post(block: () -> Unit) { main.post { if (!closing) block() } }

    // ---------------------------------------------------------------- hosting

    override fun host(code: String, game: TableGame, instance: String, party: Boolean) {
        title = "KB2-$code-${if (party) PartyMarker.LAN else game.name.first()}-$instance"
        if (!openHost()) post { events.failure("未能监听 Wi-Fi / 热点端口，请检查网络连接") }
    }

    override fun retitle(code: String, game: TableGame, instance: String) {
        title = "KB2-$code-${game.name.first()}-$instance"
        val old = published ?: return
        old.delegate = null; old.stop()
        announce(title, old.port.toInt())
    }

    /** What the room is announced as. */
    private var title = ""

    /** Listens on a free port and announces the room there. */
    private fun openHost(): Boolean {
        val (socket, port) = listen() ?: return false
        server = socket
        endpoints(localEndpoints(port))
        announce(title, port)
        thread { welcome(socket) }
        return true
    }

    private fun welcome(socket: Int) {
        var aborted = 0
        while (true) {
            val peer = accept(socket, null, null)
            if (peer < 0) {
                val reason = errno
                // Closed by us: the number may already belong to another socket.
                if (server != socket) break
                if (reason == EINTR) continue
                if (reason == ECONNABORTED) {
                    // A guest who gives up while waiting in line gives this once. Again and again means that the system took
                    // the listener away, as it may while the phone is locked: the room then listens anew.
                    if (++aborted < 20) { usleep(50_000u); continue }
                    post { if (server == socket) listenAgain(socket) }
                } else post { events.failure("Wi-Fi / 热点连接已中断") }
                break
            }
            aborted = 0
            main.post { if (closing || links.size >= MAX_LINKS) platform.posix.close(peer) else attach(peer, true) }
        }
    }

    /** The port changes, so what is shown and announced for the room does too; guests already seated keep their links. */
    private fun listenAgain(old: Int) {
        server = -1
        platform.posix.close(old)
        published?.apply { delegate = null; stop() }
        if (!openHost()) events.failure("Wi-Fi / 热点连接已中断")
    }

    /** A dual-stack listener on a free port, so a guest may use either kind of address. */
    private fun listen(): Pair<Int, Int>? = memScoped {
        val socket = socket(AF_INET6, SOCK_STREAM, 0)
        if (socket < 0) return null
        option(socket, IPPROTO_IPV6, IPV6_V6ONLY, 0)
        val here = alloc<sockaddr_in6>()
        memset(here.ptr, 0, sizeOf<sockaddr_in6>().convert())
        here.sin6_len = sizeOf<sockaddr_in6>().convert()
        here.sin6_family = AF_INET6.convert()
        val size = alloc<socklen_tVar>().apply { value = sizeOf<sockaddr_in6>().convert() }
        if (bind(socket, here.ptr.reinterpret(), size.value) != 0 || listen(socket, 16) != 0 || getsockname(socket, here.ptr.reinterpret(), size.ptr) != 0) {
            platform.posix.close(socket); return null
        }
        socket to swap(here.sin6_port)
    }

    private fun announce(name: String, port: Int) {
        val service = NSNetService(domain = "", type = TYPE, name = name, port = port)
        val listener = Publishing { post { warning("Wi-Fi / 热点发现暂不可用，可通过邀请中的地址直连。请在系统设置中允许弈叙访问本地网络。") } }
        service.delegate = listener
        publishing = listener; published = service
        service.publish()
    }

    private class Publishing(val failed: () -> Unit) : NSObject(), NSNetServiceDelegateProtocol {
        override fun netService(sender: NSNetService, didNotPublish: Map<Any?, *>) = failed()
    }

    /** This phone's own addresses on Wi-Fi, a hotspot it shares or a cable; never the mobile network. */
    private fun localEndpoints(port: Int): List<LanEndpoint> = memScoped {
        val list = alloc<CPointerVar<ifaddrs>>()
        if (getifaddrs(list.ptr) != 0) return emptyList()
        val found = mutableListOf<Pair<Int, String>>()
        var at = list.value
        while (at != null) {
            val it = at.pointed
            val name = it.ifa_name?.toKString().orEmpty()
            val address = it.ifa_addr
            if (address != null && it.ifa_flags.toInt() and IFF_UP != 0 && it.ifa_flags.toInt() and IFF_LOOPBACK == 0 && isLanInterfaceName(name))
                numeric(address)?.let { text -> found += (if (':' !in text) 0 else if (!text.startsWith("fe80", true)) 1 else 2) to text }
            at = it.ifa_next
        }
        freeifaddrs(list.value)
        found.sortedBy { it.first }.mapNotNull { LanEndpoint.from(it.second, port) }.distinct().take(8)
    }

    // ---------------------------------------------------------------- finding

    override fun discover() {
        if (browser != null) return
        val listener = Browsing(
            found = { service -> if (!closing) seen(service) },
            lost = { service -> if (!closing) directory.lost(service.name) },
            failed = { if (!closing) events.failure("未能搜索房间。请连接同一 Wi-Fi，并在系统设置中允许弈叙访问本地网络。") },
        )
        browsing = listener
        browser = NSNetServiceBrowser().apply { delegate = listener; searchForServicesOfType(TYPE, "") }
    }

    private fun seen(service: NSNetService) {
        val m = NAME.find(service.name) ?: return
        val party = m.groupValues[2] == PartyMarker.LAN.toString()
        val game = TableGame.entries.firstOrNull { it.name.first().toString() == m.groupValues[2] }
        if (game == null && !party) return
        val room = NearbyRoom(m.groupValues[1], game?.roomTitle() ?: PartyMarker.TITLE, NearbyTransport.LAN, m.groupValues[3], party = party)
        directory.seen(service.name, room, service)
    }

    private class Browsing(val found: (NSNetService) -> Unit, val lost: (NSNetService) -> Unit, val failed: () -> Unit) :
        NSObject(), NSNetServiceBrowserDelegateProtocol {
        @ObjCSignatureOverride
        override fun netServiceBrowser(browser: NSNetServiceBrowser, didFindService: NSNetService, moreComing: Boolean) = found(didFindService)
        @ObjCSignatureOverride
        override fun netServiceBrowser(browser: NSNetServiceBrowser, didRemoveService: NSNetService, moreComing: Boolean) = lost(didRemoveService)
        override fun netServiceBrowser(browser: NSNetServiceBrowser, didNotSearch: Map<Any?, *>) = failed()
    }

    private class Resolving(val resolved: (NSNetService) -> Unit, val failed: () -> Unit) : NSObject(), NSNetServiceDelegateProtocol {
        private var done = false
        override fun netServiceDidResolveAddress(sender: NSNetService) { if (!done) { done = true; resolved(sender) } }
        override fun netService(sender: NSNetService, didNotResolve: Map<Any?, *>) { if (!done) { done = true; failed() } }
    }

    // ---------------------------------------------------------------- joining

    override fun connect(code: String, instance: String) {
        val service = directory.endpoint(code, instance) ?: return events.failure("房间已变化或房间码冲突，请重新搜索")
        val listener = Resolving(
            resolved = { target ->
                val addresses = target.addresses.orEmpty().mapNotNull { (it as? NSData)?.toBytes() }
                target.stop()
                if (!closing) {
                    stopDiscovery()
                    if (addresses.isEmpty()) events.failure("房间地址不可用") else dial(target.port.toInt()) { addresses.take(6) }
                }
            },
            failed = { if (!closing) events.failure("未能解析房间地址，请重试") },
        )
        resolver = listener; resolving = service
        service.delegate = listener
        service.resolveWithTimeout(6.0)
    }

    fun connectDirect(endpoint: LanEndpoint) {
        stopDiscovery()
        dial(endpoint.port) { written(endpoint) }
    }

    /** Tries each address (a raw sockaddr) in turn, four seconds each. */
    private fun dial(port: Int, addresses: () -> List<ByteArray>) = thread {
        for (address in addresses()) {
            val socket = open(address) ?: continue
            val there = address.usePinned { numeric(it.addressOf(0).reinterpret()) }?.let { LanEndpoint.from(it, port) }
            main.post {
                if (closing) platform.posix.close(socket)
                else { if (there != null) endpoints(listOf(there)); attach(socket, false) }
            }
            return@thread
        }
        post { events.failure("无法连接到房主，请核对地址和端口，确认双方的网络允许设备互通，并在系统设置中允许弈叙访问本地网络。") }
    }

    private fun open(address: ByteArray): Int? = address.usePinned { bytes ->
        val target = bytes.addressOf(0).reinterpret<sockaddr>()
        val socket = socket(target.pointed.sa_family.toInt(), SOCK_STREAM, 0)
        if (socket < 0) return null
        val flags = fcntl(socket, F_GETFL, 0)
        fcntl(socket, F_SETFL, flags or O_NONBLOCK)
        var ok = platform.posix.connect(socket, target, address.size.convert()) == 0
        if (!ok && errno == EINPROGRESS) memScoped {
            val wait = alloc<pollfd>().apply { fd = socket; events = POLLOUT.convert() }
            if (poll(wait.ptr, 1u, 4000) == 1) {
                val error = alloc<IntVar>()
                val size = alloc<socklen_tVar>().apply { value = sizeOf<IntVar>().convert() }
                ok = getsockopt(socket, SOL_SOCKET, SO_ERROR, error.ptr, size.ptr) == 0 && error.value == 0
            }
        }
        if (!ok) { platform.posix.close(socket); return null }
        fcntl(socket, F_SETFL, flags)
        socket
    }

    /** The raw addresses a written-out one stands for: a link-local IPv6 address is tried on every network this phone is on. */
    private fun written(endpoint: LanEndpoint): List<ByteArray> = memScoped {
        val hints = alloc<addrinfo>()
        memset(hints.ptr, 0, sizeOf<addrinfo>().convert())
        hints.ai_flags = AI_NUMERICHOST or AI_NUMERICSERV
        hints.ai_socktype = SOCK_STREAM
        val hosts = if (endpoint.host.startsWith("fe80", true) && '%' !in endpoint.host) lanInterfaces().map { endpoint.host + "%" + it } else listOf(endpoint.host)
        hosts.take(4).mapNotNull { host ->
            val out = alloc<CPointerVar<addrinfo>>()
            if (getaddrinfo(host, endpoint.port.toString(), hints.ptr, out.ptr) != 0) return@mapNotNull null
            val first = out.value?.pointed
            val bytes = first?.ai_addr?.reinterpret<ByteVar>()?.readBytes(first.ai_addrlen.toInt())
            freeaddrinfo(out.value)
            bytes
        }
    }

    private fun lanInterfaces(): List<String> = memScoped {
        val list = alloc<CPointerVar<ifaddrs>>()
        if (getifaddrs(list.ptr) != 0) return emptyList()
        val names = LinkedHashSet<String>()
        var at = list.value
        while (at != null) { at.pointed.ifa_name?.toKString()?.let { if (isLanInterfaceName(it)) names += it }; at = at.pointed.ifa_next }
        freeifaddrs(list.value)
        names.toList()
    }

    // ---------------------------------------------------------------- one connection

    private fun attach(socket: Int, hosting: Boolean) {
        option(socket, IPPROTO_TCP, TCP_NODELAY, 1)
        option(socket, SOL_SOCKET, SO_KEEPALIVE, 1)
        // Without this a write to a peer that has gone kills the app.
        option(socket, SOL_SOCKET, SO_NOSIGPIPE, 1)
        memScoped {
            val limit = alloc<timeval>().apply { tv_sec = 18; tv_usec = 0 }
            setsockopt(socket, SOL_SOCKET, SO_RCVTIMEO, limit.ptr, sizeOf<timeval>().convert())
        }
        val link = SocketLink(socket, if (hosting) 16 * 1024 else RoomWire.MAX_FRAME, hosting)
        links += link
        events.opened(link)
        link.start()
    }

    private inner class SocketLink(private val socket: Int, private val incomingLimit: Int, hosting: Boolean) : FlushingLink {
        private val guard = if (hosting) InboundGuard.forHost() else InboundGuard.forClient()
        private val ready = NSCondition()
        private val pending = ArrayDeque<ByteArray>()
        private var queued = 0
        private var draining = false
        private var alive = true
        /** Reader and writer; the socket number is given back only when neither can use it any more. */
        private val users = AtomicInt(2)

        private inline fun <T> locked(block: () -> T): T { ready.lock(); try { return block() } finally { ready.unlock() } }
        private fun leave() { if (users.decrementAndGet() == 0) platform.posix.close(socket) }

        fun start() {
            thread { write(); leave() }
            thread { read(); leave() }
        }

        private fun write() {
            while (true) {
                var last = false
                val frame = locked {
                    if (pending.isEmpty() && alive && !draining) ready.waitUntilDate(NSDate.dateWithTimeIntervalSinceNow(4.0))
                    if (!alive) return
                    val next = pending.removeFirstOrNull()
                    if (next != null) queued -= next.size else last = draining
                    next
                }
                if (last) { shutdown(socket, SHUT_WR); main.postDelayed({ close() }, 500); return }
                // Nothing to say for four seconds: an empty frame keeps the other side from giving up.
                if (!put(framed(frame ?: ByteArray(0)))) { main.post { close() }; return }
            }
        }

        private fun read() {
            while (true) {
                val size = take(4)?.let { WireReader(it).readInt() }
                if (size == null || size != 0 && size !in 4..incomingLimit) break
                val data = if (size == 0) null else take(size) ?: break
                val room = dispatchedSlots.let { !locked { waiting >= it } }
                if (!room) break
                locked { waiting++ }
                main.post {
                    locked { waiting-- }
                    if (closing || locked { !alive }) return@post
                    if (!guard.rate()) close()
                    else if (data != null && locked { !draining }) events.received(this, data)
                }
            }
            main.post { close() }
        }
        /** Frames read but not yet handled on the main thread. */
        private var waiting = 0
        private val dispatchedSlots = if (hosting) InboundGuard.HOST_PENDING else InboundGuard.CLIENT_PENDING

        private fun take(size: Int): ByteArray? {
            val out = ByteArray(size)
            var at = 0
            out.usePinned { while (at < size) {
                val n = recv(socket, it.addressOf(at), (size - at).convert(), 0)
                if (n > 0) at += n.toInt() else if (n == 0L || errno != EINTR) return null
            } }
            return out
        }
        private fun put(bytes: ByteArray): Boolean {
            var at = 0
            bytes.usePinned { while (at < bytes.size) {
                val n = platform.posix.send(socket, it.addressOf(at), (bytes.size - at).convert(), 0)
                if (n > 0) at += n.toInt() else if (n == 0L || errno != EINTR) return false
            } }
            return true
        }

        override fun send(bytes: ByteArray) {
            val full = locked {
                if (!alive || draining) return
                queued += bytes.size
                (queued > 1024 * 1024 || pending.size >= 128).also { if (!it) { pending.addLast(bytes); ready.signal() } }
            }
            if (full) close()
        }
        override fun closeAfterFlush() {
            locked { if (!alive || draining) return; draining = true; ready.signal() }
            // The writer closes when all is sent; this covers one stuck on a stalled connection.
            main.postDelayed({ close() }, 3000)
        }
        override fun close() {
            locked { if (!alive) return; alive = false; pending.clear(); ready.broadcast() }
            shutdown(socket, SHUT_RDWR)
            links.remove(this)
            post { events.closed(this) }
        }
    }

    // ---------------------------------------------------------------- ending

    private fun stopDiscovery() {
        browser?.apply { delegate = null; stop() }
        browser = null; browsing = null
        resolving?.apply { delegate = null; stop() }
        resolving = null; resolver = null
    }

    override fun close() {
        if (closing) return
        closing = true
        stopDiscovery()
        published?.apply { delegate = null; stop() }
        published = null; publishing = null
        val listening = server; server = -1
        if (listening >= 0) { shutdown(listening, SHUT_RDWR); platform.posix.close(listening) }
        links.toList().forEach { it.close() }
    }

    private companion object {
        const val TYPE = "_kboard._tcp."
        const val MAX_LINKS = RoomWire.MAX_MEMBERS + 2
        val NAME = Regex("^KB2-([0-9]{4})-([A-Z])-([a-f0-9]{14})(?: |\\(|$)")

        fun thread(block: () -> Unit) { NSThread { block() }.start() }
        fun swap(port: UShort): Int = (port.toInt() and 255 shl 8) or (port.toInt() ushr 8)
        fun option(socket: Int, level: Int, name: Int, on: Int) = memScoped {
            val value = alloc<IntVar>().apply { this.value = on }
            setsockopt(socket, level, name, value.ptr, sizeOf<IntVar>().convert())
        }
        /** An address written out, without the name of the network it is on. */
        fun numeric(address: CPointer<sockaddr>): String? = memScoped {
            val family = address.pointed.sa_family.toInt()
            if (family != AF_INET && family != AF_INET6) return null
            val text = allocArray<ByteVar>(NI_MAXHOST)
            val size = if (family == AF_INET) sizeOf<sockaddr_in>() else sizeOf<sockaddr_in6>()
            if (getnameinfo(address, size.convert(), text, NI_MAXHOST.convert(), null, 0u, NI_NUMERICHOST) != 0) return null
            text.toKString().substringBefore('%').removePrefix("::ffff:")
        }
    }
}
