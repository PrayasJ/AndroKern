package dev.androkern.installer.migrate

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** The few primitives the migration needs, all from the platform (javax.crypto): HMAC-SHA256, HKDF, SHA-256, hex. */
object Crypto {
    private val rng = SecureRandom()

    fun random(n: Int): ByteArray = ByteArray(n).also { rng.nextBytes(it) }
    fun randomInt(bound: Int): Int = rng.nextInt(bound)

    fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(if (key.isEmpty()) ByteArray(1) else key, "HmacSHA256"))
        for (p in parts) { m.update(intBytes(p.size)); m.update(p) } // length-prefixed: no ambiguity between concatenations
        return m.doFinal()
    }

    /** HKDF-SHA256 (RFC 5869), one output block of 32 bytes is all we need. */
    fun hkdf(ikm: ByteArray, salt: ByteArray, info: String): ByteArray {
        val prk = rawHmac(salt, ikm)
        return rawHmac(prk, info.toByteArray() + byteArrayOf(1))
    }

    private fun rawHmac(key: ByteArray, data: ByteArray): ByteArray {
        val m = Mac.getInstance("HmacSHA256"); m.init(SecretKeySpec(if (key.isEmpty()) ByteArray(32) else key, "HmacSHA256")); return m.doFinal(data)
    }

    fun sha256(vararg parts: ByteArray): ByteArray { val d = MessageDigest.getInstance("SHA-256"); for (p in parts) d.update(p); return d.digest() }
    fun newSha256(): MessageDigest = MessageDigest.getInstance("SHA-256")
    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

    fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }
    fun unhex(s: String): ByteArray { require(s.length % 2 == 0); return ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() } }
    fun intBytes(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
    fun longBytes(v: Long) = ByteArray(8) { (v ushr (56 - 8 * it)).toByte() }
}

/** Verification words: a short string of wordlist entries derived from the session key, shown on both screens. */
object Words {
    val list: List<String> by lazy {
        (Words::class.java.getResourceAsStream("/dev/androkern/installer/migrate/words.txt") ?: error("wordlist missing"))
            .bufferedReader().readLines().map { it.trim() }.filter { it.isNotEmpty() }.also { check(it.size == 256 && it.toSet().size == 256) { "wordlist must be 256 distinct words" } }
    }

    /** [count] words from HMAC(sessionKey, "words"): each word is 8 bits of the key material, so 3 words are 24 bits and 4 words 32 bits. */
    fun derive(sessionKey: ByteArray, count: Int): List<String> {
        val h = Crypto.hmac(sessionKey, "AK-verification-words".toByteArray())
        return (0 until count).map { list[h[it].toInt() and 0xff] }
    }
}
