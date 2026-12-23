package com.kc.board.server

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.application.install
import io.ktor.server.routing.Route
import io.ktor.server.routing.route
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.FrameTooBigException
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.LoggerFactory
import java.util.concurrent.atomic.AtomicBoolean

private val log = LoggerFactory.getLogger("ws")

/** Tracks live connections to enforce the global and per-user caps. */
class Connections(private val maxTotal: Int, private val maxPerUser: Int) {
    private val all = LinkedHashSet<WsClient>()

    /**
     * Registers [c]. Returns false when the server is full. When the user is over the per-user cap,
     * their oldest connections are closed to make room. Rooms and ledgers are counted apart: someone at a table and at
     * a ledger, on a phone and in a browser, would otherwise keep throwing themselves out.
     */
    @Synchronized
    fun register(c: WsClient): Boolean {
        if (all.size >= maxTotal) return false
        val mine = all.filter { it.userId == c.userId && it.ledger == c.ledger }
        if (mine.size >= maxPerUser) mine.take(mine.size - maxPerUser + 1).forEach { it.close("账号在别处登录") }
        all.add(c)
        return true
    }

    @Synchronized
    fun unregister(c: WsClient) {
        all.remove(c)
    }

    @Synchronized
    fun count() = all.size

    /** Signing out ends what that sign-in had open, too. */
    @Synchronized
    fun closeSession(tokenHash: String) = all.filter { it.tokenHash == tokenHash }.forEach { it.close("已退出登录") }

    /** A room asks its connection for the player's name whenever the player changes something about themselves. */
    @Synchronized
    fun renamed(userId: Long, nickname: String) = all.filter { it.userId == userId }.forEach { it.nickname = nickname }
}

class WsClient(
    override val userId: Long,
    override val username: String,
    nickname: String,
    override val avatar: Int,
    /** The session it was opened with. */
    val tokenHash: String = "",
    /** A ledger's connection, not a room's. */
    val ledger: Boolean = false,
    override val returning: Boolean = false,
) : ClientSession {
    @Volatile
    override var nickname: String = nickname
        internal set

    @Volatile
    override var attachment: Any? = null
    internal val outbox = Channel<ByteArray>(OUTBOX_CAPACITY)
    private val closed = AtomicBoolean(false)

    @Volatile
    internal var closeReason: CloseReason = CloseReason(CloseReason.Codes.NORMAL, "")

    val closeRequested: Boolean get() = closed.get()

    override fun send(bytes: ByteArray) {
        if (outbox.trySend(bytes).isFailure && !closed.get()) close("发送队列已满")
    }

    override fun close(reason: String) = closeWith(CloseReason.Codes.NORMAL, reason)

    internal fun closeWith(code: CloseReason.Codes, reason: String) {
        if (closed.compareAndSet(false, true)) {
            closeReason = CloseReason(code, truncate(reason))
            // Queued frames are still delivered; the writer then closes the socket.
            outbox.close()
        }
    }

    companion object {
        const val OUTBOX_CAPACITY = 256

        /** A close frame carries at most 123 bytes of reason. */
        private fun truncate(text: String): String {
            var s = text
            while (s.toByteArray(Charsets.UTF_8).size > 120) s = s.dropLast(1)
            return s
        }
    }
}

/**
 * `GET /ws` with `Authorization: Bearer <token>` (the same token as the HTTP API).
 * Unauthenticated requests get HTTP 401 and are never upgraded. After the upgrade only binary
 * frames are accepted; they are handed to [gateway].
 */
fun Route.gameSocket(
    auth: AuthService, gateway: Gateway, settings: WsSettings, connections: Connections, limiter: RateLimiter, codes: CodeGuard,
) {
    // `/ws?room=1234` joins a hosted room; the gateway reads the code from the attachment.
    fun target(call: ApplicationCall): String? {
        val q = call.request.queryParameters
        return q["room"]?.takeIf { it.matches(Regex("[0-9]{4}")) }
            ?: q["party"]?.takeIf { it.matches(Regex("[0-9]{4}")) }?.let { "party:$it" }
    }
    route("/ws") {
        // Runs before the upgrade; an ApiException becomes a plain HTTP 401 via StatusPages.
        install(createRouteScopedPlugin("WsAuth") {
            onCall { call ->
                val token = bearerToken(call)
                val ctx = token?.let { withContext(Dispatchers.IO) { auth.authenticate(it) } }
                    ?: throw ApiException(HttpStatusCode.Unauthorized, "unauthorized", "未登录或登录已过期")
                // For a code nobody uses the connection still opens: the app gets the usual "no such room" in its own protocol.
                target(call)?.let { target ->
                    codes.find(ctx.user.id) { target.takeIf { withContext(Dispatchers.IO) { gateway.hosts(target) } } }
                }
                call.attributes.put(AuthKey, ctx)
            }
        })
        webSocket {
            serve(call.attributes[AuthKey], gateway, settings, connections, limiter, target(call), call.request.queryParameters["back"] == "1")
        }
    }
}

private suspend fun DefaultWebSocketSession.serve(
    ctx: AuthContext,
    gateway: Gateway,
    cfg: WsSettings,
    connections: Connections,
    limiter: RateLimiter,
    room: String?,
    returning: Boolean,
) {
    val session = this
    val user = ctx.user
    val client = WsClient(user.id, user.username, user.nickname, user.avatar, ctx.tokenHash, room?.startsWith("party:") == true, returning)
        .also { it.attachment = room }
    if (!connections.register(client)) {
        close(CloseReason(CloseReason.Codes.TRY_AGAIN_LATER, "服务器连接数已满"))
        return
    }
    val writer = launch {
        for (bytes in client.outbox) session.send(Frame.Binary(true, bytes))
        // The outbox only closes when somebody asked to close the connection.
        if (client.closeRequested) session.close(client.closeReason)
    }
    // A connection must say something (a room join, a ledger hello) soon after opening. After that,
    // silence is normal (spectators, players waiting for others, an open ledger): the WebSocket
    // ping/pong configured in Api.kt closes connections whose peer has really gone.
    val opened = System.currentTimeMillis()
    val spoke = java.util.concurrent.atomic.AtomicBoolean(false)
    val watchdog = launch {
        while (isActive && !spoke.get()) {
            delay(1000)
            if (!spoke.get() && System.currentTimeMillis() - opened > cfg.idleSeconds * 1000) {
                client.closeWith(CloseReason.Codes.GOING_AWAY, "空闲超时")
                break
            }
        }
    }
    val rateKey = "ws:${System.identityHashCode(client)}"
    try {
        gateway.open(client)
        for (frame in incoming) {
            if (client.closeRequested) break
            when (frame) {
                is Frame.Binary -> {
                    spoke.set(true)
                    if (!limiter.tryAcquire(rateKey, cfg.msgBurst, cfg.msgPerSecond)) {
                        client.closeWith(CloseReason.Codes.VIOLATED_POLICY, "消息过于频繁")
                        break
                    }
                    gateway.binary(client, frame.readBytes())
                }
                is Frame.Text -> {
                    client.closeWith(CloseReason.Codes.CANNOT_ACCEPT, "只接受二进制消息")
                    break
                }
                else -> Unit
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: FrameTooBigException) {
        // Ktor already answers with a TOO_BIG close frame.
        log.info("ws user {} sent an oversized frame", user.id)
    } catch (e: Throwable) {
        log.warn("ws session of user {} failed: {}", user.id, e.toString())
        client.closeWith(CloseReason.Codes.INTERNAL_ERROR, "服务器错误")
    } finally {
        watchdog.cancel()
        connections.unregister(client)
        // Let a requested close frame go out, then stop the writer.
        withContext(NonCancellable) {
            if (client.closeRequested) withTimeoutOrNull(2000) { writer.join() } else client.closeWith(CloseReason.Codes.NORMAL, "")
        }
        writer.cancel()
        runCatching { gateway.close(client) }.onFailure { log.warn("gateway.close failed: {}", it.toString()) }
    }
}
