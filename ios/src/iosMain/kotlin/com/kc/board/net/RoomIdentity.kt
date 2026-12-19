package com.kc.board.net

import java.security.SecureRandom
import java.io.toBytes
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.CoreFoundation.*
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSNumber
import platform.Security.*

/**
 * A separate signing key per room, byte for byte what Android sends: the public key as X.509 SubjectPublicKeyInfo and
 * ECDSA signatures over P-256 and SHA-256 in DER. The private key is kept in the iPhone's own form (04 ‖ X ‖ Y ‖ K).
 */
internal class RoomIdentity(val publicKey: String, val privateKey: String) {
    fun sign(code: String, instance: String, nonce: String, token: String): String {
        val key = checkNotNull(load(unhex(privateKey, 512), private = true)) { "bad key" }
        return owned(key) {
            owned(cfData(message(code, instance, nonce, token, publicKey))) { text ->
                val signed = checkNotNull(SecKeyCreateSignature(key, ALGORITHM, text, null)) { "cannot sign" }
                hex((CFBridgingRelease(signed) as NSData).toBytes())
            }
        }
    }

    companion object {
        private val ALGORITHM get() = kSecKeyAlgorithmECDSASignatureMessageX962SHA256
        /** SEQUENCE { SEQUENCE { id-ecPublicKey, prime256v1 }, BIT STRING } up to the 65-byte point. */
        private val HEADER = unhex("3059301306072a8648ce3d020106082a8648ce3d030107034200", 128)

        fun create(): RoomIdentity {
            val wanted = attributes(null)
            val key = owned(wanted) { checkNotNull(SecKeyCreateRandomKey(it, null)) { "cannot make a key" } }
            return owned(key) {
                val secret = external(key)
                val point = owned(checkNotNull(SecKeyCopyPublicKey(key))) { external(it) }
                RoomIdentity(hex(HEADER + point), hex(secret))
            }
        }
        fun challenge(random: SecureRandom) = hex(random.nextBytes(24))
        fun verify(code: String, instance: String, nonce: String, join: Request.Join): Boolean = runCatching {
            val spki = unhex(join.publicKey, 128)
            check(spki.size == HEADER.size + 65 && spki.copyOf(HEADER.size).contentEquals(HEADER))
            val key = checkNotNull(load(spki.copyOfRange(HEADER.size, spki.size), private = false))
            owned(key) {
                owned(cfData(message(code, instance, nonce, join.token, join.publicKey))) { text ->
                    owned(cfData(unhex(join.signature, 80))) { SecKeyVerifySignature(key, ALGORITHM, text, it, null) }
                }
            }
        }.getOrDefault(false)

        private fun attributes(private: Boolean?): CFMutableDictionaryRef = checkNotNull(
            CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr),
        ).also { d ->
            CFDictionarySetValue(d, kSecAttrKeyType, kSecAttrKeyTypeECSECPrimeRandom)
            val bits = CFBridgingRetain(NSNumber(int = 256))
            CFDictionarySetValue(d, kSecAttrKeySizeInBits, bits)
            CFRelease(bits)
            if (private != null) CFDictionarySetValue(d, kSecAttrKeyClass, if (private) kSecAttrKeyClassPrivate else kSecAttrKeyClassPublic)
        }

        private fun load(bytes: ByteArray, private: Boolean): SecKeyRef? =
            owned(attributes(private)) { form -> owned(cfData(bytes)) { SecKeyCreateWithData(it, form, null) } }

        private fun external(key: SecKeyRef): ByteArray =
            (CFBridgingRelease(checkNotNull(SecKeyCopyExternalRepresentation(key, null)) { "cannot export the key" }) as NSData).toBytes()

        private fun cfData(bytes: ByteArray): CFDataRef =
            checkNotNull(bytes.usePinned { CFDataCreate(null, it.addressOf(0).reinterpret(), bytes.size.convert()) })

        private inline fun <C : CFTypeRef, T> owned(value: C, block: (C) -> T): T = try { block(value) } finally { CFRelease(value) }

        private fun message(code: String, instance: String, nonce: String, token: String, publicKey: String) =
            listOf("KBoard/room-proof/1", code, instance, nonce, token, publicKey).joinToString("|").encodeToByteArray()
        private fun hex(data: ByteArray) = data.joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
        private fun unhex(text: String, maxBytes: Int): ByteArray {
            require(text.length in 2..maxBytes * 2 && text.length % 2 == 0 && text.all { it in '0'..'9' || it in 'a'..'f' })
            return ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        }
    }
}
