package dev.androkern.installer.migrate

/**
 * The old device. Strictly read-only: it reads [sources] and talks to the channel, nothing else (it has no write path to the
 * data at all). One instance handles a whole transfer across reconnects: call [run] with each accepted channel.
 *
 * Flow: challenge, receiver proves it knows the code (or QR secret) bound to the certificate, sender proves it back, both
 * show the verification words and both users confirm, the sender's user chooses what to bring ([select]), the receiver
 * checks space and its user accepts, then chunks stream with a per-chunk MAC and an overall SHA-256.
 */
class SenderSession(
    val info: DeviceInfo,
    private val sources: Sources,
    val pairing: PairingSession,
    private val events: Events = Events.None,
    private val chunkSize: Int = 256 * 1024,
    private val window: Int = 8,
    pollMs: Long = 20, idleTimeoutMs: Long = 30_000, userTimeoutMs: Long = 15 * 60_000,
    private val speed: SpeedMeter = SpeedMeter(),
) : Peer(pollMs, idleTimeoutMs, userTimeoutMs) {
    private class Est(val key: ByteArray, val id: ByteArray, val peer: DeviceInfo, val compat: Compat.Ok, val mode: AuthMode)
    @Volatile private var est: Est? = null
    @Volatile private var plan: Plan? = null
    private val selection = Gate<Selection>()
    @Volatile private var started = false
    @Volatile private var lastSentPause = false

    val words: List<String>? get() = est?.let { Words.derive(it.key, PairCrypto.wordCount(it.mode)) }
    /** True once the receiver accepted: from then on a dropped connection can be resumed instead of paired again. */
    val resumable: Boolean get() = started
    val peerInfo: DeviceInfo? get() = est?.peer
    val compat: Compat.Ok? get() = est?.compat

    /** What the sender can offer, for the choose screen. Valid after the pairing succeeded. */
    fun inventory(): Inventory? = est?.let { Inventory.scan(sources, it.compat) }

    /** The user's choice; validated against the compatibility result. Returns an error text, or null when accepted. */
    fun select(sel: Selection): String? { val e = est ?: return "not paired yet"; val err = sel.validate(e.compat); if (err == null) selection.set(sel); return err }

    override fun onPauseChanged() = events.paused(localPaused, peerPaused)

    fun run(ch: Channel): Outcome = try {
        events.phase(Phase.Pairing)
        val serverNonce = Crypto.random(16)
        send(ch, Msg.Challenge(Protocol.VERSION, serverNonce))
        when (val first = next(ch)) {
            is Msg.Auth -> { authenticate(ch, serverNonce, first); afterPairing(ch) }
            is Msg.Resume -> { resume(ch, serverNonce, first) }
            else -> Outcome.Failed(FailCode.PROTOCOL, "expected a pairing message")
        }
    } catch (s: Stop) { s.outcome } catch (_: ChannelClosedException) { closedOutcome(ch, Outcome.Dropped("connection lost")) }
    catch (e: java.io.IOException) { Outcome.Failed(FailCode.IO, e.message ?: "I/O error") }
    finally { runCatching { ch.close() } }

    private fun reject(ch: Channel, code: RejectCode, detail: String, remaining: Int = 0): Nothing {
        runCatching { send(ch, Msg.Reject(code, detail, remaining)) }
        throw Stop(Outcome.Rejected(code, detail, remaining))
    }

    private fun authenticate(ch: Channel, serverNonce: ByteArray, a: Msg.Auth) {
        if (est != null) reject(ch, RejectCode.USED, "This code was already used.")
        if (a.proto != Protocol.VERSION) reject(ch, RejectCode.INCOMPATIBLE, "Different transfer protocol versions. Update AndroKern on both devices.")
        val secret = pairing.secret(a.mode)
        val expected = PairCrypto.proofReceiver(secret, serverNonce, a.nonce, ch.serverFingerprint)
        when (pairing.attempt { Crypto.constantTimeEquals(expected, a.proof) }) {
            PairResult.OK -> {}
            PairResult.WRONG -> reject(ch, RejectCode.WRONG_CODE, "Wrong code.", pairing.remainingAttempts)
            PairResult.EXPIRED -> reject(ch, RejectCode.EXPIRED, "The code expired. Start again for a new one.")
            PairResult.LOCKED -> reject(ch, RejectCode.LOCKED, "Too many wrong tries. Start again for a new code.")
            PairResult.USED -> reject(ch, RejectCode.USED, "This code was already used.")
        }
        val compat = when (val c = Compat.decide(Protocol.VERSION, a.proto, info, a.info)) {
            is Compat.Blocked -> reject(ch, RejectCode.INCOMPATIBLE, c.message)
            is Compat.Ok -> c
        }
        val key = PairCrypto.sessionKey(secret, serverNonce, a.nonce, ch.serverFingerprint)
        est = Est(key, PairCrypto.sessionId(key), a.info, compat, a.mode)
        send(ch, Msg.AuthOk(PairCrypto.proofSender(secret, serverNonce, a.nonce, ch.serverFingerprint), info, 0))
        events.words(words!!, a.info, compat.notes)
    }

    private fun afterPairing(ch: Channel): Outcome {
        val e = est!!
        events.phase(Phase.Confirm)
        confirmPhase(ch)
        events.phase(Phase.Choosing)
        val sel = awaitGate(ch, selection)
        events.phase(Phase.Planning)
        val p = Planner.plan(sources, sel); plan = p
        send(ch, Msg.PlanMsg(p.summary(), chunkSize))
        var from = -1L
        while (from < 0) when (val m = next(ch, userTimeoutMs)) {
            is Msg.Accept -> from = m.resumeFrom
            is Msg.Refuse -> throw Stop(Outcome.Refused(m.code, m.needed, m.free, m.detail))
            else -> throw Stop(Outcome.Failed(FailCode.PROTOCOL, "unexpected message while waiting for the receiver"))
        }
        if (from % chunkSize != 0L || from > p.totalBytes) throw Stop(Outcome.Failed(FailCode.PROTOCOL, "bad resume offset"))
        started = true
        return stream(ch, p, from, e.key)
    }

    private fun resume(ch: Channel, serverNonce: ByteArray, r: Msg.Resume): Outcome {
        val e = est; val p = plan
        if (e == null || !started || p == null || !e.id.contentEquals(r.sessionId)) reject(ch, RejectCode.UNKNOWN_SESSION, "No such transfer to resume.")
        val expected = PairCrypto.resumeProof(e.key, "R", serverNonce, r.nonce, ch.serverFingerprint)
        if (!Crypto.constantTimeEquals(expected, r.proof)) reject(ch, RejectCode.BAD_PROOF, "Could not verify the resume request.")
        if (r.planDigest != p.digest) reject(ch, RejectCode.PLAN_CHANGED, "The files changed; start the transfer again.")
        if (r.haveOffset < 0 || r.haveOffset > p.totalBytes || r.haveOffset % chunkSize != 0L) reject(ch, RejectCode.BAD_PROOF, "Bad resume offset.")
        send(ch, Msg.AuthOk(PairCrypto.resumeProof(e.key, "S", serverNonce, r.nonce, ch.serverFingerprint), info, r.haveOffset))
        return stream(ch, p, r.haveOffset, e.key)
    }

    private fun stream(ch: Channel, p: Plan, from: Long, key: ByteArray): Outcome {
        events.phase(Phase.Transferring)
        val total = p.totalBytes
        val digest = Crypto.newSha256()
        var inFlight = 0
        var acked = from
        speed.add(from)
        ArchiveInputStream(p.entries).use { src ->
            val buf = ByteArray(chunkSize)
            var pos = 0L
            fun handle(m: Msg) {
                if (m is Msg.Ack) { inFlight--; acked = maxOf(acked, m.offset); speed.add(acked); events.progress(acked, total, speed.bytesPerSecond) }
                else throw Stop(Outcome.Failed(FailCode.PROTOCOL, "unexpected message during transfer"))
            }
            while (pos < total) {
                val n = minOf(chunkSize.toLong(), total - pos).toInt()
                var got = 0
                while (got < n) { val r = src.read(buf, got, n - got); if (r < 0) throw Stop(Outcome.Failed(FailCode.IO, "the files changed while reading")); got += r }
                digest.update(buf, 0, n)
                if (pos >= from) {
                    while (localPaused || peerPaused) {
                        syncPause(ch)
                        poll(ch)?.let { handle(it) } ?: Thread.sleep(pollMs)
                    }
                    syncPause(ch)
                    val data = buf.copyOf(n)
                    send(ch, Msg.Chunk(pos, data, PairCrypto.chunkTag(key, pos, data))); inFlight++
                    while (true) { val m = poll(ch) ?: break; handle(m) }
                    while (inFlight >= window) handle(next(ch))
                }
                pos += n
            }
        }
        while (inFlight > 0) { val m = next(ch); if (m is Msg.Ack) inFlight-- else throw Stop(Outcome.Failed(FailCode.PROTOCOL, "unexpected message at the end")) }
        val sha = digest.digest()
        events.phase(Phase.Verifying)
        send(ch, Msg.End(total, sha, PairCrypto.endTag(key, total, sha)))
        while (true) when (val m = next(ch, 60 * 60_000L)) {
            Msg.Done -> { events.phase(Phase.Done); events.progress(total, total, speed.bytesPerSecond); return Outcome.Done }
            is Msg.Ack -> {}
            else -> throw Stop(Outcome.Failed(FailCode.PROTOCOL, "unexpected message while the receiver finishes"))
        }
    }

    override fun tick(ch: Channel) { if (started) syncPause(ch) }

    private fun syncPause(ch: Channel) {
        if (localPaused != lastSentPause) { send(ch, Msg.Pause(localPaused)); lastSentPause = localPaused; events.paused(localPaused, peerPaused) }
    }
}
