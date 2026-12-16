package dev.ondt.zulip.push

import com.goterl.lazysodium.LazySodium
import com.goterl.lazysodium.LazySodiumAndroid
import com.goterl.lazysodium.SodiumAndroid
import java.security.MessageDigest
import java.security.SecureRandom

/** The three crypto steps of Zulip's encrypted push protocol. */
object PushCrypto {
    /** Prefix byte meaning "libsodium SecretBox". */
    private const val SECRETBOX_PREFIX: Byte = 0x31
    private const val SEAL_OVERHEAD = 48 // ephemeral public key (32) + MAC (16)
    private const val NONCE_BYTES = 24
    private const val MAC_BYTES = 16

    /** Replaced in unit tests, which run on the desktop build of libsodium. */
    var sodium: () -> LazySodium = {
        val instance = LazySodiumAndroid(SodiumAndroid())
        sodium = { instance }
        instance
    }

    /** One prefix byte followed by a random 32-byte key. */
    fun newPushKey(): ByteArray =
        byteArrayOf(SECRETBOX_PREFIX) + ByteArray(32).also { SecureRandom().nextBytes(it) }

    /** Random unsigned 32-bit ID the server echoes back with every push. */
    fun newPushKeyId(): Long = SecureRandom().nextInt().toLong() and 0xFFFFFFFFL

    /** First 8 bytes of SHA-256(token). */
    fun tokenId(token: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).copyOf(8)

    /** crypto_box_seal: only the holder of the bouncer's private key can open this. */
    fun sealToBouncer(bouncerPublicKey: ByteArray, plaintext: ByteArray): ByteArray {
        require(bouncerPublicKey.size == 32) { "Bouncer public key must be 32 bytes" }
        val out = ByteArray(plaintext.size + SEAL_OVERHEAD)
        check(sodium().cryptoBoxSeal(out, plaintext, plaintext.size.toLong(), bouncerPublicKey)) {
            "crypto_box_seal failed"
        }
        return out
    }

    /** Wire format: 24-byte nonce, then crypto_secretbox_easy output. */
    fun decrypt(pushKey: ByteArray, encrypted: ByteArray): ByteArray {
        require(pushKey.size == 33 && pushKey[0] == SECRETBOX_PREFIX) { "Unknown push key type" }
        require(encrypted.size >= NONCE_BYTES + MAC_BYTES) { "Encrypted data too short" }
        val nonce = encrypted.copyOfRange(0, NONCE_BYTES)
        val box = encrypted.copyOfRange(NONCE_BYTES, encrypted.size)
        val out = ByteArray(box.size - MAC_BYTES)
        check(sodium().cryptoSecretBoxOpenEasy(
            out, box, box.size.toLong(), nonce, pushKey.copyOfRange(1, 33))) {
            "Decryption failed: wrong key or corrupted data"
        }
        return out
    }
}
