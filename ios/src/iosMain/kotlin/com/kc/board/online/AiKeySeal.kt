package com.kc.board.online

/** The player's own AI keys live in a file only this app can open, encrypted by the phone and left out of backups (see AndroidStorage.kt). */
internal object AiKeySeal {
    fun encrypt(text: String): String = text
    fun decrypt(stored: String): String = stored
}
