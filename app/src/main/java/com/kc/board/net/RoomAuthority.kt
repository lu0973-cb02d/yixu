package com.kc.board.net

import com.kc.board.shared.deal.DealGames
import com.kc.board.shared.deal.DealSession
import com.kc.board.shared.deal.DealText
import com.kc.board.shared.deal.computerName
import com.kc.board.shared.games.ludo.LudoMode
import com.kc.board.shared.profile.PlayerNickname
import com.kc.board.shared.score.EveningReport
import com.kc.board.shared.score.RoomLedger
import com.kc.board.shared.score.ScoreBook
import com.kc.board.shared.score.boardResultDeltas
import com.kc.board.shared.table.GameRules
import com.kc.board.shared.table.TableAction
import com.kc.board.shared.table.TableGame
import com.kc.board.shared.table.TableSession
import java.util.UUID
import kotlin.random.Random

/** The pictures that can be shown at a room's table, by their keys, see [Stickers]. */
internal interface RoomPictures {
    /** [account]: whose connection it is, where the server knows that. */
    fun mayShow(account: String, key: String): Boolean
    /** A room on a phone hands the pictures on itself: it asks for those it has not got and [give]s them to the others. */
    val passedOn: Boolean get() = false
    fun give(key: String): ByteArray? = null
    fun take(key: String, picture: ByteArray) {}
}

/** Single-threaded room authority shared by the LAN and GATT adapters. */
internal class RoomAuthority(
    val code: String, game: TableGame, slots: Int, name: String,
    watching: Boolean = false, avatar: String = "p0",
    private val now: () -> Long = System::currentTimeMillis,
    private val die: () -> Int = { Random.nextInt(1, 7) },
    val instance: String = "",
    /** The room's rules, see [GameRules]. */
    rules: String = "",
    /** Deal games: empty seats are played by the host's computer instead of waiting for players. */
    fillComputers: Boolean = false,
    /** Deal games: how long computer players (and stand-ins for dropped players) think before each move. */
    val pace: ComputerPace = ComputerPace.STANDARD,
    /** Shuffles deal-game decks and drives computer choices; rooms pass a secure source. */
    private val random: Random = Random.Default,
    /** Runs [block] on the authority's thread after a delay (computer moves, action timers). */
    private val post: (Long, () -> Unit) -> Unit = { _, _ -> },
    /**
     * Deal games: an AI model for the computer-filled seats (not for stand-ins of dropped players). Given the seat
     * and its encoded view, it answers once, on any thread, with a move or null; null or a move that no longer
     * fits leaves the step to the built-in computer. Null (the default) means the built-in computer throughout.
     */
    private val aiBrain: ((seat: Int, view: String, answer: (String?) -> Unit) -> Unit)? = null,
    /** Null where stickers cannot be shown: Bluetooth is too slow for them. */
    private val pictures: RoomPictures? = null,
    private val onHost: (RoomState) -> Unit
) {
    // What is played here; the moderator may change it between games ([changeGame]).
    var game: TableGame = game
        private set
    var slots: Int = slots
        private set
    var rules: String = rules
        private set
    var fillComputers: Boolean = fillComputers
        private set

    /** Everything won and lost in this room, across games and sittings. */
    private val ledger = RoomLedger()

    private class Member(
        val token: String, var name: String, var avatar: String, var seat: Int, var link: RoomLink?,
        /** Who this is in the [ledger]. */
        var person: String,
        /** What their device can do, see [RoomLevel]. */
        var level: Int,
        var connected: Boolean = true, var ready: Boolean = false, var offlineSince: Long = 0L
    ) {
        var saidAt = Long.MIN_VALUE / 2
        var avatarKey = Avatars.key(avatar)
        val sentAvatars = mutableSetOf<String>()
        var replaced = false
        var publicKey: String = ""
        /** What they are known by when they come back without their token, see [RoomLedger.arrive]. */
        var sign: String = ""
        var avatarAt = Long.MIN_VALUE / 2
        /** Came back as somebody new while this seat was still kept, and took who they are with them. */
        var handedOn = false
        /** What they were last told of the questions at the table, as [RoomAsks.encode] has it, and from which number on they matter to them. */
        var toldAsks = NO_ASKS
        var asksFrom = 0
        /** When they last took a question back, see [RoomAuthority.ASK_PAUSE]. */
        var withdrewAt = Long.MIN_VALUE / 2
        /** The sticker they show as soon as its picture has come. */
        var showing: PicturePieces? = null
        /** An avatar received inside [AVATAR_INTERVAL]; held back so no other broadcast can leak it early. */
        var pendingAvatar: String? = null
    }

    private val host = PlayerNickname.saved(name).let { mine ->
        Member("", mine, avatar.takeIf(Avatars::valid) ?: "p0", if (watching) -1 else 0, null, ledger.stranger(mine), RoomLevel.NOW)
    }
    var onLocalSignal: (RoomSignal) -> Unit = {}
    /** What the room says to its own device, as [send] does to the others. */
    var onExtra: (Update.Extra) -> Unit = {}
    private val members = mutableListOf(host)
    private var moderator: Member? = host
    var terminated = false
        private set
    val canStopDetached get() = terminated || (!host.connected && members.none { it.connected } &&
        members.none { it !== host && it.seat >= 0 && now() - it.offlineSince < GRACE })
    val hasRemoteMember get() = members.any { it !== host && it.connected }
    private class Challenge(val nonce: String, val created: Long) { var joins = 0; var level = 0 }
    private val challenges = mutableMapOf<RoomLink, Challenge>()
    private val secrets = java.security.SecureRandom()
    private val queue = mutableListOf<Member>()
    private val swaps = mutableMapOf<Member, Pair<Member, Long>>()
    /** What one player of a board for two asks the other for, until there is an answer. */
    private class Question(val ask: RoomAsk, val from: Member, val to: Member, val since: Long)
    private var question: Question? = null
    private var lastAsk: RoomAsk? = null
    private var lastEnd: AskEnd? = null
    private var asks = 0
    /** Who was refused what, and how many moves of their own they have to make before they may ask for it again. */
    private val refused = mutableMapOf<Pair<Member, AskKind>, Int>()
    private var match = 0
    val matchId: Int get() = match
    private var table: TableSession? = null
    /** Deal games: the hidden-information table, held only here. */
    private var deal: DealSession? = null
    /** Seats the computer plays this sitting (filled at start; a vacated or long-offline seat joins them). */
    private var computers = emptySet<Int>()
    private var dealChangedAt = 0L
    private var computerPlanned = -1
    /**
     * Deal games: who left, dropped or was replaced during the hand in play, and so knows that hand (seat to token).
     * Until it ends nobody may sit down at any other hand, or a player could leave, return as a watcher and see two.
     */
    private val vacated = mutableSetOf<Pair<Int, String>>()
    /** Who had each seat last, as the score sheet's columns, and the columns everybody was last sent. */
    private var columns = List(slots) { "" }
    private var sentColumns = emptyList<String>()
    /** Who began the last game of a board for two and who did not: that one begins the next. */
    private var began: String? = null
    private var followed: String? = null
    /** The seat that threw first in the last game of 飞行棋; the next one is the seat after it. */
    private var firstThrow = -1
    private val inMatch get() = table != null || deal != null
    /**
     * A board game has ended (or was called off) and its players may ask for another straight from the board:
     * Ready then means 再来一局, and once every seat agrees the moderator starts the next match on the same seats,
     * without the trip back to the waiting room (which stays for changing seats or rules).
     */
    private val rematchOpen get() = deal == null && table.let { it != null && (it.finished || endedEarly) }
    private var endedEarly = false
    private var lastTimeState: Pair<List<Int>, List<String>> = emptyList<Int>() to emptyList()
    private var hostMessage = ""
    init {
        require(slots in 2..9 && slots in game.seatRange)
        require(code.matches(Regex("[0-9]{4}")))
        require(GameRules.valid(game, rules))
    }

    fun refresh() = publish()

    fun issueChallenge(link: RoomLink) {
        if (terminated || challenges.size >= MAX_MEMBERS + 2 || connected(link)) { link.close(); return }
        val nonce = RoomIdentity.challenge(secrets)
        challenges[link] = Challenge(nonce, now())
        link.send(RoomWire.encode(Update.Extra(Update.Extra.HELLO, RoomLevel.NOW.toString())))
        link.send(RoomWire.encode(Update.Challenge(instance, nonce)))
    }

    /** Said before joining by a device that understood the greeting; without it, it is version 2.1.3 or older. */
    fun able(link: RoomLink, level: Int) { challenges[link]?.level = level }

    /** What the table needs of a device now. */
    private fun neededLevel() = maxOf(RoomLevel.of(game, rules), if (table?.modern == true) 1 else 0)

    fun identify(link: RoomLink) {
        if (!terminated && challenges.containsKey(link)) link.send(RoomWire.encode(Update.Description(code, instance, game)))
    }

    /** [account]: whose connection it is, where the server knows that. */
    fun connect(link: RoomLink, join: Request.Join, account: String = "") {
        fun reject(message: String) {
            challenges.remove(link)
            link.send(RoomWire.encode(Update.Closed(message)))
            // Do not rely on the peer: drop the link once the terminal response has been written.
            link.closeGracefully()
        }
        if (terminated) return reject("该房间已关闭")
        if (join.instance != instance) return reject("该房间已更换，请获取新的邀请")
        if (join.code != code || members.any { it.link === link }) return reject("房间码不匹配")
        if (!Avatars.valid(join.avatar)) return reject("头像格式无效，请选择预设头像")
        val level = challenges[link]?.level ?: 0
        if (level < neededLevel()) return reject(RoomLevel.TOO_OLD)
        val existing = join.token.takeIf(String::isNotEmpty)?.let { token -> members.find { it !== host && it.token == token } }
        if (join.token.isNotEmpty() && existing == null) return reject(SEAT_GIVEN_AWAY_TEXT)
        val challenge = challenges[link]
        // Each unauthenticated link gets a few attempts; a full table must not allow endless signature checks.
        if (challenge != null && ++challenge.joins > MAX_JOIN_ATTEMPTS) return reject("尝试次数过多，请重新连接")
        val authentic = challenge != null && now() - challenge.created in 0L..CHALLENGE_TTL &&
            (existing == null || existing.publicKey == join.publicKey) && RoomIdentity.verify(code, instance, challenge.nonce, join)
        if (!authentic) return reject("身份验证失败，请重新连接")
        if (existing?.connected == true) {
            challenges.remove(link)
            link.send(RoomWire.encode(Update.Error("原连接仍在释放，请稍后重连")))
            link.closeGracefully()
            return
        }
        // The table stood still while nobody was here (see [planComputers]); that time is not the returning player's.
        if (members.none { it.connected }) dealChangedAt = now()
        val member = if (existing != null) {
            vacated.remove(existing.seat to existing.token)
            val old = existing.link
            existing.link = link
            old?.close()
            existing.connected = true; existing.offlineSince = 0L; existing.level = level
            existing.sentAvatars.clear(); existing.toldAsks = NO_ASKS; existing.asksFrom = asksOver()
            existing
        } else {
            if (members.size >= MAX_MEMBERS) return reject("房间已满")
            val seat = if (!inMatch && !join.watching) vacant() else -1
            if (!join.watching && seat < 0) { link.send(RoomWire.encode(Update.SeatFull)); return }
            val called = PlayerNickname.saved(join.name)
            // A device keeps its key for a room since 2.2.0; before that it made a new one each time.
            val sign = account.ifEmpty { if (level > 0) join.publicKey else "" }
            // Back under a new token (their app was closed), while the seat they had is still kept: the same person.
            val gone = members.find { !it.connected && it !== host && !it.handedOn && it.sign == sign &&
                (sign.isNotEmpty() || !join.watching && it.name == called && called != PlayerNickname.DEFAULT) }
            val person = gone?.person?.also { ledger.rename(it, called) } ?: ledger.arrive(called, sign, members.map { it.person })
            gone?.let { it.person = ledger.stranger(it.name); it.handedOn = true }
            Member(UUID.randomUUID().toString(), called, join.avatar, seat, link, person, level)
                .also { it.publicKey = join.publicKey; it.sign = sign; it.asksFrom = asksOver(); members.add(it) }
        }
        challenges.remove(link)
        electModerator()
        publish()
        sendTable(member)
        sendDeal(member)
        send(member, scoresUpdate())
    }

    fun connected(link: RoomLink): Boolean = members.any { it.link === link && it.connected }

    fun handle(link: RoomLink?, request: Request) {
        if (terminated) return
        val member = if (link == null) host else members.find { it.link === link && it.connected } ?: return
        when (request) {
            is Request.Join, Request.Identify, is Request.Able -> return
            is Request.Say -> return say(member, request.id)
            is Request.Show -> return show(member, request.key)
            is Request.Fetch -> {
                val picture = pictures?.takeIf { it.passedOn }?.give(request.key) ?: return
                Piece.cut(request.key, picture).forEach { send(member, Update.Part(it)) }
                return
            }
            is Request.Give -> {
                val coming = member.showing?.takeIf { it.key == request.piece.key } ?: return
                coming.add(request.piece)
                val picture = coming.picture
                if (picture != null || coming.broken) member.showing = null
                if (picture != null) { pictures?.take(coming.key, picture); shown(member, coming.key) }
                return
            }
            is Request.Change -> return changeGame(member, request)
            Request.Report -> {
                val report = Update.Extra(Update.Extra.REPORT, EveningReport.of(ledger)?.encode().orEmpty())
                if (member === host) onExtra(report) else send(member, report)
                return
            }
            Request.Start -> { if (member === moderator) startBy(member); return }
            Request.NextRound -> { if (member === moderator) returnToLobbyBy(member); return }
            // Bringing in a substitute for a player who dropped keeps the game going, so any seated player may.
            is Request.Assign -> { if (member === moderator || member.seat >= 0) replaceBy(member, request.seat); return }
            Request.Dissolve -> {
                if (member !== moderator) return
                // Alone (or only with computers) nobody's game is affected.
                if (inPlay && members.any { it !== member && it.connected && it.seat >= 0 }) return fail(member, IN_PLAY_DISSOLVE)
                close(); return
            }
            is Request.Act -> return act(member, request)
            is Request.Adjust -> {
                if (member !== moderator) return fail(member, "只有房主可以调整分数")
                // Someone out of chips is topped up at once; the hand goes on without them anyway.
                val open = deal?.let { DealGames.mayAdjust(game, it.view(DealSession.PUBLIC), request.seat) } ?: !inPlay
                if (!open) return fail(member, "对局进行中不能调整，请等本局（本手）结束")
                adjust(member, request); return
            }
            Request.ResetScores -> {
                if (member !== moderator) return fail(member, "只有房主可以清零")
                if (inPlay) return fail(member, "对局进行中不能清零，请等本局（本手）结束")
                if (deal != null && DealGames.usesChips(game)) return fail(member, "牌局进行中不能清零，请先结束牌局")
                ledger.reset(game, member.name, wallClock()); broadcastScores(); return
            }
            is Request.Profile -> {
                val newName = PlayerNickname.saved(request.name)
                if (!Avatars.valid(request.avatar)) return fail(member, "头像无效，请选择其他图片")
                // Nicknames apply at once (a roster costs no more than a Ready toggle). Avatars are what
                // amplify: each new image is fanned out to every member, so a member changes it at most
                // once per AVATAR_INTERVAL. A later avatar is held back and applied by tick(); the last
                // choice is never lost.
                val avatarChanged = request.avatar != member.avatar
                val holdAvatar = avatarChanged && now() - member.avatarAt < AVATAR_INTERVAL
                member.pendingAvatar = if (holdAvatar) request.avatar else null
                if (newName == member.name && (!avatarChanged || holdAvatar)) return
                member.name = newName
                ledger.rename(member.person, newName)
                if (avatarChanged && !holdAvatar) applyAvatar(member, request.avatar)
            }
            is Request.Ready -> {
                if (inMatch && !rematchOpen || member.seat < 0) return fail(member, "仅大厅内的玩家可以准备")
                member.ready = request.value
            }
            Request.Claim -> {
                if (member.seat >= 0 || member in queue) return
                queue += member
                if (!inMatch) promote()
            }
            Request.Watch -> {
                if (inMatch && member.seat >= 0) return fail(member, "本局结束后可以让座")
                queue.remove(member); cancelSwaps(member)
                member.seat = -1; member.ready = false
                promote()
            }
            is Request.Swap -> {
                if (inMatch || request.seat !in 0 until slots) return
                val other = members.find { it.seat == request.seat && it.connected } ?: return
                if (other === member) return
                if (other in swaps) return fail(member, "对方正在处理换席请求")
                cancelSwaps(member)
                swaps[other] = member to now()
            }
            is Request.Answer -> {
                if (inMatch) return
                val other = swaps.remove(member)?.first ?: return
                if (!request.accept && other.connected) fail(other, member.name + SWAP_DECLINED_SUFFIX)
                if (request.accept && other.connected) {
                    val old = member.seat; member.seat = other.seat; other.seat = old
                    member.ready = false; other.ready = false
                    queue.remove(member); queue.remove(other)
                    cancelSwaps(member); cancelSwaps(other)
                    fail(other, SWAP_ACCEPTED_TEXT)
                }
            }
            is Request.Play -> return play(member, request)
            is Request.Ask -> return ask(member, request.kind)
            is Request.Reply -> return reply(member, request)
            Request.Sync -> {
                sendRoster(member)
                sendTable(member)
                sendDeal(member)
                send(member, scoresUpdate())
                return
            }
            Request.EndInterrupted -> {
                if (!mayEnd(member)) return fail(member, "暂时不能结束中断的对局")
                endedEarly = true; question = null
            }
            is Request.TakeOver -> {
                if (deal != null && member.seat < 0 && request.seat in computers && members.none { it.seat == request.seat }) {
                    if (!mayTakeHand(request.seat)) return fail(member, HAND_CLOSED)
                    queue.remove(member); member.seat = request.seat; member.ready = false
                    computers = computers - request.seat
                    publish(); broadcastDeal(); return
                }
                if (!inMatch || endedEarly || table?.finished == true || member.seat >= 0) return
                val old = members.find { it.seat == request.seat && replaceable(it) } ?: return
                if (!mayTakeHand(request.seat)) return fail(member, HAND_CLOSED)
                transfer(old, member)
                if (deal != null) { publish(); broadcastDeal(); return }
            }
            Request.Leave -> {
                if (member === host) return
                if (deal != null && member.seat >= 0) {
                    // A player leaving a sitting hands the seat to the computer; the sitting continues.
                    computers = computers + member.seat
                    leftHand(member)
                    member.link = null
                    members.remove(member); queue.remove(member); cancelSwaps(member)
                    electModerator(); publish(); planComputers(); return
                }
                if (table != null && member.seat >= 0 && table?.finished == false && !endedEarly) {
                    // An exit from the room is a departure, not a game resignation.
                    member.offlineSince = now() - GRACE
                    member.link = null; member.connected = false; member.ready = false
                    cancelSwaps(member); dropQuestion(member); electModerator(); publish(); return
                }
                member.link = null
                members.remove(member); queue.remove(member); cancelSwaps(member)
                electModerator()
                if (!inMatch) promote()
            }
        }
        publish()
    }

    private fun play(member: Member, request: Request.Play) {
        val active = table ?: return fail(member, "对局尚未开始")
        if (member.seat < 0 || paused() || endedEarly || active.finished) return fail(member, "当前无法走棋")
        if (request.match != match || request.revision != active.revision) {
            handle(member.link, Request.Sync)
            return fail(member, "局面已更新，请重新选择")
        }
        // A player requests a roll with no supplied value. Only this authority draws the die.
        if (request.action is TableAction.Roll) return fail(member, "骰点由房主产生")
        // Versions before 2.3.0 still have the button.
        if (request.action == TableAction.Resign && game == TableGame.LUDO) return fail(member, "飞行棋不能认输，不想下了可以离开房间")
        // Nobody agrees to a draw alone: see [ask].
        if (request.action == TableAction.Draw) return fail(member, "和棋要双方同意")
        val action = request.action ?: run {
            if (game != TableGame.LUDO || member.seat != active.turnSeat) return fail(member, "当前无法掷骰")
            TableAction.Roll(die())
        }
        if (!active.apply(action, member.seat)) return fail(member, "这一步不符合规则")
        // The end of the game says enough by itself. Otherwise going on instead of answering, or of waiting for one's own
        // move back, settles the question too, but not a move that was on its way before its player could see that question.
        if (active.finished) question = null
        question?.let {
            if (member === it.to) { if (now() - it.since >= CROSSING) settle(AskEnd.PLAYED_ON) }
            else if (it.ask.kind == AskKind.UNDO) settle(AskEnd.WITHDRAWN)
        }
        for (kind in AskKind.entries) refused[member to kind]?.let { left -> if (left > 1) refused[member to kind] = left - 1 else refused.remove(member to kind) }
        done(active, member.seat, action)
    }

    /** What [seat] has just done at the board, for everybody, and how the game ended if it did. */
    private fun done(active: TableSession, seat: Int, action: TableAction) {
        val step = RoomWire.encode(Update.Step(match, active.revision, seat, action))
        // Versions before 2.3.0 know no agreed draw: for those who watch on one the game was called off.
        members.forEach {
            if (action != TableAction.Draw || it.level >= RoomLevel.ASKS) it.link?.send(step)
            else { sendRoster(it); fail(it, "双方同意和棋") }
        }
        hostMessage = ""
        if (active.finished) {
            val seats = people()
            val outcome = (active.winnerSeat?.let { "${ledger.name(seats[it])} 胜" } ?: if (active.drawAgreed) "双方同意和棋" else "和棋") +
                if (active.mode != LudoMode.STANDARD) " · ${active.mode.title}" else ""
            ledger.record(game, seats, boardResultDeltas(game, slots, active.winnerSeat), "第 $match 局：$outcome", wallClock(), active.hits)
            broadcastScores()
        }
        tellAsks()
        onHost(view(host))
    }

    // ---- 悔棋 and 求和: one player of a board for two asks, the other decides, and the game goes on meanwhile ----

    /** Why [by] may not ask for [kind] at this moment, or null if they may. */
    private fun bar(by: Member, kind: AskKind, active: TableSession): AskBar? {
        val other = members.find { it.seat == 1 - by.seat }
        return when {
            question != null -> AskBar.OPEN
            other?.connected != true -> AskBar.AWAY
            other.level < RoomLevel.ASKS -> AskBar.OLD
            kind == AskKind.UNDO && !active.canUndoToSeat(by.seat) -> AskBar.NOTHING
            by to kind in refused -> AskBar.REFUSED
            else -> null
        }
    }

    private fun asksOf(me: Member): RoomAsks {
        val active = table?.takeIf { me.seat >= 0 && !it.finished && !endedEarly }
        val told = lastAsk?.takeIf { it.id > me.asksFrom }
        return RoomAsks(question?.ask, told, lastEnd.takeIf { told != null },
            if (active == null) emptyMap() else AskKind.at(game).associateWith { bar(me, it, active) })
    }

    private fun ask(by: Member, kind: AskKind) {
        val active = table ?: return
        if (by.seat < 0 || active.finished || endedEarly || kind !in AskKind.at(game)) return
        // Pressed again before the first press was heard of.
        if (question?.let { it.from === by && it.ask.kind == kind } == true) return
        bar(by, kind, active)?.let { return fail(by, it.text(kind)) }
        if (now() - by.withdrewAt < ASK_PAUSE) return fail(by, "刚刚收回，稍等一下再提")
        question = Question(RoomAsk(++asks, kind, by.seat), by, members.first { it.seat == 1 - by.seat }, now())
        hostMessage = ""; tellAsks(); onHost(view(host))
    }

    private fun reply(by: Member, reply: Request.Reply) {
        val open = question ?: return
        val active = table ?: return
        // An answer to another question than the one that is open now came too late.
        if (open.ask.id != reply.id || by !== open.to && (by !== open.from || reply.accept)) return
        when {
            by === open.from -> settle(AskEnd.WITHDRAWN)
            !reply.accept -> settle(AskEnd.REFUSED)
            open.ask.kind == AskKind.DRAW -> {
                settle(AskEnd.AGREED)
                if (active.apply(TableAction.Draw, by.seat)) return done(active, by.seat, TableAction.Draw)
            }
            else -> {
                settle(AskEnd.AGREED)
                // A new table, for the owner of the phone as for everybody else: nothing on the screen goes on from the old one.
                table = checkNotNull(TableSession.decode(active.encode())).also { check(it.undoToSeat(open.from.seat)) }
                members.forEach(::sendTable)
            }
        }
        hostMessage = ""; tellAsks(); onHost(view(host))
    }

    /** The open question is over. Who was refused has to play on before asking for the same again. */
    private fun settle(end: AskEnd) {
        val open = question ?: return
        question = null; lastAsk = open.ask; lastEnd = end
        if (end == AskEnd.WITHDRAWN) open.from.withdrewAt = now()
        // Playing on is how a draw is declined at the board; somebody who asked for a move back was only overtaken.
        if (end == AskEnd.REFUSED || end == AskEnd.PLAYED_ON && open.ask.kind == AskKind.DRAW)
            refused[open.from to open.ask.kind] = if (open.ask.kind == AskKind.UNDO) 1 else DRAW_AGAIN
    }

    /** [member] is gone, and with them what they asked, without a word, or were asked. */
    private fun dropQuestion(member: Member) {
        question?.let { if (member === it.from) question = null else if (member === it.to) settle(AskEnd.UNANSWERED) }
    }

    /** The number of the last question that is over: whoever comes in now is not told how it ended. */
    private fun asksOver() = if (question == null) asks else asks - 1

    private fun forgetQuestions() { question = null; lastAsk = null; lastEnd = null; refused.clear() }

    /** Tells everybody what has changed for them about the questions at the table. */
    private fun tellAsks() {
        for (member in members) if (member !== host && member.connected && member.level >= RoomLevel.ASKS) {
            val text = asksOf(member).encode()
            if (text != member.toldAsks) { member.toldAsks = text; send(member, Update.Extra(Update.Extra.ASK, text)) }
        }
    }

    /** The board as [member]'s version can read it. */
    private fun sendTable(member: Member) {
        table?.let { send(member, Update.Snapshot(match, it.encode(before230 = member.level < RoomLevel.ASKS))) }
    }

    private fun act(member: Member, request: Request.Act) {
        val active = deal ?: return fail(member, "牌局尚未开始")
        if (member.seat < 0) return fail(member, "观战时不能操作")
        if (request.match != match || request.revision != active.revision) {
            sendDeal(member)
            return fail(member, "牌面已更新，请重新选择")
        }
        if (!active.act(member.seat, request.move)) return fail(member, "这一步不符合规则")
        hostMessage = ""
        dealChanged()
    }

    /** After every accepted deal change: settle scores, fan out per-seat views, schedule computers. */
    private fun dealChanged() {
        val active = deal ?: return
        dealChangedAt = now()
        if (active.betweenHands) vacated.clear()
        active.takeSettlement()?.let { result ->
            ledger.record(game, people(), result.deltas, result.summary, wallClock()); broadcastScores()
        }
        val seatedByComputer = (0 until slots).filter { seat -> seat in computers || members.none { it.seat == seat } }
        val topUps = DealGames.topUpComputers(game, rules, active, seatedByComputer)
        if (topUps.isNotEmpty()) {
            val seats = people()
            for ((seat, delta) in topUps) ledger.adjust(game, seats[seat], delta, "电脑补充筹码", "自动", wallClock())
            broadcastScores()
        }
        broadcastDeal()
        onHost(view(host))
        planComputers()
    }

    private fun computerDriven(seat: Int): Boolean = seat in computers || members.none { it.seat == seat } ||
        members.any { it.seat == seat && !it.connected && now() - it.offlineSince >= STAND_IN_DELAY }

    /**
     * A game or a hand is being played. The moderator then has no say over it: no dissolving, adjusting (but for
     * seats the hand goes on without) or resetting until the game ends or the hand is settled (a player who leaves
     * cannot stop it either).
     */
    val inPlay: Boolean get() = deal?.let { !it.betweenHands } ?: table.let { it != null && !it.finished && !endedEarly }

    private fun leftHand(member: Member) {
        if (member.seat >= 0 && deal?.betweenHands == false) vacated += member.seat to member.token
    }

    /** Blackjack is played open; in the other deal games see [vacated]. */
    private fun mayTakeHand(seat: Int): Boolean =
        game == TableGame.BLACKJACK || deal?.betweenHands != false || vacated.all { it.first == seat }

    /** A model is thinking for a computer seat; its answer re-plans whatever changed meanwhile. */
    private var aiPending = false

    /** With nobody connected (a server room everyone dropped from) the table waits: no moves, no timers. */
    private fun planComputers() {
        val active = deal ?: return
        if (members.none { it.connected }) return
        val due = active.waiting().filter(::computerDriven)
        if (due.isEmpty() || computerPlanned == active.revision) return
        computerPlanned = active.revision
        val revision = active.revision
        val sitting = match
        // Choose now and wait a pace that suits the move, so a raise looks considered and a ready-up is quick.
        val seat = due.min()
        val brain = aiBrain
        if (brain != null && seat in computers) {
            if (aiPending) return
            aiPending = true
            brain(seat, active.view(seat)) { asked ->
                post(0) {
                    aiPending = false
                    val current = deal
                    if (terminated) return@post
                    if (current == null || sitting != match) { planComputers(); return@post }
                    computerPlanned = -1
                    if (!computerDriven(seat)) { planComputers(); return@post }
                    // Others may have acted meanwhile (bets are placed together); an answer that is still legal stands.
                    if (asked != null && current.act(seat, asked)) { dealChanged(); return@post }
                    // The table moved on and the answer no longer fits: ask about the new state.
                    if (current.revision != revision) { planComputers(); return@post }
                    val fallback = current.computerMove(seat, COMPUTER_LEVEL, random)
                    if (fallback != null && current.act(seat, fallback)) dealChanged() else planComputers()
                }
            }
            return
        }
        val move = active.computerMove(seat, COMPUTER_LEVEL, random) ?: return
        post(pace.delayFor(game, move, random)) {
            val current = deal
            if (terminated || current == null || sitting != match || current.revision != revision) return@post
            computerPlanned = -1
            if (members.any { it.connected } && computerDriven(seat) && current.act(seat, move)) dealChanged()
        }
    }

    private fun adjust(by: Member, request: Request.Adjust) {
        // Checked before any chips move: the score sheet refuses more than this at a time.
        if (request.seat !in 0 until slots || request.delta == 0 || request.delta !in -ScoreBook.MAX_ADJUST..ScoreBook.MAX_ADJUST)
            return fail(by, "调整无效")
        val person = people()[request.seat]
        if (person.startsWith(NOBODY)) return fail(by, "这个座位还没有人坐过，坐下后再调整")
        val note = request.note.ifBlank { if (DealGames.usesChips(game)) "补充筹码" else "手动调整" }
        val active = deal
        if (active != null && DealGames.usesChips(game) && !active.adjustBalance(request.seat, request.delta))
            return fail(by, "筹码不能调成负数")
        ledger.adjust(game, person, request.delta, note, by.name, wallClock())
        broadcastScores()
        // Whoever is to act starts their time anew: a move on its way crossed this change and has to be made again.
        if (active != null) dealChanged() else onHost(view(host))
    }

    /** Who the score sheet's columns are for: whoever has the seat, or had it last while it stands empty. */
    private fun people(): List<String> {
        columns = List(slots) { seat ->
            members.find { it.seat == seat }?.person
                ?: if (seat in computers) "c$seat".also { ledger.rename(it, computerName(seat)) }
                else columns.getOrNull(seat)?.takeIf { last -> last.isNotEmpty() && members.none { it.seat >= 0 && it.person == last } }
                    ?: "$NOBODY$seat".also { ledger.rename(it, "${seat + 1} 号位") }
        }
        return columns
    }

    private fun scoresUpdate(): Update.Scores {
        val seats = people()
        // Long names can make a full sheet too large for one message; its oldest lines then count in the totals only.
        return generateSequence(ScoreBook.LIMIT) { it / 2 }.map { ledger.sheet(game, seats, it).encode() }
            .first { it.encodeToByteArray().size <= RoomWire.MAX_SCORES }.let(Update::Scores)
    }

    private fun broadcastScores() {
        sentColumns = people()
        val bytes = RoomWire.encode(scoresUpdate())
        members.filter { it !== host }.forEach { it.link?.send(bytes) }
        onHost(view(host))
    }

    private fun sendDeal(member: Member) {
        val active = deal ?: return
        if (member === host) return
        send(member, Update.Deal(match, active.revision, active.view(if (member.seat >= 0) member.seat else DealSession.PUBLIC)))
    }

    private fun broadcastDeal() { members.forEach(::sendDeal) }

    fun start() = startBy(host)

    private fun startBy(by: Member) {
        if (inMatch && !rematchOpen) return
        if (!canStart()) return fail(by, if (game.isDeal && fillComputers) "请等待在座玩家准备" else "请等待所有席位准备")
        if (match == Int.MAX_VALUE) return
        // A move planned in an earlier sitting and never made must not count as planned in this one.
        computerPlanned = -1
        if (game.isDeal) {
            val created = DealGames.create(game, rules, slots, random) ?: return fail(by, "房间规则无效")
            match++; deal = created; endedEarly = false; hostMessage = ""
            vacated.clear()
            members.forEach { it.ready = false }
            computers = (0 until slots).filter { seat -> members.none { it.seat == seat } }.toSet()
            queue.removeAll { !it.connected }; swaps.clear()
            publish(); dealChanged()
            return
        }
        match++; table = nextBoard(); endedEarly = false; hostMessage = ""; forgetQuestions()
        // Ready is spent on this start; after the match it means 再来一局 again, asked afresh.
        members.forEach { it.ready = false }
        queue.removeAll { !it.connected }; swaps.clear()
        publish()
        members.forEach(::sendTable)
    }

    /** The board of the next match. Whoever began the last one lets the other begin; at 飞行棋 the next seat throws first. */
    private fun nextBoard(): TableSession {
        if (game == TableGame.LUDO) {
            // Versions before 2.2.0 only know games that the first seat begins.
            firstThrow = if (firstThrow < 0 || members.any { it.connected && it.level < 1 }) 0 else (firstThrow + 1) % slots
            return TableSession(game, slots, mode = LudoMode.of(rules) ?: LudoMode.STANDARD, first = firstThrow)
        }
        val first = members.first { it.seat == 0 }; val second = members.first { it.seat == 1 }
        val change = first.person == began || second.person == followed
        if (change) { first.seat = 1; second.seat = 0 }
        began = if (change) second.person else first.person
        followed = if (change) first.person else second.person
        return TableSession(game, slots)
    }

    /** Another game, other rules or another number of seats at this table: no new room and no new code. */
    private fun changeGame(by: Member, to: Request.Change) {
        if (by !== moderator) return fail(by, "只有房主可以换游戏")
        if (inPlay) return fail(by, "这一局（这一手）还没结束，结束后才能换游戏")
        if (to.seats !in 2..9 || to.seats !in to.game.seatRange || !GameRules.valid(to.game, to.rules)) return fail(by, "房间规则无效")
        val behind = members.filter { it.connected && it.level < RoomLevel.of(to.game, to.rules) }
        if (behind.isNotEmpty()) return fail(by, behind.joinToString("、") { it.name } + " 的弈叙还是旧版本，玩不了这个，请先更新")
        if (inMatch) endSitting()
        if (to.game != game) { began = null; followed = null; firstThrow = -1 }
        game = to.game; slots = to.seats; rules = to.rules; fillComputers = to.game.isDeal && to.fill
        hostMessage = ""; columns = emptyList(); sentColumns = emptyList()
        // Fewer seats than people: the moderator and then the others in the order of their seats stay, the rest are next.
        val seated = members.filter { it.seat >= 0 }.sortedBy { if (it === by) -1 else it.seat }
        val staying = seated.take(slots)
        for (member in seated.drop(slots)) { member.seat = -1; if (member.connected) queue += member }
        for (member in staying) if (member.seat >= slots) member.seat = (0 until slots).first { seat -> staying.none { it.seat == seat } }
        members.forEach { it.ready = false }; swaps.clear()
        promote()
        publish(); broadcastScores()
    }

    /** One of the short things to say, to everybody at the table; a person is heard only so often. */
    private fun say(member: Member, id: Int) {
        if (Emote.all.none { it.id == id } || now() - member.saidAt < Emote.PAUSE) return
        member.saidAt = now()
        val said = Update.Extra(Update.Extra.SAY, DealText.Writer().int(member.seat).int(id).text(member.name).toString())
        members.forEach { if (it !== host) send(it, said) }
        if (host.connected) onExtra(said)
    }

    /** A sticker of one's own. It counts as something said; a room on a phone has its picture sent first if it does not know it. */
    private fun show(member: Member, key: String) {
        val shelf = pictures ?: return fail(member, "这个房间发不了自己的表情")
        if (now() - member.saidAt < Emote.PAUSE) return
        member.saidAt = now()
        when {
            shelf.mayShow(member.sign, key) -> shown(member, key)
            shelf.passedOn -> { member.showing = PicturePieces(key); send(member, Update.Extra(Update.Extra.SEND, key)) }
            else -> fail(member, "这张表情已经不在你的表情包里了")
        }
    }

    private fun shown(member: Member, key: String) {
        val said = Update.Extra(Update.Extra.SHOW, DealText.Writer().int(member.seat).text(key).text(member.name).toString())
        members.forEach { if (it !== host) send(it, said) }
        if (host.connected) onExtra(said)
    }

    fun returnToLobby() = returnToLobbyBy(host)

    private fun returnToLobbyBy(by: Member) {
        val sitting = deal
        if (sitting != null) {
            if (!sitting.betweenHands) return fail(by, "请等这一手打完再结束牌局")
        } else if (table == null || (table?.finished == false && !endedEarly)) return fail(by, "请先完成本局")
        endSitting()
        promote()
        publish()
    }

    private fun endSitting() {
        table = null; deal = null; computers = emptySet(); endedEarly = false; forgetQuestions()
        members.filter { !it.connected }.forEach { queue.remove(it) }
        members.removeAll { !it.connected && it !== host }
        if (!host.connected) host.seat = -1
        members.forEach { it.ready = false; it.replaced = false }
    }

    fun replace(seat: Int) = replaceBy(host, seat)

    private fun replaceBy(by: Member, seat: Int) {
        if (!inMatch || endedEarly || table?.finished == true) return
        val old = members.find { it.seat == seat && replaceable(it) } ?: return
        val next = replacementCandidate() ?: return fail(by, "请等待观战者申请上场")
        if (!mayTakeHand(seat)) return fail(by, HAND_CLOSED)
        transfer(old, next)
        publish()
        broadcastDeal()
    }

    private fun transfer(old: Member, next: Member) {
        queue.remove(next)
        val seat = old.seat
        leftHand(old)
        old.seat = -1; old.ready = false; old.replaced = true
        next.seat = seat; next.ready = false
    }

    fun disconnect(link: RoomLink) {
        challenges.remove(link)
        val member = members.find { it.link === link } ?: return
        leftHand(member)
        member.link = null; member.connected = false; member.offlineSince = now(); member.ready = false; member.showing = null
        queue.remove(member); cancelSwaps(member); dropQuestion(member)
        electModerator()
        // Disconnected watchers have no reserved playing seat. Keep their token briefly for replay.
        publish()
    }

    fun tick() {
        val stale = challenges.filterValues { now() - it.created > CHALLENGE_TTL }.keys
        stale.forEach { challenges.remove(it) }
        stale.forEach { link ->
            link.send(RoomWire.encode(Update.Closed("身份验证超时，请重新连接")))
            link.closeGracefully()
        }
        val profileDue = members.filter { it.pendingAvatar != null && now() - it.avatarAt >= AVATAR_INTERVAL }
        profileDue.forEach { m -> m.pendingAvatar?.let { applyAvatar(m, it) }; m.pendingAvatar = null }
        val cutoff = now() - GRACE
        val swapCutoff = now() - 120_000L
        val expired = members.filter { it !== host && !it.connected && it.offlineSince <= cutoff &&
            (!inMatch || (it.seat < 0 && !it.replaced)) }
        members.removeAll(expired.toSet())
        val oldSwaps = swaps.size
        swaps.entries.removeAll { it.value.second <= swapCutoff }
        if (question?.let { now() - it.since >= ASK_TIME } == true) { settle(AskEnd.UNANSWERED); tellAsks(); onHost(view(host)) }
        if (expired.isNotEmpty() && !inMatch) promote()
        deal?.takeIf { members.any { it.connected } }?.let { active ->
            planComputers()
            val seconds = DealGames.actionSeconds(game, rules)
            if (seconds > 0 && now() - dealChangedAt >= seconds * 1000L) {
                // One move at a time, settling after each, so a hand finished by the timer is never skipped.
                val between = active.betweenHands
                for (seat in active.waiting().filterNot(::computerDriven)) {
                    // Over with the move of another: what is asked now has its own time.
                    if (active.betweenHands != between) break
                    if (seat !in active.waiting()) continue
                    active.timeoutMove(seat)?.let { if (active.act(seat, it)) dealChanged() }
                }
            }
        }
        val key = members.filter(::replaceable).map { it.seat } to queue.map { it.token }
        if (key != lastTimeState || expired.isNotEmpty() || oldSwaps != swaps.size || profileDue.isNotEmpty()) {
            lastTimeState = key; publish()
        }
    }

    fun detachHost() {
        if (!host.connected) return
        leftHand(host)
        host.connected = false; host.ready = false; host.offlineSince = now() - GRACE
        if (!inMatch) host.seat = -1
        queue.remove(host); cancelSwaps(host); dropQuestion(host)
        electModerator()
        if (!inMatch) promote()
        publish()
    }

    private fun electModerator() {
        val current = moderator
        // Without its host (server rooms), a watcher keeps moderation only until someone sits down:
        // only seated players can start, so a friend who came to watch must not hold the room up.
        if (current != null && current !== host && !host.connected && current.seat < 0 && current in members &&
            members.any { it.connected && it.seat >= 0 }) moderator = null
        if (moderator?.let { it in members && it.connected } == true) return
        moderator = members.firstOrNull { it.connected && it.seat >= 0 } ?: members.firstOrNull { it.connected }
    }

    fun close() {
        if (terminated) return
        terminated = true
        val bytes = RoomWire.encode(Update.Closed("房主已关闭房间"))
        members.forEach { it.link?.send(bytes) }
    }

    private fun canStart(): Boolean {
        if (inMatch && !rematchOpen) return false
        if (game.isDeal && fillComputers) {
            val seated = members.filter { it.seat >= 0 }
            return seated.isNotEmpty() && seated.all { it.connected && it.ready }
        }
        return (0 until slots).all { seat -> members.any { it.seat == seat && it.connected && it.ready } }
    }
    private fun paused() = table?.finished == false && !endedEarly && members.any { it.seat >= 0 && !it.connected && it.seat !in table!!.resignedSeats }
    private fun replaceable(member: Member) = member.seat >= 0 && member.seat !in table?.resignedSeats.orEmpty() && !member.connected && now() - member.offlineSince >= GRACE
    private fun replacementCandidate() = queue.firstOrNull { it.connected && it.seat < 0 }
    private fun mayEnd(member: Member) = (member === moderator || member.seat >= 0) && paused() &&
        members.any(::replaceable) && members.none { it.connected && it.seat < 0 }
    private fun vacant() = (0 until slots).firstOrNull { seat -> members.none { it.seat == seat } } ?: -1
    private fun promote() {
        while (queue.isNotEmpty()) {
            val seat = vacant()
            if (seat < 0) return
            val next = queue.removeAt(0)
            if (next.connected && next.seat < 0) { next.seat = seat; next.ready = false }
        }
    }
    private fun cancelSwaps(member: Member) {
        swaps.remove(member); swaps.entries.removeAll { it.value.first === member }
    }

    private fun view(me: Member) = RoomState(
        phase = if (inMatch) RoomPhase.PLAYING else RoomPhase.LOBBY,
        roomCode = code, instance = instance, matchId = match, game = game, seats = slots, mySeat = me.seat, isHost = me === moderator,
        table = table, revision = table?.revision ?: 0, message = if (me === host) hostMessage else "",
        members = members.filter { it.seat >= 0 }.sortedBy { it.seat }.map {
            SeatInfo(it.seat, it.name, it.connected, it.ready, replaceable(it), if (me === host) it.avatar else it.avatarKey,
                remainingGraceSeconds = if (it.connected) 0 else ((GRACE - (now() - it.offlineSince) + 999) / 1000).toInt().coerceIn(0, 30))
        }, watchers = members.filter { it.connected && it.seat < 0 }.map {
            SeatInfo(-1, it.name, true, false, false, if (me === host) it.avatar else it.avatarKey, it in queue)
        }, spectatorCount = members.count { it.connected && it.seat < 0 }, canStart = me === moderator && canStart(),
        paused = paused(), waitingCount = queue.size, canTakeSeat = me.seat < 0 && me !in queue,
        swapFrom = swaps[me]?.first?.name, canEndInterrupted = mayEnd(me),
        endedEarly = endedEarly || me.level < RoomLevel.ASKS && table?.drawAgreed == true,
        level = RoomLevel.NOW, asks = if (me === host) asksOf(me) else RoomAsks.NONE,
        rules = rules, computers = computers + if (deal != null) (0 until slots).filter(::computerDriven) else emptyList(),
        fillComputers = fillComputers,
        deal = if (me === host) deal?.view(if (me.seat >= 0) me.seat else DealSession.PUBLIC) else null,
        dealRevision = deal?.revision ?: 0,
        scores = if (me === host) ledger.sheet(game, people()) else null,
    )

    private fun applyAvatar(member: Member, avatar: String) {
        member.avatar = avatar; member.avatarKey = Avatars.key(avatar)
        member.avatarAt = now()
    }

    private fun publish() {
        // Seats change in many places (joins, claims, promotions); settle who moderates before telling anyone.
        electModerator()
        onHost(view(host))
        members.filter { it !== host && it.connected }.forEach(::sendRoster)
        tellAsks()
        // Somebody took a seat or changed it: the score sheet's columns go with the people.
        if (people() != sentColumns && ledger.lines.any { it.game == game }) broadcastScores()
    }

    private fun sendRoster(member: Member) {
        val visible = members.filter { it.seat >= 0 || it.connected }
        member.sentAvatars.retainAll(visible.map { it.avatarKey }.toSet())
        for (player in visible) {
            if (player.avatarKey.startsWith('h') && member.sentAvatars.add(player.avatarKey)) {
                send(member, Update.Avatar(player.avatarKey, player.avatar))
            }
        }
        if (member === host) onHost(view(host))
        else send(member, Update.Roster(match, member.token, view(member)))
    }
    private fun send(member: Member, update: Update) { member.link?.send(RoomWire.encode(update)) }
    private fun fail(member: Member, reason: String) {
        if (member === host) {
            hostMessage = reason
            swapSignal(reason)?.let(onLocalSignal)
            onHost(view(host))
        } else send(member, Update.Error(reason))
    }

    companion object {
        const val IN_PLAY_DISSOLVE = "对局进行中不能解散房间，请等本局（本手）结束"
        const val HAND_CLOSED = "这一手有人中途离场，请等下一手再接替"
        const val GRACE = 30_000L
        const val MAX_MEMBERS = 12
        /** Unauthenticated links (and their challenges) live this long; the controller timer shares it.
         *  45 s leaves room for a BLE Join with an 11 KB avatar at the 23-byte default MTU. */
        const val CHALLENGE_TTL = 45_000L
        const val MAX_JOIN_ATTEMPTS = 3
        const val AVATAR_INTERVAL = 3_000L
        /** An offline deal-game player is stood in for by the computer after this long. */
        const val STAND_IN_DELAY = 8_000L
        const val COMPUTER_LEVEL = 1
        /** A question nobody answers is over after this long. */
        const val ASK_TIME = 60_000L
        /** The time a move and a question can take to pass each other on the way. */
        const val CROSSING = 1_000L
        /** Asking and taking it back over and over would only ring at the other end. */
        const val ASK_PAUSE = 2_000L
        /** Moves of one's own between a draw that was declined and the next offer. */
        const val DRAW_AGAIN = 3
        private val NO_ASKS = RoomAsks.NONE.encode()
        /** In the score sheet: a seat that nobody has had yet, followed by its number. */
        private const val NOBODY = "s"
    }

    private fun wallClock() = System.currentTimeMillis()
}
