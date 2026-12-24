package com.kc.board

import android.content.Context
import com.kc.board.net.ComputerPace
import com.kc.board.net.LanEndpoint
import com.kc.board.net.LanTransport
import com.kc.board.net.NearbyEvents
import com.kc.board.net.NearbyRoom
import com.kc.board.net.NearbyTransport
import com.kc.board.net.RoomController
import com.kc.board.net.RoomLink
import com.kc.board.net.RoomPhase
import com.kc.board.net.closeGracefully
import com.kc.board.online.AccountApi
import com.kc.board.online.AccountStore
import com.kc.board.online.OnlineApi
import com.kc.board.online.OnlineHttp
import com.kc.board.online.OnlineParsing
import com.kc.board.online.OnlineRooms
import com.kc.board.online.ServerAddress
import com.kc.board.online.ServerConfig
import com.kc.board.online.check
import com.kc.board.shared.table.TableAction
import com.kc.board.shared.table.TableGame
import kotlin.concurrent.AtomicInt
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import okhttp3.Request
import okhttp3.handshakesRepeated
import platform.Foundation.NSDate
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSRunLoop
import platform.Foundation.NSThread
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.Foundation.runUntilDate
import platform.Foundation.timeIntervalSinceNow
import kotlin.time.TimeSource

/** Real connections from the simulator: to itself over Bonjour and TCP, and to a KBoard server on the Mac when there is one. */
class NetTest {
    /** Lets the main thread work until [done], as it does in the app. */
    private fun waitFor(what: String, seconds: Int = 20, done: () -> Boolean) {
        repeat(seconds * 20) {
            if (done()) return
            NSRunLoop.mainRunLoop.runUntilDate(NSDate.dateWithTimeIntervalSinceNow(0.05))
        }
        throw AssertionError("gave up waiting: $what")
    }

    private fun <T> ask(what: String, block: suspend () -> T): T {
        val job = CoroutineScope(Dispatchers.Default).async { runCatching { block() } }
        waitFor(what, 40) { job.isCompleted }
        return job.getCompleted().getOrThrow()
    }

    private class Side : NearbyEvents {
        val rooms = mutableListOf<NearbyRoom>()
        val links = mutableListOf<RoomLink>()
        val frames = mutableListOf<ByteArray>()
        val failures = mutableListOf<String>()
        var closed = 0
        override fun found(room: NearbyRoom) { rooms += room }
        override fun lost(code: String) { rooms.removeAll { it.id == code } }
        override fun opened(link: RoomLink) { links += link }
        override fun received(link: RoomLink, frame: ByteArray) { frames += frame }
        override fun closed(link: RoomLink) { closed++ }
        override fun failure(message: String) { failures += message }
    }

    private fun talk(host: Side, guest: Side) {
        waitFor("both ends open; ${host.failures} ${guest.failures}") { host.links.size == 1 && guest.links.size == 1 }
        val big = ByteArray(15_000) { (it % 251).toByte() }
        guest.links[0].send(byteArrayOf(1, 2, 3, 4)); guest.links[0].send(big)
        host.links[0].send(ByteArray(60_000) { (it % 13).toByte() })
        waitFor("frames") { host.frames.size == 2 && guest.frames.size == 1 }
        assertContentEquals(byteArrayOf(1, 2, 3, 4), host.frames[0]); assertContentEquals(big, host.frames[1])
        assertEquals(60_000, guest.frames[0].size)
        // What was queued before a polite goodbye still arrives.
        host.links[0].send(byteArrayOf(9, 9, 9, 9)); host.links[0].closeGracefully()
        waitFor("goodbye") { guest.frames.size == 2 && guest.closed == 1 && host.closed == 1 }
    }

    @Test fun lanByAddress() {
        val host = Side(); val guest = Side()
        var port = 0
        val room = LanTransport(Context(), host, { port = it.firstOrNull()?.port ?: 0 })
        val visitor = LanTransport(Context(), guest)
        try {
            room.host("4321", TableGame.GOMOKU, "0123456789abcd")
            waitFor("an address; ${host.failures}") { port != 0 }
            visitor.connectDirect(assertNotNull(LanEndpoint.parse("127.0.0.1:$port") ?: LanEndpoint.from("127.0.0.1", port)))
            talk(host, guest)
        } finally { visitor.close(); room.close() }
    }

    @Test fun lanBySearch() {
        val host = Side(); val guest = Side()
        val room = LanTransport(Context(), host)
        val visitor = LanTransport(Context(), guest)
        try {
            room.host("8765", TableGame.XIANGQI, "00112233445566")
            visitor.discover()
            waitFor("the room is found; ${host.failures} ${guest.failures}") { guest.rooms.any { it.id == "8765" } }
            assertEquals("00112233445566", guest.rooms.first { it.id == "8765" }.instance)
            visitor.connect("8765", "00112233445566")
            talk(host, guest)
            room.close()
        } finally { visitor.close(); room.close() }
    }

    /** A whole game room between two copies of the app's own room code: search, join with a signature, get ready, play. */
    @Test fun lanGameRoom() {
        val host = RoomController(Context()); val guest = RoomController(Context())
        try {
            host.host(NearbyTransport.LAN, TableGame.GOMOKU, name = "房主")
            waitFor("host lobby: ${host.state.message}") { host.state.phase == RoomPhase.LOBBY }
            guest.discover(NearbyTransport.LAN)
            waitFor("found") { guest.state.nearby.any { it.instance == host.state.instance } }
            guest.join(guest.state.nearby.first { it.instance == host.state.instance }, "客人")
            waitFor("guest lobby") { guest.state.phase == RoomPhase.LOBBY && host.state.members.count { it.connected } == 2 }
            host.setReady(true); guest.setReady(true)
            waitFor("playing") {
                if (host.state.phase == RoomPhase.LOBBY && host.state.canStart) host.startGame()
                host.state.phase == RoomPhase.PLAYING && guest.state.phase == RoomPhase.PLAYING
            }
            val first = if (host.state.table!!.turnSeat == host.state.mySeat) host else guest
            first.submit(TableAction.Place(7, 7))
            waitFor("the stone is on both boards") { host.state.revision == 1 && guest.state.revision == 1 }
            assertEquals(host.state.table!!.turnSeat, guest.state.table!!.turnSeat)
        } finally { guest.close(); host.close() }
    }

    /**
     * A hundred connections, each by a client of its own, while the phone is busy with something else: none may fail,
     * least of all with a word about the certificate.
     */
    @Test fun manyFreshConnections() {
        val env = NSProcessInfo.processInfo.environment
        val port = (env["KBOARD_TEST_PORT"] as? String)?.toInt()
        if (port == null) { println("SKIPPED manyFreshConnections: no server"); return }
        val server = ServerAddress("localhost", port, env["KBOARD_TEST_PIN"] as String)
        val busy = AtomicInt(1)
        repeat(6) { NSThread { var x = 1.0; while (busy.value == 1) x = sqrt(x + 1) }.start() }
        val times = ArrayList<Long>(); val failures = ArrayList<String>()
        val job = CoroutineScope(Dispatchers.Default).async {
            repeat(100) { i ->
                val start = TimeSource.Monotonic.markNow()
                runCatching { OnlineHttp.build(server).newCall(Request.Builder().url("https://localhost:$port/api/v1/health").build()).execute() }
                    .onFailure { failures += "$i: ${it::class.simpleName} ${it.message}" }
                times += start.elapsedNow().inWholeMilliseconds
            }
        }
        try { waitFor("a hundred connections, now at ${times.size}", 300) { job.isCompleted } } finally { busy.value = 0 }
        val slow = times.withIndex().filter { it.value > 5_000 }.joinToString { "${it.index}: ${it.value}" }
        println("CONNECTIONS median ${times.sorted()[times.size / 2]} ms, longest ${times.max()} ms, slow [$slow], tried again $handshakesRepeated, failed ${failures.size} $failures")
        assertTrue(failures.isEmpty(), failures.toString())
    }

    /** Needs KBOARD_TEST_PORT, KBOARD_TEST_PIN and KBOARD_TEST_INVITE (see .github/workflows/ios.yml). */
    @Test fun serverRoom() {
        val env = NSProcessInfo.processInfo.environment
        val port = (env["KBOARD_TEST_PORT"] as? String)?.toInt()
        if (port == null) { println("SKIPPED serverRoom: no server"); return }
        val pin = env["KBOARD_TEST_PIN"] as String
        val context = Context()
        val server = ServerAddress("localhost", port, pin)
        assertNull(ask("health") { OnlineApi.check(server) })
        assertEquals(OnlineParsing.MSG_TLS, ask("wrong pin") { OnlineApi.check(server.copy(pin = "A".repeat(43) + "=")) })
        assertEquals(OnlineParsing.MSG_TLS, ask("no pin") { OnlineApi.check(server.copy(pin = null)) })
        assertEquals(OnlineParsing.MSG_NETWORK, ask("nobody there") { OnlineApi.check(server.copy(port = 1)) })

        ServerConfig.setServer(context, server)
        val name = "果" + (NSProcessInfo.processInfo.processIdentifier % 100000)
        val user = ask("join") { AccountApi.join(context, env["KBOARD_TEST_INVITE"] as String, name) }
        assertEquals(name, user.nickname)
        assertNotNull(AccountStore.token(context))

        val room = ask("create") { OnlineRooms.create(context, TableGame.ZHAJINHUA, 4, "", true, ComputerPace.entries.first()) }
        assertEquals(room.instance, ask("find") { OnlineRooms.find(context, room.code) }.instance)
        val table = RoomController.get(context)
        table.joinInternet(room.code, room.instance, name)
        waitFor("seated: ${table.state.phase} ${table.state.message}") { table.state.phase == RoomPhase.LOBBY || table.state.phase == RoomPhase.PLAYING }
        if (table.state.phase == RoomPhase.LOBBY) {
            // A room where nothing happens stays connected past every idle limit.
            val quiet = NSDate.dateWithTimeIntervalSinceNow(70.0)
            while (quiet.timeIntervalSinceNow > 0) {
                NSRunLoop.mainRunLoop.runUntilDate(NSDate.dateWithTimeIntervalSinceNow(0.5))
                assertEquals(RoomPhase.LOBBY, table.state.phase, table.state.message)
            }
            table.setReady(true)
            waitFor("may start") { table.state.canStart || table.state.phase == RoomPhase.PLAYING }
            if (table.state.phase == RoomPhase.LOBBY) table.startGame()
        }
        waitFor("cards") { table.state.phase == RoomPhase.PLAYING && table.state.deal != null }
        val before = table.state.dealRevision
        // Folding counts only on my turn, so it is offered again and again while the computers play.
        var tick = 0
        waitFor("computers go on", 60) { if (++tick % 20 == 0) table.act("f"); table.state.dealRevision >= before + 3 }
        assertTrue(table.state.computers.isNotEmpty())
        table.leave()
        waitFor("left") { table.state.phase == RoomPhase.IDLE }
    }
}
