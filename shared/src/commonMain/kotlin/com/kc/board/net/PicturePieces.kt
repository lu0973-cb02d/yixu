package com.kc.board.net

/** A part of a sticker on its way through a room on a phone, which takes only small messages from its guests. */
class Piece(val key: String, val index: Int, val count: Int, val bytes: ByteArray) {
    companion object {
        /** What a room on a phone takes in one message is 16 KB. */
        const val SIZE = 12 * 1024
        const val MAX_COUNT = (Stickers.MAX_BYTES + SIZE - 1) / SIZE

        fun cut(key: String, picture: ByteArray): List<Piece> {
            val count = (picture.size + SIZE - 1) / SIZE
            return List(count) { i -> Piece(key, i, count, picture.copyOfRange(i * SIZE, minOf((i + 1) * SIZE, picture.size))) }
        }
    }
}

/** Puts the picture with this [key] together again from its pieces, which come in their order. */
class PicturePieces(val key: String) {
    private val got = ArrayList<ByteArray>()

    /** The whole picture has come, and is what its key says and something that can be shown. */
    var picture: ByteArray? = null
        private set
    /** A piece did not fit; nothing more will come of it. */
    var broken = false
        private set

    fun add(piece: Piece) {
        if (broken || picture != null) return
        val last = piece.index == piece.count - 1
        if (piece.key != key || piece.count !in 1..Piece.MAX_COUNT || piece.index != got.size || piece.bytes.isEmpty() ||
            piece.bytes.size > Piece.SIZE || !last && piece.bytes.size < Piece.SIZE) { broken = true; got.clear(); return }
        got += piece.bytes
        if (!last) return
        val whole = ByteArray(got.sumOf { it.size }); var at = 0
        for (part in got) { part.copyInto(whole, at); at += part.size }
        got.clear()
        if (Stickers.key(whole) == key && Stickers.look(whole) != null) picture = whole else broken = true
    }
}
