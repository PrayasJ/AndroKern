package dev.androkern.installer.migrate

import java.io.ByteArrayOutputStream
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec

/**
 * A per-session self-signed certificate, built with a small DER writer and the platform's EC key generation and ECDSA
 * signing (no extra dependency). Valid for one day around creation; nobody checks the dates because the client pins the
 * fingerprint. The key lives only in memory and is never reused for another session.
 */
class SessionCert private constructor(val privateKey: PrivateKey, val certificate: X509Certificate) {
    val fingerprint: String = fingerprintOf(certificate)

    companion object {
        fun generate(commonName: String = "AndroKern transfer", now: Long = System.currentTimeMillis()): SessionCert {
            val kpg = KeyPairGenerator.getInstance("EC"); kpg.initialize(ECGenParameterSpec("secp256r1"))
            val kp: KeyPair = kpg.generateKeyPair()
            val sigAlg = seq(oid(byteArrayOf(0x2a, 0x86.toByte(), 0x48, 0xce.toByte(), 0x3d, 0x04, 0x03, 0x02))) // ecdsa-with-SHA256
            val name = seq(tlv(0x31, seq(oid(byteArrayOf(0x55, 0x04, 0x03)), tlv(0x0c, commonName.toByteArray()))))
            val serial = Crypto.random(8).also { it[0] = (it[0].toInt() and 0x7f).toByte(); if (it[0].toInt() == 0) it[0] = 1 }
            val tbs = seq(
                tlv(0xa0, tlv(0x02, byteArrayOf(2))), // version v3
                tlv(0x02, serial), sigAlg, name,
                seq(utc(now - 86_400_000L), utc(now + 86_400_000L)),
                name, kp.public.encoded,
            )
            val sig = Signature.getInstance("SHA256withECDSA").run { initSign(kp.private); update(tbs); sign() }
            val der = seq(tbs, sigAlg, tlv(0x03, byteArrayOf(0) + sig))
            val cert = CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate
            return SessionCert(kp.private, cert)
        }

        fun fingerprintOf(c: X509Certificate): String = Crypto.hex(Crypto.sha256(c.encoded))

        private fun len(n: Int): ByteArray = when { n < 128 -> byteArrayOf(n.toByte()); n < 256 -> byteArrayOf(0x81.toByte(), n.toByte()); else -> byteArrayOf(0x82.toByte(), (n shr 8).toByte(), n.toByte()) }
        private fun tlv(tag: Int, v: ByteArray): ByteArray = byteArrayOf(tag.toByte()) + len(v.size) + v
        private fun seq(vararg parts: ByteArray): ByteArray { val o = ByteArrayOutputStream(); parts.forEach { o.write(it) }; return tlv(0x30, o.toByteArray()) }
        private fun oid(b: ByteArray) = tlv(0x06, b)
        private fun utc(ms: Long): ByteArray {
            val f = java.text.SimpleDateFormat("yyMMddHHmmss'Z'", java.util.Locale.US); f.timeZone = java.util.TimeZone.getTimeZone("UTC")
            return tlv(0x17, f.format(java.util.Date(ms)).toByteArray())
        }
    }
}

/** What the QR code carries: where to connect, which certificate to expect, and the one-time secret. */
data class PairingPayload(val deviceName: String, val host: String, val port: Int, val fingerprint: String, val nonce: ByteArray) {
    fun encode(): String = "androkern://pair?v=1&n=${enc(deviceName)}&h=${enc(host)}&p=$port&f=$fingerprint&t=${Crypto.hex(nonce)}"

    companion object {
        fun parse(s: String): PairingPayload? {
            if (!s.startsWith("androkern://pair?")) return null
            val q = s.substringAfter('?').split('&').mapNotNull { val i = it.indexOf('='); if (i < 0) null else it.substring(0, i) to dec(it.substring(i + 1)) }.toMap()
            if (q["v"] != "1") return null
            val port = q["p"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val fp = q["f"]?.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } } ?: return null
            val nonce = q["t"]?.takeIf { it.length == 32 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }?.let { Crypto.unhex(it) } ?: return null
            val host = q["h"]?.takeIf { it.isNotEmpty() && it.length < 256 } ?: return null
            return PairingPayload(q["n"].orEmpty().take(64), host, port, fp, nonce)
        }
        private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
        private fun dec(s: String) = java.net.URLDecoder.decode(s, "UTF-8")
    }
    override fun equals(other: Any?) = other is PairingPayload && other.deviceName == deviceName && other.host == host && other.port == port && other.fingerprint == fingerprint && other.nonce.contentEquals(nonce)
    override fun hashCode() = fingerprint.hashCode()
}

enum class PairResult { OK, WRONG, EXPIRED, LOCKED, USED }

/**
 * The sender's pairing state: a 6-digit code, a QR nonce, a deadline, a wrong-attempt counter. Thread safe. After
 * [maxAttempts] wrong tries the session is locked for good (start a new one for a new code); a code works once.
 */
class PairingSession(
    val code: String = "%06d".format(Crypto.randomInt(1_000_000)),
    val nonce: ByteArray = Crypto.random(16),
    private val ttlMs: Long = Protocol.CODE_TTL_MS,
    private val maxAttempts: Int = Protocol.MAX_WRONG_ATTEMPTS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val created = clock()
    private var wrong = 0
    private var used = false

    @get:Synchronized val locked: Boolean get() = wrong >= maxAttempts
    @get:Synchronized val remainingAttempts: Int get() = maxAttempts - wrong
    fun secondsLeft(): Long = maxOf(0, (created + ttlMs - clock()) / 1000)
    fun expired(): Boolean = clock() - created >= ttlMs

    /** The secret the proof must be keyed with, for the mode the receiver says it used. */
    fun secret(mode: AuthMode): ByteArray = if (mode == AuthMode.QR) nonce else code.toByteArray()

    /** Checks one attempt: [proofOk] is evaluated only when the session is still open, and counts a failure. */
    @Synchronized fun attempt(proofOk: () -> Boolean): PairResult {
        if (locked) return PairResult.LOCKED
        if (used) return PairResult.USED
        if (expired()) return PairResult.EXPIRED
        if (!proofOk()) { wrong++; return if (locked) PairResult.LOCKED else PairResult.WRONG }
        used = true
        return PairResult.OK
    }
}

/** The pairing and session key derivation shared by both sides. */
object PairCrypto {
    fun proofReceiver(secret: ByteArray, serverNonce: ByteArray, clientNonce: ByteArray, fp: String): ByteArray =
        Crypto.hmac(secret, "AK-pair-R".toByteArray(), serverNonce, clientNonce, fp.toByteArray())
    fun proofSender(secret: ByteArray, serverNonce: ByteArray, clientNonce: ByteArray, fp: String): ByteArray =
        Crypto.hmac(secret, "AK-pair-S".toByteArray(), serverNonce, clientNonce, fp.toByteArray())
    fun sessionKey(secret: ByteArray, serverNonce: ByteArray, clientNonce: ByteArray, fp: String): ByteArray =
        Crypto.hkdf(secret, serverNonce + clientNonce, "AK-session-key|$fp")
    fun sessionId(sessionKey: ByteArray): ByteArray = Crypto.hmac(sessionKey, "AK-session-id".toByteArray()).copyOf(16)
    fun resumeProof(sessionKey: ByteArray, who: String, serverNonce: ByteArray, clientNonce: ByteArray, fp: String): ByteArray =
        Crypto.hmac(sessionKey, "AK-resume-$who".toByteArray(), serverNonce, clientNonce, fp.toByteArray())
    fun chunkTag(sessionKey: ByteArray, offset: Long, data: ByteArray): ByteArray = Crypto.hmac(sessionKey, "AK-chunk".toByteArray(), Crypto.longBytes(offset), data)
    fun endTag(sessionKey: ByteArray, total: Long, sha: ByteArray): ByteArray = Crypto.hmac(sessionKey, "AK-end".toByteArray(), Crypto.longBytes(total), sha)
    /** Words for the screens: 3 when the certificate was pinned through the QR code, 4 for typed codes, where the words carry more of the authentication. */
    fun wordCount(mode: AuthMode) = if (mode == AuthMode.QR) 3 else 4
}
