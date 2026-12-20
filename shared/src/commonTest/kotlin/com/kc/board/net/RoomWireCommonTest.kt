package com.kc.board.net

import com.kc.board.shared.table.TableAction
import com.kc.board.shared.table.TableGame
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Runs on every target, so the browser decodes exactly what the phone and server send. */
class RoomWireCommonTest {
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

    @Test fun sha256KnownAnswers() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", hex(Sha256.digest(ByteArray(0))))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", hex(Sha256.digest("abc".encodeToByteArray())))
        assertEquals("248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            hex(Sha256.digest("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".encodeToByteArray())))
        // One million 'a': many blocks, and a length whose bit count needs more than one byte.
        assertEquals("cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0", hex(Sha256.digest(ByteArray(1_000_000) { 'a'.code.toByte() })))
    }

    @Test fun avatarKeyHashesPhotosOnly() {
        assertEquals("p3", Avatars.key("p3"))
        assertEquals("h" + hex(Sha256.digest("jAAAA".encodeToByteArray())), Avatars.key("jAAAA"))
    }

    @Test fun bytesAreBigEndianLikeDataOutputStream() {
        val w = WireWriter().apply { writeShort(0x4b42); writeByte(3); writeInt(-2); writeBoolean(true); write(byteArrayOf(7, 8)) }
        assertContentEquals(byteArrayOf(0x4b, 0x42, 3, -1, -1, -1, -2, 1, 7, 8), w.toByteArray())
        val r = WireReader(w.toByteArray())
        assertEquals(0x4b42, r.readUnsignedShort()); assertEquals(3, r.readUnsignedByte()); assertEquals(-2, r.readInt())
        assertEquals(true, r.readBoolean()); assertContentEquals(byteArrayOf(7, 8), r.readFully(2)); assertEquals(0, r.available)
    }

    @Test fun requestsAndUpdatesRoundTrip() {
        val requests = listOf(
            Request.Join("1234", "小明😀", "tok", false, "p2", "abcdef01234567", "04ab", "30cd"),
            Request.Ready(true), Request.Claim, Request.Swap(3), Request.Answer(false),
            Request.Play(7, 12, TableAction.decode(TableAction.Place(7, 7).encode())), Request.Play(1, 2, null),
            Request.Profile("名字", "p5"), Request.Act(2, 9, "r40"), Request.Adjust(1, -30, "补记"), Request.ResetScores,
        )
        for (r in requests) assertEquals(r, RoomWire.request(RoomWire.encode(r)))
        val roster = Update.Roster(5, "tok", RoomState(phase = RoomPhase.PLAYING, matchId = 5, roomCode = "4321", instance = "0123456789abcd",
            game = TableGame.HOLDEM, seats = 6, members = listOf(SeatInfo(0, "甲", true, true, avatar = "p1"), SeatInfo(4, "乙", false, false, true, "p2", remainingGraceSeconds = 12)),
            watchers = listOf(SeatInfo(-1, "看客", true, false, avatar = "p0", queued = true)), spectatorCount = 1, mySeat = 4, rules = "b=10",
            computers = setOf(1, 2), fillComputers = true))
        val updates = listOf(roster, Update.Snapshot(5, "x".repeat(3000)), Update.Challenge("0123456789abcd", "n".repeat(48)),
            Update.Description("4321", "0123456789abcd", TableGame.LUDO), Update.Deal(5, 3, "view"), Update.Scores("s"),
            Update.Error("房间已满"), Update.Closed("房主已关闭房间"), Update.SeatFull, Update.Avatar("p1", "p1"))
        for (u in updates) assertEquals(u, RoomWire.update(RoomWire.encode(u)))
    }

    @Test fun truncatedOrTrailingFramesAreRejected() {
        val bytes = RoomWire.encode(Request.Swap(2))
        assertNull(RoomWire.request(bytes.copyOf(bytes.size - 1)))
        assertNull(RoomWire.request(bytes + 0))
        assertNull(RoomWire.update(bytes.copyOf(3)))
    }
}
