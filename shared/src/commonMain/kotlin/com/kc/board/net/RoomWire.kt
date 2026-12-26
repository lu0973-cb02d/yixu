package com.kc.board.net

import com.kc.board.shared.profile.PlayerNickname
import com.kc.board.shared.table.TableAction
import com.kc.board.shared.table.TableGame

sealed interface Request {
    data class Join(val code: String, val name: String, val token: String, val watching: Boolean, val avatar: String = "p0", val instance: String = "", val publicKey: String = "", val signature: String = "") : Request
    data class Ready(val value: Boolean) : Request
    data object Claim : Request
    data object Watch : Request
    data class Swap(val seat: Int) : Request
    data class Answer(val accept: Boolean) : Request
    data class Play(val match: Int, val revision: Int, val action: TableAction?) : Request
    data object Sync : Request
    data object EndInterrupted : Request
    data class Profile(val name: String, val avatar: String) : Request
    data class TakeOver(val seat: Int) : Request
    data object Start : Request
    data object NextRound : Request
    data object Dissolve : Request
    data class Assign(val seat: Int) : Request
    data object Leave : Request
    data object Identify : Request
    /** A deal-game move (see each game's move encoding). */
    data class Act(val match: Int, val revision: Int, val move: String) : Request
    /** Moderator-only manual score change, logged with [note]. */
    data class Adjust(val seat: Int, val delta: Int, val note: String) : Request
    data object ResetScores : Request

    // From 2.2.0 on, and sent only to a room that greeted with [Update.Extra.HELLO]: see [RoomLevel].
    /** What this device can do; said before joining. */
    data class Able(val level: Int) : Request
    /** One of [Emote.all]. */
    data class Say(val id: Int) : Request
    /** Moderator only: another game, or other rules, at this table. */
    data class Change(val game: TableGame, val seats: Int, val rules: String, val fill: Boolean) : Request
    data object Report : Request

    // From 2.3.0 on: only for a room of [RoomLevel.ASKS] or higher.
    /** At a board for two: asks the other player for something, see [RoomAsk]. */
    data class Ask(val kind: AskKind) : Request
    /** The answer to the question with this number; from whoever asked, not accepting takes it back. */
    data class Reply(val id: Int, val accept: Boolean) : Request
    /** Shows everybody a sticker of one's own, see [Stickers]. */
    data class Show(val key: String) : Request
    /** Rooms on a phone: the picture of this key, please; and a part of one the room has asked for ([Update.Extra.SEND]). */
    data class Fetch(val key: String) : Request
    data class Give(val piece: Piece) : Request
}

sealed interface Update {
    data class Roster(val match: Int, val token: String, val state: RoomState) : Update
    data class Snapshot(val match: Int, val encoded: String) : Update
    data class Step(val match: Int, val revision: Int, val seat: Int, val action: TableAction) : Update
    data class Challenge(val instance: String, val nonce: String) : Update
    data object SeatFull : Update
    data class Avatar(val key: String, val data: String) : Update
    data class Error(val reason: String) : Update
    data class Closed(val reason: String) : Update
    data class Description(val code: String, val instance: String, val game: TableGame) : Update
    /** The deal-game view for the receiving member only. */
    data class Deal(val match: Int, val revision: Int, val view: String) : Update
    data class Scores(val encoded: String) : Update
    /** A part of the picture somebody has asked for with [Request.Fetch]. */
    data class Part(val piece: Piece) : Update
    /**
     * Anything older versions do not know. It travels as a portrait whose key is none, which they pass over in
     * silence, so a room can say it to everybody without asking who is there.
     */
    data class Extra(val kind: String, val data: String) : Update {
        companion object {
            /** The first word to every connection: the room's [RoomLevel]. */
            const val HELLO = "hello"
            /** Somebody said something: seat (-1 for a watcher), the number of the [Emote] and their name. */
            const val SAY = "say"
            /** The answer to [Request.Report]. */
            const val REPORT = "report"
            /** What the players of a board ask each other, see [RoomAsks]; to every member as it concerns them. */
            const val ASK = "ask"
            /** Somebody shows a sticker of their own: seat (-1 for a watcher), its key and their name. */
            const val SHOW = "show"
            /** Rooms on a phone, to whoever shows a sticker that the room does not have: send it, that is the one of this key. */
            const val SEND = "send"
        }
    }
}

object RoomWire {
    const val MAX_FRAME = 512 * 1024
    /** 2: deal games, seats up to 9, computer seats, room rules and score sheets (1.2.0). */
    const val VERSION = 3
    const val MAX_MOVE = 64
    const val MAX_RULES = 512
    const val MAX_NOTE = 120
    const val MAX_SCORES = 96 * 1024
    private const val HEADER = 0x4b42
    /** Marks an [Update.Extra] among the portraits; a real key starts with "h" or "p". */
    private const val EXTRA = "x:"
    /** Members of one room, seated and watching (the authority enforces it, the decoder bounds lists by it). */
    const val MAX_MEMBERS = 12

    fun encode(packet: Request): ByteArray = write {
        when (packet) {
            is Request.Join -> {
                writeByte(1); string(packet.code, 12); string(packet.name, 96); string(packet.token, 64)
                writeBoolean(packet.watching); string(packet.avatar, Avatars.MAX_TEXT); string(packet.instance, 14); string(packet.publicKey, 256); string(packet.signature, 160)
            }
            is Request.Ready -> { writeByte(2); writeBoolean(packet.value) }
            Request.Claim -> writeByte(3)
            Request.Watch -> writeByte(4)
            is Request.Swap -> { writeByte(5); writeByte(packet.seat) }
            is Request.Answer -> { writeByte(6); writeBoolean(packet.accept) }
            is Request.Play -> {
                writeByte(7); writeInt(packet.match); writeInt(packet.revision)
                string(packet.action?.encode().orEmpty(), 128)
            }
            Request.Sync -> writeByte(8)
            Request.EndInterrupted -> writeByte(9)
            is Request.Profile -> { writeByte(12); string(packet.name, 96); string(packet.avatar, Avatars.MAX_TEXT) }
            Request.Start -> writeByte(13)
            Request.NextRound -> writeByte(14)
            Request.Dissolve -> writeByte(15)
            is Request.Assign -> { writeByte(16); writeByte(packet.seat) }
            Request.Leave -> writeByte(10)
            Request.Identify -> writeByte(17)
            is Request.TakeOver -> { writeByte(11); writeByte(packet.seat) }
            is Request.Act -> { writeByte(18); writeInt(packet.match); writeInt(packet.revision); string(packet.move, MAX_MOVE) }
            is Request.Adjust -> { writeByte(19); writeByte(packet.seat); writeInt(packet.delta); string(packet.note, MAX_NOTE) }
            Request.ResetScores -> writeByte(20)
            is Request.Able -> { writeByte(21); writeByte(packet.level) }
            is Request.Say -> { writeByte(22); writeByte(packet.id) }
            is Request.Change -> { writeByte(23); writeByte(packet.game.ordinal); writeByte(packet.seats); string(packet.rules, MAX_RULES); writeBoolean(packet.fill) }
            Request.Report -> writeByte(24)
            is Request.Ask -> { writeByte(25); writeByte(packet.kind.ordinal) }
            is Request.Reply -> { writeByte(26); writeInt(packet.id); writeBoolean(packet.accept) }
            is Request.Show -> { writeByte(27); string(packet.key, 64) }
            is Request.Fetch -> { writeByte(28); string(packet.key, 64) }
            is Request.Give -> { writeByte(29); piece(packet.piece) }
        }
    }

    fun request(bytes: ByteArray): Request? = read(bytes) {
        when (readUnsignedByte()) {
            1 -> Request.Join(string(12), string(96), string(64), readBoolean(), string(Avatars.MAX_TEXT), string(14), string(256), string(160))
            2 -> Request.Ready(readBoolean())
            3 -> Request.Claim
            4 -> Request.Watch
            5 -> Request.Swap(readByte().toInt())
            6 -> Request.Answer(readBoolean())
            7 -> {
                val match = readInt()
                val revision = readInt()
                val encoded = string(128)
                Request.Play(match, revision, if (encoded.isEmpty()) null else requireNotNull(TableAction.decode(encoded)))
            }
            8 -> Request.Sync
            9 -> Request.EndInterrupted
            10 -> Request.Leave
            11 -> Request.TakeOver(readByte().toInt())
            12 -> Request.Profile(string(96), string(Avatars.MAX_TEXT))
            13 -> Request.Start
            14 -> Request.NextRound
            15 -> Request.Dissolve
            16 -> Request.Assign(readByte().toInt())
            17 -> Request.Identify
            18 -> Request.Act(readInt(), readInt(), string(MAX_MOVE).also { require(it.isNotEmpty()) })
            19 -> Request.Adjust(readByte().toInt(), readInt(), string(MAX_NOTE))
            20 -> Request.ResetScores
            21 -> Request.Able(readUnsignedByte())
            22 -> Request.Say(readUnsignedByte())
            23 -> Request.Change(TableGame.entries[readUnsignedByte()], readUnsignedByte(), string(MAX_RULES), readBoolean())
            24 -> Request.Report
            25 -> Request.Ask(AskKind.entries[readUnsignedByte()])
            26 -> Request.Reply(readInt(), readBoolean())
            27 -> Request.Show(string(64).also { require(Stickers.validKey(it)) })
            28 -> Request.Fetch(string(64).also { require(Stickers.validKey(it)) })
            29 -> Request.Give(piece())
            else -> error("未知命令")
        }
    }

    fun encode(packet: Update): ByteArray = write {
        when (packet) {
            is Update.Roster -> with(packet.state) {
                writeByte(20); writeInt(packet.match); string(packet.token, 64); string(roomCode, 12); string(instance, 14)
                writeByte(game.ordinal); writeByte(seats); writeByte(mySeat)
                writeBoolean(phase == RoomPhase.PLAYING); writeBoolean(paused); writeBoolean(endedEarly); writeBoolean(isHost)
                writeBoolean(canStart); writeBoolean(canTakeSeat); writeBoolean(canEndInterrupted)
                writeByte(spectatorCount); writeByte(waitingCount); string(swapFrom.orEmpty(), 96)
                writeByte(watchers.size)
                for (watcher in watchers) { string(watcher.name, 96); string(watcher.avatar, 80); writeBoolean(watcher.queued) }
                writeByte(members.size)
                for (member in members) {
                    writeByte(member.seat); string(member.name, 96); writeBoolean(member.connected)
                    writeBoolean(member.ready); writeBoolean(member.replaceable); string(member.avatar, 80); writeByte(member.remainingGraceSeconds)
                }
                string(rules, MAX_RULES); writeShort(computers.fold(0) { m, s -> m or (1 shl s) }); writeBoolean(fillComputers)
            }
            is Update.Snapshot -> { writeByte(21); writeInt(packet.match); string(packet.encoded, MAX_FRAME - 16) }
            is Update.Step -> {
                writeByte(22); writeInt(packet.match); writeInt(packet.revision); writeByte(packet.seat)
                string(packet.action.encode(), 128)
            }
            Update.SeatFull -> writeByte(26)
            is Update.Challenge -> { writeByte(27); string(packet.instance, 14); string(packet.nonce, 48) }
            is Update.Description -> { writeByte(28); string(packet.code, 4); string(packet.instance, 14); writeByte(packet.game.ordinal) }
            is Update.Avatar -> { writeByte(25); string(packet.key, 80); string(packet.data, Avatars.MAX_TEXT) }
            is Update.Extra -> { writeByte(25); string(EXTRA + packet.kind, 80); string(packet.data, Avatars.MAX_TEXT) }
            is Update.Error -> { writeByte(23); string(packet.reason, 400) }
            is Update.Closed -> { writeByte(24); string(packet.reason, 400) }
            is Update.Deal -> { writeByte(29); writeInt(packet.match); writeInt(packet.revision); string(packet.view, MAX_FRAME - 16) }
            is Update.Scores -> { writeByte(30); string(packet.encoded, MAX_SCORES) }
            is Update.Part -> { writeByte(31); piece(packet.piece) }
        }
    }

    fun update(bytes: ByteArray): Update? = read(bytes) {
        when (readUnsignedByte()) {
            20 -> {
                val match = readInt()
                val token = string(64)
                val code = string(12)
                val instance = string(14)
                val game = TableGame.entries[readUnsignedByte()]
                val slots = readUnsignedByte().also { require(it in 2..9 && it in game.seatRange) }
                val me = readByte().toInt().also { require(it in -1 until slots) }
                val phase = if (readBoolean()) RoomPhase.PLAYING else RoomPhase.LOBBY
                val paused = readBoolean(); val ended = readBoolean(); val moderator = readBoolean(); val start = readBoolean()
                val claim = readBoolean(); val end = readBoolean()
                val watching = readUnsignedByte(); val waiting = readUnsignedByte()
                val swap = string(96).takeIf { it.isNotEmpty() }?.let(PlayerNickname::saved)
                val watchers = List(readUnsignedByte().also { require(it <= MAX_MEMBERS) }) {
                    SeatInfo(-1, PlayerNickname.saved(string(96)), true, false, avatar = string(80), queued = readBoolean())
                }
                require(watching == watchers.size)
                val members = List(readUnsignedByte().also { require(it <= slots) }) {
                    SeatInfo(readByte().toInt().also { require(it in 0 until slots) }, PlayerNickname.saved(string(96)),
                        readBoolean(), readBoolean(), readBoolean(), string(80), remainingGraceSeconds = readUnsignedByte().coerceAtMost(30))
                }
                require(members.map { it.seat }.distinct().size == members.size)
                val rules = string(MAX_RULES)
                val mask = readUnsignedShort().also { require(it shr slots == 0) }
                val fill = readBoolean()
                Update.Roster(match, token, RoomState(phase = phase, matchId = match, roomCode = code, instance = instance, game = game, seats = slots,
                    members = members, watchers = watchers, spectatorCount = watching, mySeat = me, isHost = moderator, paused = paused, canStart = start,
                    waitingCount = waiting, canTakeSeat = claim, swapFrom = swap,
                    canEndInterrupted = end, endedEarly = ended, rules = rules,
                    computers = (0 until slots).filter { mask and (1 shl it) != 0 }.toSet(), fillComputers = fill))
            }
            21 -> Update.Snapshot(readInt(), string(MAX_FRAME - 16))
            22 -> Update.Step(readInt(), readInt(), readByte().toInt(), requireNotNull(TableAction.decode(string(128))))
            27 -> Update.Challenge(string(14), string(48))
            28 -> Update.Description(string(4).also { require(it.matches(Regex("[0-9]{4}"))) },
                string(14).also { require(it.matches(Regex("[a-f0-9]{14}"))) }, TableGame.entries[readUnsignedByte()])
            26 -> Update.SeatFull
            25 -> {
                val key = string(80); val data = string(Avatars.MAX_TEXT)
                if (key.startsWith(EXTRA)) Update.Extra(key.removePrefix(EXTRA), data) else Update.Avatar(key, data)
            }
            23 -> Update.Error(string(400))
            24 -> Update.Closed(string(400))
            29 -> Update.Deal(readInt(), readInt(), string(MAX_FRAME - 16))
            30 -> Update.Scores(string(MAX_SCORES))
            31 -> Update.Part(piece())
            else -> error("未知消息")
        }
    }

    private inline fun write(block: WireWriter.() -> Unit): ByteArray =
        WireWriter().apply { writeShort(HEADER); writeByte(VERSION); block() }.toByteArray()

    private inline fun <T> read(bytes: ByteArray, block: WireReader.() -> T): T? {
        if (bytes.size !in 4..MAX_FRAME) return null
        return runCatching {
            val input = WireReader(bytes)
            require(input.readUnsignedShort() == HEADER && input.readUnsignedByte() == VERSION)
            input.block().also { require(input.available == 0) }
        }.getOrNull()
    }

    private fun WireWriter.piece(p: Piece) {
        require(p.bytes.size <= Piece.SIZE)
        string(p.key, 64); writeShort(p.index); writeShort(p.count); writeInt(p.bytes.size); write(p.bytes)
    }

    private fun WireReader.piece(): Piece {
        val key = string(64).also { require(Stickers.validKey(it)) }
        val index = readUnsignedShort(); val count = readUnsignedShort().also { require(it in 1..Piece.MAX_COUNT && index < it) }
        val size = readInt().also { require(it in 1..Piece.SIZE && it <= available) }
        return Piece(key, index, count, readFully(size))
    }

    private fun WireWriter.string(s: String, max: Int) {
        val data = s.encodeToByteArray()
        require(data.size <= max)
        writeInt(data.size); write(data)
    }

    private fun WireReader.string(max: Int): String {
        val size = readInt()
        require(size in 0..max && size <= available)
        return readFully(size).decodeToString()
    }
}
