package dev.androkern.installer.migrate

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

private val POISON = ByteArray(0)

class ChannelClosedException(message: String = "connection closed") : IOException(message)

/**
 * A message pipe between the two devices. The protocol never touches sockets: it only sees frames, so it runs unchanged over
 * the in-memory [Loopback] (tests) and over TLS ([TlsTransport]).
 * [serverFingerprint] is the SHA-256 (hex) of the sender's TLS certificate as this side sees it; the pairing proof is bound to it.
 */
interface Channel {
    val serverFingerprint: String
    fun send(frame: ByteArray)
    /** The next frame, null on timeout; throws [ChannelClosedException] when the connection is gone. */
    fun receive(timeoutMs: Long): ByteArray?
    fun close()
}

/** In-memory pair of channels with fault injection hooks, for the integration tests. */
class Loopback private constructor(val a: Channel, val b: Channel, private val ends: List<End>) {
    /** Simulates a dropped Wi-Fi connection: both ends fail from now on. */
    fun drop() { ends.forEach { it.close() } }
    /** Transforms every frame sent from [side] (0 = a, 1 = b); return null to swallow it. Used to tamper. */
    fun intercept(side: Int, f: ((ByteArray) -> ByteArray?)?) { ends[side].filter = f }
    /** Drops the connection after [n] more frames sent from [side]. */
    fun dropAfter(side: Int, n: Int) { ends[side].dropAfter = n }

    class End(override val serverFingerprint: String) : Channel {
        val inbox = LinkedBlockingQueue<ByteArray>()
        lateinit var peer: End
        lateinit var owner: Loopback
        @Volatile var closed = false
        @Volatile var filter: ((ByteArray) -> ByteArray?)? = null
        @Volatile var dropAfter = -1

        override fun send(frame: ByteArray) {
            if (closed || peer.closed) throw ChannelClosedException()
            if (dropAfter == 0) { owner.drop(); throw ChannelClosedException() }
            if (dropAfter > 0) dropAfter--
            val f = filter?.invoke(frame) ?: if (filter != null) return else frame
            peer.inbox.put(f.copyOf())
        }
        override fun receive(timeoutMs: Long): ByteArray? {
            val f = inbox.poll(timeoutMs, TimeUnit.MILLISECONDS)
            if (f === POISON || (f == null && closed)) throw ChannelClosedException()
            if (f == null && peer.closed && inbox.isEmpty()) throw ChannelClosedException()
            return f
        }
        override fun close() { closed = true; peer.closed = true; inbox.offer(POISON); peer.inbox.offer(POISON) }
    }

    companion object {
        /** [fpSender] is what the sending side's channel reports; [fpReceiverView] is what the receiving side sees (differs in a man-in-the-middle test). */
        fun pair(fpSender: String = "fp-sender", fpReceiverView: String = fpSender): Loopback {
            val s = End(fpSender); val r = End(fpReceiverView)
            s.peer = r; r.peer = s
            return Loopback(s, r, listOf(s, r)).also { s.owner = it; r.owner = it }
        }
    }
}

/**
 * TLS over TCP with the per-session self-signed certificate. UNVERIFIED ON DEVICE: written against the platform APIs and
 * exercised on the host JVM in tests, but not run on Android or between two real devices yet.
 */
object TlsTransport {
    private const val FRAME_BODY_TIMEOUT_MS = 30_000

    class Listener(private val server: SSLServerSocket, private val fingerprint: String) {
        val port: Int get() = server.localPort
        fun accept(timeoutMs: Int = 0): Channel? = try { server.soTimeout = timeoutMs; SocketChannel(server.accept() as SSLSocket, fingerprint) } catch (_: SocketTimeoutException) { null }
        fun close() { runCatching { server.close() } }
    }

    fun listen(cert: SessionCert, port: Int = 0, bindAddress: java.net.InetAddress? = null): Listener {
        val ks = KeyStore.getInstance("PKCS12"); ks.load(null, null)
        val pw = CharArray(0)
        ks.setKeyEntry("session", cert.privateKey, pw, arrayOf(cert.certificate))
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()); kmf.init(ks, pw)
        val ctx = SSLContext.getInstance("TLS"); ctx.init(kmf.keyManagers, null, null)
        val server = ctx.serverSocketFactory.createServerSocket(port, 4, bindAddress) as SSLServerSocket
        server.enabledProtocols = server.supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }.toTypedArray()
        return Listener(server, cert.fingerprint)
    }

    /**
     * Connects and returns the channel. With [pinnedFingerprint] (from the QR code) the handshake fails unless the server's
     * certificate matches it. Without it (manual code entry) any certificate is accepted at the TLS level and the pairing
     * proof plus the verification words are what authenticate the peer: see docs/PHASE7C-MIGRATE.md.
     */
    fun connect(host: String, port: Int, pinnedFingerprint: String?, timeoutMs: Int = 10_000): Channel {
        var seen: String? = null
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw java.security.cert.CertificateException("no client auth")
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                val fp = SessionCert.fingerprintOf(chain[0])
                if (pinnedFingerprint != null && !fp.equals(pinnedFingerprint, ignoreCase = true)) throw java.security.cert.CertificateException("certificate does not match the QR code")
                seen = fp
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val ctx = SSLContext.getInstance("TLS"); ctx.init(null, arrayOf<TrustManager>(tm), null)
        val raw = Socket(); raw.connect(InetSocketAddress(host, port), timeoutMs)
        val s = ctx.socketFactory.createSocket(raw, host, port, true) as SSLSocket
        s.enabledProtocols = s.supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }.toTypedArray()
        s.soTimeout = timeoutMs
        s.startHandshake()
        return SocketChannel(s, seen ?: throw IOException("no server certificate"))
    }

    class SocketChannel(private val s: SSLSocket, override val serverFingerprint: String) : Channel {
        private val inp = DataInputStream(s.getInputStream().buffered(64 * 1024))
        private val out = DataOutputStream(s.getOutputStream().buffered(64 * 1024))
        private val sendLock = Any()
        override fun send(frame: ByteArray) {
            try { synchronized(sendLock) { out.writeInt(frame.size); out.write(frame); out.flush() } } catch (e: IOException) { throw ChannelClosedException(e.message ?: "closed") }
        }
        override fun receive(timeoutMs: Long): ByteArray? {
            try {
                s.soTimeout = maxOf(1, timeoutMs.toInt())
                val first = try { inp.read() } catch (_: SocketTimeoutException) { return null }
                if (first < 0) throw ChannelClosedException()
                s.soTimeout = FRAME_BODY_TIMEOUT_MS
                val n = (first shl 24) or (inp.readUnsignedByte() shl 16) or (inp.readUnsignedByte() shl 8) or inp.readUnsignedByte()
                if (n <= 0 || n > Wire.MAX_FRAME + 64) throw ChannelClosedException("bad frame length")
                return ByteArray(n).also { inp.readFully(it) }
            } catch (e: ChannelClosedException) { throw e } catch (e: IOException) { throw ChannelClosedException(e.message ?: "closed") }
        }
        override fun close() { runCatching { s.close() } }
    }
}
