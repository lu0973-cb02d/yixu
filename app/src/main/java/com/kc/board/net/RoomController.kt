package com.kc.board.net

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kc.board.online.StickerBox
import com.kc.board.shared.profile.PlayerNickname
import com.kc.board.shared.table.GameRules
import com.kc.board.shared.table.TableAction
import com.kc.board.shared.table.TableGame
import com.kc.board.shared.table.TableSession
import java.util.UUID
import java.util.concurrent.Executors
import com.kc.board.shared.score.EveningReport
import com.kc.board.shared.score.ScoreBook
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Process-scoped nearby room. Opening rule pages or rotating the display preserves the connection. */
class RoomController internal constructor(context: Context) {
    private val context: Context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val aiScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)
    private val preferences = context.getSharedPreferences("kboard-room-resume", Context.MODE_PRIVATE)
    private val keys = context.getSharedPreferences("kboard-room-keys", Context.MODE_PRIVATE)
    private val random = secureRandom()
    private var generation = 0
    private var transport: RoomTransport? = null
    private var authority: RoomAuthority? = null
    private var hostLink: RoomLink? = null
    private var nonce: String? = null
    /** What the room said it can do before anything else, see [RoomLevel]; 0 when it runs on 2.1.3 or older. */
    private var roomLevel = 0
    private var roomAsks = RoomAsks.NONE
    /** The sticker's picture that is on its way from the phone this room is on, and whoever waits for it. */
    private var coming: Pair<PicturePieces, CompletableDeferred<ByteArray?>>? = null
    private val oneAtATime = Mutex()
    /** The sticker we have just asked the room to show; no other picture of this phone's is handed out. */
    private var showing = ""
    private var joinSent = false
    private var timeoutSequence = 0
    private var requestingDescription = false
    private var preferDiscovery = false
    private var match = 0
    private var syncing = false
    private var replayGeneration = 0
    private var replaying = false
    private var latestSnapshot: Update.Snapshot? = null
    private val pendingSteps = ArrayDeque<Update.Step>()
    private var waitingForDiscovery = false
    private var retryUntil = 0L
    /** The connection went by itself, not refused and not left: worth another try once the app is back on screen. */
    private var dropped = false
    /** The seat was given away while we were gone, and another one in the same room is being asked for. */
    private var reseating = false
    private val portraits = mutableMapOf<String, String>()
    private val incoming = mutableMapOf<RoomLink, Rate>()
    private data class Detached(val host: RoomAuthority, val adapter: RoomTransport, val rates: MutableMap<RoomLink, Rate>)
    private val detached = mutableMapOf<Int, Detached>()
    /** This phone still carries a room for others that its own player has left. */
    val keepsRoom: Boolean get() = detached.isNotEmpty()
    private class Rate(var start: Long, var count: Int = 0)
    private data class Ticket(val room: NearbyRoom, val name: String, val spectator: Boolean,
        val avatar: String, val identity: RoomIdentity, val token: String = "", val endpoint: LanEndpoint? = null,
        /** The account that took the seat in an internet room. */
        val owner: Long? = null)

    private var ticket: Ticket? = loadTicket()
    var lanEndpoints by mutableStateOf(emptyList<LanEndpoint>())
        private set
    var directOffer by mutableStateOf<NearbyRoom?>(null)
        private set
    private val localSignals = MutableSharedFlow<RoomSignal>(extraBufferCapacity = 16)
    internal val signals = localSignals.asSharedFlow()
    private val saidHere = MutableSharedFlow<Saying>(extraBufferCapacity = 16)
    /** What people at the table say, one's own words included. */
    internal val sayings = saidHere.asSharedFlow()
    private val reportsHere = MutableSharedFlow<EveningReport?>(extraBufferCapacity = 2)
    /** Answers to [askReport]; null when there is nothing to tell yet. */
    internal val reports = reportsHere.asSharedFlow()
    var state by mutableStateOf(ticket?.let {
        RoomState(phase = RoomPhase.DISCONNECTED, transport = it.room.transport, roomCode = it.room.id, instance = it.room.instance,
            paused = true, message = RESTORED_HINT)
    } ?: RoomState())
        private set

    fun discover(transport: NearbyTransport) {
        if (transport == NearbyTransport.INTERNET) return
        if (state.phase == RoomPhase.DISCOVERING && state.transport == transport) return
        if (state.phase in setOf(RoomPhase.PLAYING, RoomPhase.LOBBY)) return
        resetTransport()
        clearTicket(); retryUntil = 0L
        state = RoomState(phase = RoomPhase.DISCOVERING, transport = transport)
        install(transport)
        safely { this.transport?.discover() }
    }

    internal fun host(transport: NearbyTransport, game: TableGame, seats: Int = 2, name: String = "房主",
        spectator: Boolean = false, avatar: String = "p0", rules: String = "", fillComputers: Boolean = false,
        pace: ComputerPace = ComputerPace.STANDARD, brain: com.kc.board.online.AiBrain = com.kc.board.online.AiBrain.BUILT_IN) {
        if (state.phase == RoomPhase.LOBBY || state.phase == RoomPhase.PLAYING || transport == NearbyTransport.INTERNET) return
        val slots = seats.coerceIn(maxOf(2, game.seatRange.first), game.seatRange.last)
        val roomRules = rules.takeIf { GameRules.valid(game, it) } ?: GameRules.standard(game)
        resetTransport(); clearTicket(); retryUntil = 0L
        state = RoomState(transport = transport)
        val code = random.nextInt(10000).toString().padStart(4, '0')
        val nonce = random.nextBytes(7).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
        install(transport)
        val id = generation
        var announced = game
        lateinit var host: RoomAuthority
        host = RoomAuthority(code, game, slots, name, spectator, avatar,
            now = SystemClock::elapsedRealtime, die = { random.nextInt(6) + 1 }, instance = nonce,
            rules = roomRules, fillComputers = game.isDeal && fillComputers, pace = pace, random = random,
            // Still this phone's job after its player left the table to the others ([leaveAndKeepRoom]).
            post = { delay, block -> main.postDelayed({ if (generation == id || id in detached) block() }, delay) },
            // This phone asks the model for the computer-filled seats (its own config, or its account's server quota).
            aiBrain = if (brain.builtIn || game !in com.kc.board.online.AiOpponents.supported || !fillComputers) null else { _, view, answer ->
                // The room may have moved on to a game the model does not play.
                val playing = host.game
                if (playing !in com.kc.board.online.AiOpponents.supported) answer(null) else aiScope.launch {
                    val asked = com.kc.board.online.AiOpponents.decide(this@RoomController.context, brain, playing, view)
                    answer((asked as? com.kc.board.online.AiAnswer.Move)?.move)
                }
            }, pictures = shelf.takeIf { transport == NearbyTransport.LAN }) {
            if (it.game != announced) {
                announced = it.game
                runCatching { (if (generation == id) this.transport else detached[id]?.adapter)?.retitle(code, it.game, nonce) }
            }
            if (generation == id) {
                state = it.copy(transport = transport)
                if (it.canStart && autoStarts(it)) main.postDelayed({
                    if (id == generation && state.canStart) authority?.start()
                }, 900)
            }
        }
        host.onLocalSignal = { if (generation == id) localSignals.tryEmit(it) }
        host.onExtra = { if (generation == id) acceptExtra(it) }
        authority = host
        host.refresh()
        safely { this.transport?.host(code, game, nonce) }
        tick(id)
    }

    fun join(room: NearbyRoom, name: String = PlayerNickname.DEFAULT, spectator: Boolean = false, avatar: String = "p0") {
        if (state.phase == RoomPhase.LOBBY || state.phase == RoomPhase.PLAYING) return
        val current = state.nearby.firstOrNull { it.id == room.id && it.transport == room.transport }
        if (state.phase != RoomPhase.DISCOVERING || state.transport != room.transport || current == null) {
            state = state.copy(message = "请重新搜索附近房间"); return
        }
        if (room.ambiguous || current.ambiguous) { state = state.copy(message = "发现多个同码房间，请一位房主重新开桌"); return }
        if (room.instance.isEmpty() || room.instance != current.instance) { state = state.copy(message = "原棋桌已变化，请重新选择"); return }
        beginJoin(current, name, spectator, avatar, null)
    }

    fun joinDirect(endpoint: LanEndpoint, code: String = "", instance: String = "", name: String = PlayerNickname.DEFAULT,
                   spectator: Boolean = false, avatar: String = "p0") {
        if (state.phase == RoomPhase.LOBBY || state.phase == RoomPhase.PLAYING ||
            code.isNotEmpty() && !code.matches(Regex("[0-9]{4}")) ||
            instance.isNotEmpty() && (code.isEmpty() || !instance.matches(Regex("[a-f0-9]{14}")))) return
        resetTransport(); clearTicket()
        install(NearbyTransport.LAN)
        beginJoin(NearbyRoom(code, "", NearbyTransport.LAN, instance), name, spectator, avatar, endpoint)
    }

    /** Joins a room the KBoard server hosts; [code] and [instance] come from the server's room lookup. */
    fun joinInternet(code: String, instance: String, name: String = PlayerNickname.DEFAULT, spectator: Boolean = false,
                     avatar: String = "p0", title: String = "") {
        if (state.phase == RoomPhase.LOBBY || state.phase == RoomPhase.PLAYING ||
            !code.matches(Regex("[0-9]{4}")) || !instance.matches(Regex("[a-f0-9]{14}"))) return
        resetTransport(); clearTicket()
        install(NearbyTransport.INTERNET)
        beginJoin(NearbyRoom(code, title, NearbyTransport.INTERNET, instance), name, spectator, avatar, null)
    }

    private fun beginJoin(room: NearbyRoom, name: String, spectator: Boolean, avatar: String, endpoint: LanEndpoint?) {
        val identity = runCatching { keyFor(room.instance) }.getOrNull()
        if (identity == null) { state = state.copy(message = "本机无法生成棋桌身份，请重试"); return }
        val choice = Ticket(room, PlayerNickname.saved(name), spectator, avatar.takeIf(Avatars::valid) ?: "p0", identity,
            endpoint = endpoint, owner = if (room.transport == NearbyTransport.INTERNET) com.kc.board.online.AccountStore.user(context)?.id else null)
        ticket = choice; retryUntil = 0L; reseating = false
        state = RoomState(phase = RoomPhase.JOINING, roomCode = room.id, instance = room.instance, transport = room.transport)
        joinTimeout(generation)
        safely {
            if (endpoint == null) transport?.connect(room.id, room.instance)
            else (transport as LanTransport).connectDirect(endpoint)
        }
    }

    fun confirmDirectRoom() {
        val offer = directOffer ?: return
        val choice = ticket ?: return
        if (state.phase != RoomPhase.JOINING || choice.room != offer || joinSent) return
        directOffer = null
        sendJoin(choice)
        joinTimeout(generation)
    }

    fun joinAsSpectator() {
        if (!state.spectatorOffer || !joinSent) return
        val choice = ticket?.copy(spectator = true) ?: return
        ticket = choice; state = state.copy(spectatorOffer = false, message = "正在以观众身份加入")
        sendJoin(choice)
        joinTimeout(generation)
    }
    /** Drops a leftover notice (e.g. "房主已关闭房间") before the user starts something new. */
    fun clearMessage() {
        if (state.phase == RoomPhase.IDLE && state.message.isNotEmpty()) state = state.copy(message = "")
    }

    fun cancelJoin() {
        val kind = state.transport
        val fromAddress = ticket?.endpoint != null
        leave()
        if (!fromAddress && kind != NearbyTransport.INTERNET) discover(kind)
    }

    fun updateProfile(name: String, avatar: String) {
        if (state.phase != RoomPhase.LOBBY && state.phase != RoomPhase.PLAYING) return
        val validAvatar = avatar.takeIf(Avatars::valid) ?: "p0"
        val clean = PlayerNickname.saved(name)
        ticket?.let {
            if (it.name == clean && it.avatar == validAvatar) return
            ticket = it.copy(name = clean, avatar = validAvatar)
            saveTicket(checkNotNull(ticket))
        }
        request(Request.Profile(clean, validAvatar))
    }

    private var resumed = false

    /**
     * The first visit to the rooms page goes back to the internet room this phone was in when the app was last closed, as
     * systems close apps behind others at will. A nearby room needs permissions and its radio, so that is only offered.
     */
    fun resumeRemembered() {
        if (resumed || state.phase != RoomPhase.DISCONNECTED || state.message != RESTORED_HINT) return
        resumed = true
        if (ticket?.room?.transport == NearbyTransport.INTERNET && !com.kc.board.online.AccountStore.token(context).isNullOrEmpty()) reconnect()
    }

    /** The app is on screen again: a room whose connection went meanwhile (a locked phone's does) is taken up again. */
    fun returned() {
        if (!dropped) return
        // Another half minute, for an attempt that was under way when the phone went to sleep as well.
        retryUntil = 0L
        reconnect()
    }

    fun reconnect() {
        if (state.phase != RoomPhase.DISCONNECTED) return
        val choice = ticket ?: return
        // Somebody else signed in here meanwhile: the seat is not theirs.
        val me = com.kc.board.online.AccountStore.user(context)?.id
        if (choice.owner != null && me != null && choice.owner != me) { leave(); return }
        if (retryUntil == 0L) retryUntil = SystemClock.elapsedRealtime() + 30_000
        resetTransport()
        state = state.copy(phase = RoomPhase.JOINING, transport = choice.room.transport, paused = true,
            message = "正在寻找原房间", nearby = emptyList())
        install(choice.room.transport)
        joinTimeout(generation)
        if (choice.room.transport == NearbyTransport.INTERNET) {
            // The server keeps the room; go straight back to it.
            waitingForDiscovery = false
            safely { transport?.connect(choice.room.id, choice.room.instance) }
            return
        }
        val endpoint = choice.endpoint
        waitingForDiscovery = endpoint == null || preferDiscovery
        safely {
            if (waitingForDiscovery || endpoint == null) transport?.discover()
            else (transport as LanTransport).connectDirect(endpoint)
        }
    }

    fun setReady(ready: Boolean) = request(Request.Ready(ready))
    fun requestSeat() = request(Request.Claim)
    fun standUp() = request(Request.Watch)
    fun askSwap(seat: Int) = request(Request.Swap(seat))
    fun answerSwap(accept: Boolean) = request(Request.Answer(accept))
    fun startGame() = request(Request.Start)
    fun backToLobby() = request(Request.NextRound)
    fun replaceDisconnected(seat: Int) = request(Request.Assign(seat))
    fun takeOver(seat: Int) = request(Request.TakeOver(seat))
    fun endInterrupted() = request(Request.EndInterrupted)
    fun submit(action: TableAction) {
        if (action is TableAction.Roll) { roll(); return }
        play(action)
    }
    fun roll() = play(null)

    /** Deal games: submit a move against the view currently shown. */
    fun act(move: String) {
        if (state.phase != RoomPhase.PLAYING || state.deal == null || state.mySeat < 0) return
        request(Request.Act(matchId(), state.dealRevision, move))
    }
    fun adjustScore(seat: Int, delta: Int, note: String) = request(Request.Adjust(seat, delta, note.take(40)))
    fun resetScores() = request(Request.ResetScores)

    // Only a room that greeted understands these: see [RoomState.level].
    /** Moderator: another game, or other rules, at this table; the room and its code stay. */
    fun changeGame(game: TableGame, seats: Int, rules: String, fill: Boolean) { if (state.level > 0) request(Request.Change(game, seats, rules, fill)) }
    /** False: not said, because the line is broken at this moment. */
    fun say(emote: Emote): Boolean { val open = state.level > 0 && (state.phase == RoomPhase.LOBBY || state.phase == RoomPhase.PLAYING); if (open) request(Request.Say(emote.id)); return open }
    fun askReport() { if (state.level > 0) request(Request.Report) }
    /** Shows everybody a sticker of one's own; false as for [say]. */
    fun show(key: String): Boolean {
        val open = stickersHere && (state.phase == RoomPhase.LOBBY || state.phase == RoomPhase.PLAYING)
        if (open) { showing = key; request(Request.Show(key)) }
        return open
    }
    /** Bluetooth is too slow for pictures, and rooms on older versions know nothing of them. */
    val stickersHere: Boolean get() = state.level >= RoomLevel.ASKS && state.transport != NearbyTransport.BLE

    /**
     * The picture of a sticker shown in this room: from this phone, from the server, or in a Wi-Fi room from the phone it is on.
     * Once asked for it comes to the end and is kept, even if whoever wanted it has stopped waiting.
     */
    suspend fun picture(key: String): ByteArray? = aiScope.async {
        StickerBox.picture(context, key) {
            if (state.transport == NearbyTransport.INTERNET) com.kc.board.online.OnlineStickers.picture(context, it) else fetch(it)
        }
    }.await()

    private suspend fun fetch(key: String): ByteArray? = oneAtATime.withLock {
        // Asked for by somebody before us in the queue.
        withContext(Dispatchers.IO) { StickerBox.read(context, key) }?.let { return@withLock it }
        if (authority != null || !stickersHere) return@withLock null
        val whole = CompletableDeferred<ByteArray?>()
        coming = PicturePieces(key) to whole
        request(Request.Fetch(key))
        withTimeoutOrNull(FETCH_TIME) { whole.await() }.also { coming = null }
    }

    /** The phone this room is on does not know the sticker we show: here is its picture, at a pace that phone takes. */
    private fun hand(key: String) {
        if (key != showing || state.transport != NearbyTransport.LAN) return
        val id = generation
        aiScope.launch {
            val picture = withContext(Dispatchers.IO) { StickerBox.read(context, key) } ?: return@launch
            for (piece in Piece.cut(key, picture)) {
                if (id != generation) return@launch
                request(Request.Give(piece)); delay(25)
            }
        }
    }

    /** A Wi-Fi room on this phone hands stickers on from one to the others. */
    private val shelf = object : RoomPictures {
        override val passedOn get() = true
        override fun mayShow(account: String, key: String) = StickerBox.has(context, key)
        override fun give(key: String) = StickerBox.read(context, key)
        override fun take(key: String, picture: ByteArray) = StickerBox.keep(context, key, picture)
    }

    /** At a board for two: asks the other player for a draw or for one's own last move back, see [RoomAsks]. */
    fun ask(kind: AskKind) { if (state.level >= RoomLevel.ASKS) request(Request.Ask(kind)) }
    /** The answer to the question with this number, if it is still open; from whoever asked, false takes it back. */
    fun answerAsk(id: Int, accept: Boolean) { if (state.asks.open?.id == id) request(Request.Reply(id, accept)) }

    private fun acceptExtra(extra: Update.Extra) {
        when (extra.kind) {
            Update.Extra.HELLO -> roomLevel = extra.data.toIntOrNull()?.coerceIn(0, 255) ?: 0
            Update.Extra.SAY, Update.Extra.SHOW -> Saying.of(extra)?.let(saidHere::tryEmit)
            Update.Extra.SEND -> hand(extra.data)
            Update.Extra.REPORT -> reportsHere.tryEmit(EveningReport.decode(extra.data))
            Update.Extra.ASK -> { roomAsks = RoomAsks.decode(extra.data) ?: RoomAsks.NONE; state = state.copy(asks = roomAsks, message = "") }
        }
    }

    /** With computer fill-in the host chooses when to deal; a full table of ready players still starts by itself. */
    private fun autoStarts(room: RoomState) = !room.fillComputers || room.members.size == room.seats

    private fun play(action: TableAction?) {
        if (state.phase != RoomPhase.PLAYING || state.paused || state.endedEarly || state.table?.finished != false ||
            state.mySeat < 0 || syncing) return
        request(Request.Play(matchId(), state.revision, action))
    }
    private fun matchId() = authority?.matchId ?: match

    private fun request(command: Request) {
        val owner = authority
        if (owner != null) owner.handle(null, command)
        else if (state.phase == RoomPhase.LOBBY || state.phase == RoomPhase.PLAYING) {
            hostLink?.send(RoomWire.encode(command))
        }
    }

    /** A departing moderator can pass the controls on while this device keeps serving the peers. */
    fun leaveAndKeepRoom() {
        val owner = authority
        val adapter = transport
        if (owner == null || adapter == null || !owner.hasRemoteMember) { leave(); return }
        val id = generation
        detached[id] = Detached(owner, adapter, incoming.toMutableMap())
        transport = null; authority = null
        resetTransport()
        owner.detachHost()
        clearTicket(); retryUntil = 0L; state = RoomState()
        tickDetached(id)
    }
    /** Another player sits at the table and is connected: dissolving mid-game would take their game away. */
    private fun othersSeated() = state.members.any { it.connected && it.seat >= 0 && it.seat != state.mySeat }

    fun dissolve() {
        if (!state.isHost) return
        val own = authority
        if (own != null && own.inPlay && othersSeated()) { state = state.copy(message = RoomAuthority.IN_PLAY_DISSOLVE); return }
        if (authority != null) {
            localSignals.tryEmit(RoomSignal.CLOSED)
            leave()
        } else if (state.phase == RoomPhase.LOBBY || state.phase == RoomPhase.PLAYING) {
            dissolving = true
            request(Request.Dissolve)
        } else {
            // Cut off from the room, the request would go nowhere. Leaving is all this phone can do on its own.
            leave()
            state = state.copy(message = DISSOLVE_OFFLINE)
        }
    }
    /** Set while this host's own dissolve request is in flight, so the server's goodbye reads right. */
    private var dissolving = false
    private fun tickDetached(id: Int) {
        main.postDelayed({
            val room = detached[id] ?: return@postDelayed
            if (room.host.canStopDetached) {
                detached.remove(id)
                room.adapter.close()
            } else {
                room.host.tick()
                tickDetached(id)
            }
        }, 1000)
    }

    fun leave() {
        authority?.close()
        // A brief flush lets the remote distinguish voluntary departure from radio loss.
        if (authority == null) hostLink?.send(RoomWire.encode(Request.Leave))
        resetTransport(afterFlush = true); retryUntil = 0L; clearTicket(); dissolving = false
        state = RoomState()
    }
    fun close() {
        leave()
        detached.values.forEach { it.host.close(); it.adapter.close() }; detached.clear()
    }

    private fun install(kind: NearbyTransport) {
        val id = generation
        val callbacks = object : NearbyEvents {
            override fun found(room: NearbyRoom) {
                if (id != generation || room.party) return
                if (waitingForDiscovery && ticket?.room?.id == room.id) {
                    if (room.ambiguous || room.instance != ticket?.room?.instance) {
                        onDisconnect("找到同码的其他棋桌，正在等待原房间", true)
                        return
                    }
                    waitingForDiscovery = false
                    safely { transport?.connect(room.id, room.instance) }
                } else if (state.phase == RoomPhase.DISCOVERING) {
                    val rooms = state.nearby.toMutableList()
                    val index = rooms.binarySearchBy(room.id) { it.id }
                    if (index >= 0) rooms[index] = room else rooms.add(-index - 1, room)
                    state = state.copy(nearby = rooms)
                }
            }
            override fun lost(code: String) {
                if (id == generation && state.phase == RoomPhase.DISCOVERING) state = state.copy(nearby = state.nearby.filterNot { it.id == code })
            }
            override fun opened(link: RoomLink) {
                val background = detached[id]
                val owner = if (id == generation) authority else background?.host
                if (id != generation && owner == null) { link.close(); return }
                if (owner != null) {
                    (background?.rates ?: incoming)[link] = Rate(SystemClock.elapsedRealtime())
                    owner.issueChallenge(link)
                    main.postDelayed({
                        if ((id == generation || id in detached) && !owner.connected(link)) link.close()
                    }, RoomAuthority.CHALLENGE_TTL)
                } else {
                    val choice = ticket
                    if (choice == null || hostLink != null || state.phase != RoomPhase.JOINING) { link.close(); return }
                    hostLink = link; syncing = true
                }
            }
            override fun received(link: RoomLink, frame: ByteArray) {
                val background = detached[id]
                if (id != generation && background == null) return
                val owner = if (id == generation) authority else background?.host
                if (owner != null) {
                    val rate = (background?.rates ?: incoming)[link] ?: return
                    val now = SystemClock.elapsedRealtime()
                    if (now - rate.start >= 1000) { rate.start = now; rate.count = 0 }
                    if (++rate.count > 64) { link.close(); return }
                    val command = RoomWire.request(frame)
                    if (command == null) { link.close(); return }
                    if (owner.connected(link)) {
                        if (command is Request.Join) link.close() else owner.handle(link, command)
                    } else if (command is Request.Join) owner.connect(link, command)
                    else if (command is Request.Able) owner.able(link, command.level)
                    else if (command == Request.Identify && kind == NearbyTransport.LAN) owner.identify(link)
                    else link.close()
                } else if (hostLink === link) {
                    val update = RoomWire.update(frame)
                    if (update == null) onDisconnect("对方房间版本或数据不兼容", false)
                    else accept(update)
                }
            }
            override fun closed(link: RoomLink) {
                val background = detached[id]
                if (id != generation && background == null) return
                (background?.rates ?: incoming).remove(link)
                val owner = if (id == generation) authority else background?.host
                if (owner != null) owner.disconnect(link)
                else if (hostLink === link || state.phase == RoomPhase.JOINING) {
                    val reason = if (state.phase == RoomPhase.JOINING && ticket?.endpoint != null && !joinSent)
                        "此地址未完成棋桌验证，请核对端口并确认双方使用兼容的弈叙版本。"
                    else "与房主的连接已中断"
                    onDisconnect(reason, true)
                }
            }
            override fun failure(message: String) {
                if (id == generation) onDisconnect(message, reseating || ticket?.token?.isNotEmpty() == true)
                else detached.remove(id)?.let { it.host.close(); it.adapter.close() }
            }
        }
        transport = when (kind) {
            NearbyTransport.LAN -> LanTransport(context, callbacks, { values ->
                if (id == generation) {
                    lanEndpoints = values
                    val current = ticket
                    if (authority == null && current != null && values.isNotEmpty()) ticket = current.copy(endpoint = values.first())
                }
            }, { notice -> if (id == generation) state = state.copy(message = notice) })
            NearbyTransport.BLE -> BleTransport(context, callbacks)
            NearbyTransport.INTERNET -> InternetTransport(context, callbacks) { com.kc.board.online.AccountStore.token(context) }
        }
    }

    private fun sendJoin(choice: Ticket) {
        val challenge = nonce ?: return
        val signature = runCatching { choice.identity.sign(choice.room.id, choice.room.instance, challenge, choice.token) }.getOrNull()
        if (signature == null) { onDisconnect("无法验证本机的房间身份", false); return }
        joinSent = true
        hostLink?.send(RoomWire.encode(Request.Join(choice.room.id, choice.name, choice.token, choice.spectator,
            choice.avatar, choice.room.instance, choice.identity.publicKey, signature)))
    }
    private fun accept(update: Update) {
        when (update) {
            is Update.Challenge -> {
                val choice = ticket ?: return
                if (state.phase != RoomPhase.JOINING || nonce != null || !update.instance.matches(Regex("[a-f0-9]{14}")) ||
                    choice.room.instance.isNotEmpty() && update.instance != choice.room.instance ||
                    !update.nonce.matches(Regex("[a-f0-9]{48}"))) {
                    onDisconnect("房间身份验证失败", false); return
                }
                nonce = update.nonce
                if (roomLevel > 0) hostLink?.send(RoomWire.encode(Request.Able(RoomLevel.NOW)))
                if (choice.room.instance.isEmpty() && choice.endpoint != null && choice.token.isEmpty()) {
                    requestingDescription = true
                    ticket = choice.copy(room = choice.room.copy(instance = update.instance),
                        identity = runCatching { keyFor(update.instance) }.getOrDefault(choice.identity))
                    hostLink?.send(RoomWire.encode(Request.Identify))
                } else sendJoin(choice)
            }
            is Update.Description -> {
                val choice = ticket ?: return
                if (!requestingDescription || joinSent || choice.room.instance != update.instance ||
                    choice.room.id.isNotEmpty() && choice.room.id != update.code) {
                    onDisconnect("地址对应的房间与邀请不符，请向房主核对。", false); return
                }
                requestingDescription = false
                val room = choice.room.copy(id = update.code, title = update.game.roomTitle())
                ticket = choice.copy(room = room)
                state = state.copy(roomCode = room.id, instance = room.instance, game = update.game)
                directOffer = room
            }
            Update.SeatFull -> if (joinSent) state = state.copy(spectatorOffer = true, message = "棋手席已满，可以选择观战")

            is Update.Extra -> acceptExtra(update)
            // What is left of one that took too long is passed over.
            is Update.Part -> coming?.takeIf { it.first.key == update.piece.key }?.let { (pieces, whole) ->
                pieces.add(update.piece)
                if (pieces.broken || pieces.picture != null) whole.complete(pieces.picture)
            }
            is Update.Avatar -> {
                if (update.key.startsWith('h') && Avatars.valid(update.data) && Avatars.key(update.data) == update.key) {
                    if (portraits.size >= 64 && update.key !in portraits) portraits.remove(portraits.keys.first())
                    portraits[update.key] = update.data
                }
            }
            is Update.Roster -> {
                val choice = ticket ?: return
                val roster = update.state
                if (!joinSent || roster.roomCode != choice.room.id || roster.instance != choice.room.instance || runCatching { UUID.fromString(update.token) }.isFailure) {
                    onDisconnect("房间身份校验失败", false); return
                }
                if (choice.token.isNotEmpty() && choice.token != update.token) { onDisconnect("重连凭据无效", false); return }
                if (choice.token.isEmpty()) { ticket = choice.copy(token = update.token); saveTicket(checkNotNull(ticket)) }
                val changed = match != update.match || state.phase == RoomPhase.JOINING
                val oldTable = state.table.takeIf { !changed && roster.phase == RoomPhase.PLAYING }
                val oldDeal = state.deal.takeIf { !changed && roster.phase == RoomPhase.PLAYING }
                if (changed || roster.phase != RoomPhase.PLAYING) {
                    clearReplay(); syncing = roster.phase == RoomPhase.PLAYING && !roster.game.isDeal
                }
                val message = if (changed) "" else state.message
                state = roster.copy(transport = choice.room.transport, table = oldTable, revision = oldTable?.revision ?: 0,
                    members = roster.members.map(::withPortrait), watchers = roster.watchers.map(::withPortrait),
                    message = message, paused = roster.paused, deal = oldDeal, dealRevision = if (oldDeal != null) state.dealRevision else 0,
                    scores = state.scores?.takeIf { roster.game == state.game && it.seats == roster.seats }, level = roomLevel, asks = roomAsks)
                retryUntil = 0L; dropped = false; reseating = false; preferDiscovery = false; match = update.match
                if (roster.isHost && roster.canStart && autoStarts(roster)) {
                    val current = generation
                    main.postDelayed({ if (generation == current && state.canStart) startGame() }, 900)
                }
            }
            is Update.Snapshot -> {
                if (update.match != match || state.phase != RoomPhase.PLAYING) return
                syncing = true; pendingSteps.clear(); latestSnapshot = update
                if (!replaying) replayLatest()
            }
            is Update.Step -> {
                if (update.match != match || state.phase != RoomPhase.PLAYING) return
                if (syncing) {
                    if (pendingSteps.size >= 256) { pendingSteps.clear(); hostLink?.send(RoomWire.encode(Request.Sync)) }
                    else pendingSteps.addLast(update)
                } else acceptStep(update)
            }
            is Update.Deal -> {
                if (update.match != match || state.phase != RoomPhase.PLAYING || !state.game.isDeal) return
                if (state.deal != null && update.revision < state.dealRevision) return
                state = state.copy(deal = update.view, dealRevision = update.revision, message = "")
            }
            is Update.Scores -> {
                val book = ScoreBook.decode(update.encoded) ?: return
                if (book.seats != state.seats && state.seats > 0) return
                state = state.copy(scores = book)
            }
            is Update.Error -> {
                swapSignal(update.reason)?.let { localSignals.tryEmit(it) }
                state = state.copy(message = update.reason)
            }
            is Update.Closed -> {
                val choice = ticket
                if (update.reason == SEAT_GIVEN_AWAY_TEXT && state.phase == RoomPhase.JOINING && choice != null && choice.token.isNotEmpty()) {
                    ticket = choice.copy(token = ""); retryUntil = 0L; reseating = true
                    state = state.copy(phase = RoomPhase.DISCONNECTED)
                    reconnect()
                    return
                }
                if (state.phase == RoomPhase.LOBBY || state.phase == RoomPhase.PLAYING || state.phase == RoomPhase.DISCONNECTED)
                    localSignals.tryEmit(RoomSignal.CLOSED)
                else if (state.phase == RoomPhase.JOINING) localSignals.tryEmit(RoomSignal.CONNECTION_FAILED)
                val t = state.transport
                resetTransport(); clearTicket(); retryUntil = 0L
                state = RoomState(transport = t, message = if (dissolving) "棋桌已解散" else update.reason)
                dissolving = false
            }
        }
    }

    private fun clearReplay() {
        replayGeneration++; replaying = false; syncing = false; latestSnapshot = null; pendingSteps.clear()
    }
    private fun replayLatest() {
        val snapshot = latestSnapshot ?: return
        latestSnapshot = null
        replaying = true
        val epoch = replayGeneration
        fun commit(table: TableSession?) {
            if (epoch != replayGeneration || snapshot.match != match || state.phase != RoomPhase.PLAYING) return
            replaying = false
            // A newer snapshot supersedes the journal that was decoding.
            if (latestSnapshot != null) { replayLatest(); return }
            if (table == null || table.game != state.game || table.playerCount != state.seats) {
                onDisconnect("棋局同步数据无效", false); return
            }
            syncing = false; state = state.copy(table = table, revision = table.revision)
            while (pendingSteps.isNotEmpty() && !syncing) acceptStep(pendingSteps.removeFirst())
        }
        if (snapshot.encoded.length < 128) commit(TableSession.decode(snapshot.encoded))
        else replays.execute {
            val result = runCatching { TableSession.decode(snapshot.encoded) }.getOrNull()
            main.post { commit(result) }
        }
    }
    private fun acceptStep(update: Update.Step) {
        val table = state.table
        if (table != null && update.revision <= table.revision) return
        if (table == null || update.revision != table.revision + 1 || !table.apply(update.action, update.seat)) {
            syncing = true; pendingSteps.clear()
            hostLink?.send(RoomWire.encode(Request.Sync)); return
        }
        state = state.copy(table = table, revision = table.revision, message = "")
    }
    private fun withPortrait(member: SeatInfo) = member.copy(avatar = if (member.avatar.startsWith('h')) portraits[member.avatar] ?: "p0" else member.avatar)

    private fun joinTimeout(id: Int) {
        val attempt = ++timeoutSequence
        main.postDelayed({
            if (id == generation && attempt == timeoutSequence && state.phase == RoomPhase.JOINING && !state.spectatorOffer && directOffer == null) onDisconnect("寻找或连接房间超时，请确认对方已打开兼容的弈叙棋桌。", true)
        }, if (state.transport == NearbyTransport.BLE) 60_000 else 15_000)
    }
    private fun tick(id: Int) {
        main.postDelayed({ if (id == generation && authority != null) { authority?.tick(); tick(id) } }, 1000)
    }
    private fun onDisconnect(reason: String, retry: Boolean) {
        val choice = ticket
        val previous = state
        if (previous.phase == RoomPhase.JOINING && choice?.endpoint != null && choice.token.isNotEmpty()) preferDiscovery = !waitingForDiscovery
        resetTransport()
        if (choice == null || choice.token.isEmpty() && !reseating) {
            if (previous.phase != RoomPhase.IDLE) localSignals.tryEmit(RoomSignal.CONNECTION_FAILED)
            clearTicket(); state = RoomState(transport = previous.transport, message = reason); return
        }
        state = previous.copy(phase = RoomPhase.DISCONNECTED, paused = true, message = reason)
        dropped = retry
        if (!retry) return
        val now = SystemClock.elapsedRealtime()
        if (retryUntil == 0L) retryUntil = now + 30_000
        val id = generation
        if (now < retryUntil) main.postDelayed({ if (id == generation && state.phase == RoomPhase.DISCONNECTED) reconnect() }, 1800)
        else retryUntil = 0L
    }
    private inline fun safely(block: () -> Unit) {
        try { block() } catch (_: SecurityException) { onDisconnect("缺少附近设备权限，请在系统设置中允许后重试", false) }
        catch (_: Exception) { onDisconnect("通信设备不可用，请检查连接后重试", false) }
    }
    private fun resetTransport(afterFlush: Boolean = false) {
        generation++; val old = transport
        transport = null; authority = null; hostLink = null; nonce = null; roomLevel = 0; roomAsks = RoomAsks.NONE
        coming?.second?.complete(null); showing = ""
        directOffer = null; requestingDescription = false; joinSent = false; lanEndpoints = emptyList()
        clearReplay(); waitingForDiscovery = false; incoming.clear(); portraits.clear(); match = 0
        if (afterFlush && old != null) main.postDelayed({ old.close() }, 500)
        else old?.close()
    }

    private fun loadTicket(): Ticket? = runCatching {
        val code = preferences.getString("code", "").orEmpty()
        val token = preferences.getString("token", "").orEmpty()
        require(code.matches(Regex("[0-9]{4}"))); UUID.fromString(token)
        val kind = NearbyTransport.valueOf(preferences.getString("kind", "").orEmpty())
        val instance = preferences.getString("instance", "").orEmpty()
        require(instance.matches(Regex("[a-f0-9]{14}")))
        val publicKey = preferences.getString("sign-public", "").orEmpty().also { require(it.length in 64..256) }
        val privateKey = preferences.getString("sign-private", "").orEmpty().also { require(it.length in 64..1024) }
        Ticket(NearbyRoom(code, "", kind, instance), PlayerNickname.saved(preferences.getString("name", null)),
            preferences.getBoolean("watch", false), preferences.getString("avatar", "p0") ?: "p0", RoomIdentity(publicKey, privateKey), token,
            if (kind == NearbyTransport.LAN) preferences.getString("lan-endpoint", null)?.let(LanEndpoint::parse) else null,
            preferences.getLong("owner", 0L).takeIf { it > 0 })
    }.getOrNull()
    private fun saveTicket(value: Ticket) {
        preferences.edit().putString("code", value.room.id).putString("kind", value.room.transport.name).putString("instance", value.room.instance)
            .putString("lan-endpoint", value.endpoint?.address)
            .putString("sign-public", value.identity.publicKey).putString("sign-private", value.identity.privateKey)
            .putString("token", value.token).putString("name", value.name).putString("avatar", value.avatar)
            .putBoolean("watch", value.spectator).putLong("owner", value.owner ?: 0L).apply()
    }
    /**
     * This device's key in the room [instance], the same one each time it comes in, so that the room knows whose results
     * are whose. Only the last few rooms are kept.
     */
    private fun keyFor(instance: String): RoomIdentity {
        if (instance.isEmpty()) return RoomIdentity.create()
        val kept = keys.getString("rooms", null).orEmpty().split('\n').map { it.split(' ') }.filter { it.size == 3 }
        val mine = kept.find { it[0] == instance } ?: RoomIdentity.create().let { listOf(instance, it.publicKey, it.privateKey) }
        keys.edit().putString("rooms", (listOf(mine) + (kept - setOf(mine))).take(4).joinToString("\n") { it.joinToString(" ") }).apply()
        return RoomIdentity(mine[1], mine[2])
    }
    private fun clearTicket() { ticket = null; preferDiscovery = false; dropped = false; reseating = false; preferences.edit().clear().apply() }

    companion object {
        /** The note a remembered room starts with; the lobby card already says the same, so the page hides it there. */
        const val RESTORED_HINT = "上次的房间可尝试重连"
        /** For a sticker's picture to come from the phone the room is on: long enough that no second one queues up behind it. */
        private const val FETCH_TIME = 25_000L
        const val DISSOLVE_OFFLINE = "和房间断开了，没能解散；你已离开，其他人都走后房间会自动关闭"
        private val replays = Executors.newFixedThreadPool(2) { job -> Thread(job, "kb-room-replay").apply { isDaemon = true } }
        @Volatile private var instance: RoomController? = null
        /** The controller, if anything has used it yet. */
        val current: RoomController? get() = instance
        fun get(context: Context): RoomController = instance ?: synchronized(this) {
            instance ?: RoomController(context.applicationContext).also { instance = it }
        }
    }
}
