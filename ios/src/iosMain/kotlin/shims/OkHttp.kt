@file:Suppress("PackageDirectoryMismatch", "CONFLICTING_OVERLOADS", "PARAMETER_NAME_CHANGED_ON_OVERRIDE")
package okhttp3

import com.kc.board.online.ServerCertificate
import kotlinx.cinterop.ObjCSignatureOverride
import java.io.IOException
import java.io.InterruptedIOException
import java.io.data
import java.io.toBytes
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException
import kotlin.concurrent.Volatile
import okio.ByteString
import okio.ByteString.Companion.toByteString
import platform.Foundation.*
import platform.Security.SecCertificateCopyData
import platform.Security.SecCertificateRef
import platform.Security.SecTrustCopyCertificateChain
import platform.Security.SecTrustRef
import platform.CoreFoundation.CFArrayGetValueAtIndex
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFRelease
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import platform.darwin.DISPATCH_TIME_FOREVER
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.NSObject
import platform.darwin.dispatch_after
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_semaphore_create
import platform.darwin.dispatch_semaphore_signal
import platform.darwin.dispatch_semaphore_wait
import platform.darwin.dispatch_time

// The part of OkHttp the app uses, on top of the iPhone's own URLSession.

class MediaType private constructor(internal val text: String) {
    companion object { fun String.toMediaType() = MediaType(this) }
}

class RequestBody private constructor(internal val bytes: ByteArray, internal val type: MediaType?) {
    companion object { fun String.toRequestBody(type: MediaType? = null) = RequestBody(encodeToByteArray(), type) }
}

class ResponseBody internal constructor(private val bytes: ByteArray) { fun string() = bytes.decodeToString() }

class Response internal constructor(val code: Int, val body: ResponseBody?) {
    val isSuccessful get() = code in 200..299
    inline fun <R> use(block: (Response) -> R): R = block(this)
}

class Request private constructor(
    internal val url: String, internal val method: String, internal val body: RequestBody?, internal val headers: Map<String, String>,
) {
    class Builder {
        private var url = ""
        private var method = "GET"
        private var body: RequestBody? = null
        private val headers = LinkedHashMap<String, String>()
        fun url(value: String) = apply { url = value }
        fun header(name: String, value: String) = apply { headers[name] = value }
        fun method(name: String, content: RequestBody?) = apply { method = name; body = content }
        fun post(content: RequestBody) = method("POST", content)
        fun build() = Request(url, method, body, headers.toMap())
    }

    internal fun native(timeoutMillis: Long): NSMutableURLRequest {
        val target = NSURL.URLWithString(url) ?: throw IOException("bad address")
        return NSMutableURLRequest(uRL = target).also { r ->
            r.setHTTPMethod(method)
            r.setTimeoutInterval(timeoutMillis / 1000.0)
            headers.forEach { (name, value) -> r.setValue(value, forHTTPHeaderField = name) }
            body?.let { b ->
                b.type?.let { r.setValue(it.text, forHTTPHeaderField = "Content-Type") }
                r.setHTTPBody(b.bytes.data())
            }
        }
    }
}

interface WebSocket {
    fun send(bytes: ByteString): Boolean
    /** Sends what is queued, then closes. */
    fun close(code: Int, reason: String?): Boolean
    fun cancel()
}

abstract class WebSocketListener {
    open fun onOpen(webSocket: WebSocket, response: Response) {}
    open fun onMessage(webSocket: WebSocket, text: String) {}
    open fun onMessage(webSocket: WebSocket, bytes: ByteString) {}
    open fun onClosing(webSocket: WebSocket, code: Int, reason: String) {}
    open fun onClosed(webSocket: WebSocket, code: Int, reason: String) {}
    open fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {}
}

class OkHttpClient private constructor(private val settings: Settings) {
    /** [line] (the connections and whom they trust) is shared by every client derived with [newBuilder]. */
    internal data class Settings(val line: Line = Line(null, null), val idle: Long = 10_000, val call: Long = 0, val ping: Long = 0)

    internal class Line(host: String?, pin: String?) {
        val watch = Watch(host, pin)
        val session by lazy {
            val config = NSURLSessionConfiguration.ephemeralSessionConfiguration.apply {
                HTTPCookieStorage = null
                URLCache = null
                waitsForConnectivity = false
            }
            NSURLSession.sessionWithConfiguration(config, watch, null)
        }
    }

    class Builder internal constructor(private var s: Settings) {
        constructor() : this(Settings())
        /** URLSession has one idle limit for connecting and reading; [readTimeout] is the one that counts. */
        fun connectTimeout(@Suppress("UNUSED_PARAMETER") n: Long, @Suppress("UNUSED_PARAMETER") unit: TimeUnit) = this
        fun readTimeout(n: Long, unit: TimeUnit) = apply { s = s.copy(idle = n * unit.millis) }
        fun callTimeout(n: Long, unit: TimeUnit) = apply { s = s.copy(call = n * unit.millis) }
        fun pingInterval(n: Long, unit: TimeUnit) = apply { s = s.copy(ping = n * unit.millis) }
        /** Trusts exactly the server [host] whose key has this fingerprint; the CA system plays no part. */
        fun pinned(host: String, pin: String) = apply { s = s.copy(line = Line(host, pin)) }
        fun build() = OkHttpClient(s)
    }

    private val watch get() = settings.line.watch
    private val session get() = settings.line.session

    /** Same servers and connections; only the limits differ. */
    fun newBuilder() = Builder(settings)
    fun newCall(request: Request) = Call(request)

    inner class Call internal constructor(private val request: Request) {
        /** Blocks until the answer is here; never called on the main thread. */
        fun execute(): Response {
            var (answer, problem) = once()
            // The handshake broke off, on a poor line or at a busy server. Nothing has been sent yet, so it is tried once more.
            if (answer == null && problem?.code == NSURLErrorSecureConnectionFailed && watch.refused == null) {
                handshakesRepeated++
                once().let { answer = it.first; problem = it.second }
            }
            return answer ?: throw problem.asException(watch.refused)
        }

        private fun once(): Pair<Response?, NSError?> {
            val done = dispatch_semaphore_create(0)
            var answer: Response? = null
            var problem: NSError? = null
            val native = request.native(settings.idle)
            val task = session.dataTaskWithRequest(native) { data, response, error ->
                problem = error
                if (error == null) answer = Response((response as? NSHTTPURLResponse)?.statusCode?.toInt() ?: 0, ResponseBody(data?.toBytes() ?: ByteArray(0)))
                dispatch_semaphore_signal(done)
            }
            task.resume()
            val limit = if (settings.call > 0) dispatch_time(DISPATCH_TIME_NOW, settings.call * 1_000_000) else DISPATCH_TIME_FOREVER
            if (dispatch_semaphore_wait(done, limit) != 0L) {
                task.cancel()
                throw InterruptedIOException("timeout")
            }
            return answer to problem
        }
    }

    fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket {
        // The limit also counts silence on an open socket, and a quiet room says nothing but a ping every 20 seconds.
        val native = request.native(maxOf(settings.idle, 60_000))
        val task = session.webSocketTaskWithRequest(native)
        task.setMaximumMessageSize(4L * 1024 * 1024)
        return Socket(watch, task, listener, settings.ping).also { watch.sockets[task.taskIdentifier] = it; task.resume() }
    }

    internal class Socket(val watch: Watch, val task: NSURLSessionWebSocketTask, val listener: WebSocketListener, val ping: Long) : WebSocket {
        private val lock = NSLock()
        private var waiting = 0
        private var closing = 0
        private var ended = false
        private var opened = false

        private inline fun <T> locked(block: () -> T): T { lock.lock(); try { return block() } finally { lock.unlock() } }

        override fun send(bytes: ByteString): Boolean {
            if (!locked { if (ended || closing != 0) false else { waiting++; true } }) return false
            task.sendMessage(NSURLSessionWebSocketMessage(data = bytes.toByteArray().data())) { error ->
                val close = locked { waiting--; closing != 0 && waiting == 0 }
                if (error != null) fail(error) else if (close) finish()
            }
            return true
        }
        override fun close(code: Int, reason: String?): Boolean {
            val now = locked { if (ended || closing != 0) return false; closing = code; waiting == 0 }
            if (now) finish()
            return true
        }
        private fun finish() = task.cancelWithCloseCode(closing.toLong(), null)
        override fun cancel() { task.cancel() }

        fun open(code: Int) {
            opened = true
            listener.onOpen(this, Response(code, null))
            receive(); beat()
        }
        private fun receive() {
            task.receiveMessageWithCompletionHandler { message, error ->
                if (message != null) {
                    message.data?.let { listener.onMessage(this, it.toBytes().toByteString()) } ?: message.string?.let { listener.onMessage(this, it) }
                    if (locked { !ended }) receive()
                } else if (error != null && task.closeCode == 0L) fail(error)
            }
        }
        private fun beat() {
            if (ping <= 0) return
            dispatch_after(dispatch_time(DISPATCH_TIME_NOW, ping * 1_000_000), dispatch_get_main_queue()) {
                if (locked { ended || closing != 0 }) return@dispatch_after
                var answered = false
                task.sendPingWithPongReceiveHandler { error -> if (error == null) answered = true }
                dispatch_after(dispatch_time(DISPATCH_TIME_NOW, ping * 1_000_000), dispatch_get_main_queue()) {
                    if (!answered && locked { !ended }) task.cancel() else beat()
                }
            }
        }
        /** Exactly one of [onClosed][WebSocketListener.onClosed] and [onFailure][WebSocketListener.onFailure] ends a socket. */
        private fun end(): Boolean = locked { if (ended) false else { ended = true; true } }.also { if (it) watch.sockets.remove(task.taskIdentifier) }
        fun closed(code: Int) { if (end()) listener.onClosed(this, code, "") }
        fun fail(error: NSError?) {
            if (!end()) return
            task.cancel()
            val code = (task.response as? NSHTTPURLResponse)?.statusCode?.toInt()
            listener.onFailure(this, error.asException(watch.refused), if (opened || code == null || code == 101) null else Response(code, null))
        }
    }

    /** Server trust and the life of the sockets; the session calls it on its own serial queue. */
    internal class Watch(private val host: String?, private val pin: String?) : NSObject(), NSURLSessionWebSocketDelegateProtocol {
        val sockets = Sockets()
        /** Why the last connection was refused, when it was the certificate. */
        @Volatile var refused: String? = null

        override fun URLSession(
            session: NSURLSession, didReceiveChallenge: NSURLAuthenticationChallenge,
            completionHandler: (NSURLSessionAuthChallengeDisposition, NSURLCredential?) -> Unit,
        ) {
            val space = didReceiveChallenge.protectionSpace
            if (pin == null || space.authenticationMethod != NSURLAuthenticationMethodServerTrust)
                return completionHandler(NSURLSessionAuthChallengePerformDefaultHandling, null)
            val trust = space.serverTrust
            val reason = when {
                !space.host.equals(host, ignoreCase = true) -> "unexpected server name"
                trust == null -> "no certificate"
                else -> ServerCertificate.problem(leaf(trust), pin, ServerCertificate.now())
            }
            refused = reason
            if (reason == null) completionHandler(NSURLSessionAuthChallengeUseCredential, NSURLCredential.credentialForTrust(trust))
            else completionHandler(NSURLSessionAuthChallengeCancelAuthenticationChallenge, null)
        }

        private fun leaf(trust: SecTrustRef?): ByteArray? {
            val chain = SecTrustCopyCertificateChain(trust) ?: return null
            try {
                val first: SecCertificateRef = CFArrayGetValueAtIndex(chain, 0)?.reinterpret() ?: return null
                val data = SecCertificateCopyData(first) ?: return null
                return try { CFDataGetBytePtr(data)?.readBytes(CFDataGetLength(data).toInt()) } finally { CFRelease(data) }
            } finally { CFRelease(chain) }
        }

        @ObjCSignatureOverride
        override fun URLSession(session: NSURLSession, webSocketTask: NSURLSessionWebSocketTask, didOpenWithProtocol: String?) {
            sockets[webSocketTask.taskIdentifier]?.open(101)
        }
        @ObjCSignatureOverride
        override fun URLSession(session: NSURLSession, webSocketTask: NSURLSessionWebSocketTask, didCloseWithCode: NSURLSessionWebSocketCloseCode, reason: NSData?) {
            sockets[webSocketTask.taskIdentifier]?.closed(didCloseWithCode.toInt())
        }
        @ObjCSignatureOverride
        override fun URLSession(session: NSURLSession, task: NSURLSessionTask, didCompleteWithError: NSError?) {
            sockets[task.taskIdentifier]?.let { if (didCompleteWithError == null) it.closed(1000) else it.fail(didCompleteWithError) }
        }
    }

    internal class Sockets {
        private val lock = NSLock()
        private val open = HashMap<ULong, Socket>()
        operator fun get(id: ULong): Socket? { lock.lock(); try { return open[id] } finally { lock.unlock() } }
        operator fun set(id: ULong, socket: Socket) { lock.lock(); try { open[id] = socket } finally { lock.unlock() } }
        fun remove(id: ULong) { lock.lock(); try { open.remove(id) } finally { lock.unlock() } }
    }
}

/** How often a handshake was tried again, for the tests. */
@Volatile internal var handshakesRepeated = 0

private fun NSError?.asException(refused: String?): IOException {
    val text = "${this?.localizedDescription} (${this?.code})"
    return when (this?.code) {
        NSURLErrorTimedOut -> SocketTimeoutException(text)
        NSURLErrorCannotFindHost, NSURLErrorDNSLookupFailed -> UnknownHostException(text)
        NSURLErrorCannotConnectToHost, NSURLErrorNotConnectedToInternet, NSURLErrorNetworkConnectionLost -> ConnectException(text)
        // Broken off without a word about the certificate: that is the line or the server, not whom we talk to.
        NSURLErrorSecureConnectionFailed -> if (refused != null) SSLHandshakeException(refused) else ConnectException(text)
        in NSURLErrorClientCertificateRequired..NSURLErrorServerCertificateHasBadDate -> SSLHandshakeException(refused ?: text)
        NSURLErrorCancelled -> if (refused != null) SSLHandshakeException(refused) else IOException(text)
        else -> IOException(text)
    }
}
