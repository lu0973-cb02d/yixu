package com.kc.board.net

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals

/** The common byte writer and SHA-256 replaced java.io / java.security; they must produce identical bytes. */
class RoomWireJvmParityTest {
    @Test fun writerMatchesDataOutputStream() {
        val random = Random(7)
        repeat(200) {
            val ours = WireWriter()
            val bytes = ByteArrayOutputStream()
            val theirs = DataOutputStream(bytes)
            repeat(random.nextInt(1, 40)) {
                when (random.nextInt(4)) {
                    0 -> random.nextInt().let { ours.writeByte(it); theirs.writeByte(it) }
                    1 -> random.nextInt().let { ours.writeShort(it); theirs.writeShort(it) }
                    2 -> random.nextInt().let { ours.writeInt(it); theirs.writeInt(it) }
                    else -> random.nextBytes(random.nextInt(0, 300)).let { ours.write(it); theirs.write(it) }
                }
            }
            assertContentEquals(bytes.toByteArray(), ours.toByteArray())
        }
    }

    @Test fun sha256MatchesMessageDigest() {
        val random = Random(11)
        for (size in (0..200) + listOf(1000, 4096, 10925)) {
            val data = random.nextBytes(size)
            assertContentEquals(MessageDigest.getInstance("SHA-256").digest(data), Sha256.digest(data))
        }
    }
}
