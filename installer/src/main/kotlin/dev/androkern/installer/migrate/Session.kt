package dev.androkern.installer.migrate

enum class FailCode { TAMPERED, CHECKSUM, SWAP, EXTRACT, PROTOCOL, IO, INCOMPATIBLE, PEER }

/** How one connection ended. [Dropped] is resumable; everything else is final for this attempt. */
sealed interface Outcome {
    data object Done : Outcome
    class Dropped(val detail: String) : Outcome
    class Cancelled(val byPeer: Boolean) : Outcome
    class Rejected(val code: RejectCode, val detail: String, val remaining: Int = 0) : Outcome
    class Refused(val code: RefuseCode, val needed: Long, val free: Long, val detail: String) : Outcome
    class Failed(val code: FailCode, val detail: String) : Outcome
}

enum class Phase { Connecting, Pairing, Confirm, Choosing, Planning, Transferring, Verifying, Finalizing, Done }

/** Callbacks for the UI. Called on the protocol thread; they must not block. */
interface Events {
    fun phase(p: Phase) {}
    /** The verification words both users compare, and the other device. */
    fun words(words: List<String>, peer: DeviceInfo, notes: List<String>) {}
    fun progress(done: Long, total: Long, bytesPerSecond: Long) {}
    fun paused(local: Boolean, peer: Boolean) {}
    /** Receiver only: what is about to arrive and whether it fits. The user decides next (accept or not). */
    fun plan(summary: PlanSummary, space: Estimate.Space) {}
    companion object { val None = object : Events {} }
}

/** A value the user supplies later (a tap); read by the protocol thread. */
class Gate<T : Any> {
    @Volatile private var v: T? = null
    fun set(x: T) { v = x }
    fun get(): T? = v
    fun reset() { v = null }
}

/** Speed over a sliding window, for "x MB/s, y min left". */
class SpeedMeter(private val clock: () -> Long = System::currentTimeMillis, private val windowMs: Long = 4000) {
    private val samples = ArrayDeque<Pair<Long, Long>>()
    @Synchronized fun add(totalBytes: Long) {
        val t = clock(); samples.addLast(t to totalBytes)
        while (samples.size > 2 && t - samples.first().first > windowMs) samples.removeFirst()
    }
    @get:Synchronized val bytesPerSecond: Long get() {
        if (samples.size < 2) return 0
        val dt = samples.last().first - samples.first().first
        return if (dt <= 0) 0 else (samples.last().second - samples.first().second) * 1000 / dt
    }
    fun etaSeconds(remaining: Long): Long = bytesPerSecond.let { if (it <= 0) -1 else (remaining + it - 1) / it }
}

/** Internal control flow of a run: unwinds to [run] with the final outcome. */
internal class Stop(val outcome: Outcome) : Exception(null, null, false, false)

/** The shared receive/poll helpers of both sides. */
abstract class Peer(
    protected val pollMs: Long, protected val idleTimeoutMs: Long, protected val userTimeoutMs: Long,
) {
    @Volatile var cancelled = false
    @Volatile var localPaused = false
    @Volatile protected var peerPaused = false
    protected val localConfirm = Gate<Boolean>()
    @Volatile protected var peerConfirmed = false

    fun cancel() { cancelled = true }
    fun confirmWords() = localConfirm.set(true)
    fun denyWords() = localConfirm.set(false)
    fun pause(p: Boolean) { localPaused = p }

    protected fun send(ch: Channel, m: Msg) = ch.send(Wire.encode(m))

    /** Next message that is not a pause or an abort (those are handled here). [timeoutMs] bounds the wait; the user's cancel interrupts it. */
    protected fun next(ch: Channel, timeoutMs: Long = idleTimeoutMs): Msg {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            checkCancel(ch); tick(ch)
            val f = ch.receive(pollMs)
            if (f != null) {
                val m = try { Wire.decode(f) } catch (e: WireException) { throw Stop(Outcome.Failed(FailCode.PROTOCOL, e.message ?: "bad message")) }
                when (m) {
                    is Msg.Abort -> throw Stop(Outcome.Cancelled(true))
                    is Msg.Pause -> { peerPaused = m.paused; onPauseChanged() }
                    is Msg.Failed -> throw Stop(Outcome.Failed(FailCode.PEER, m.detail))
                    else -> return m
                }
            } else if (System.currentTimeMillis() > deadline) throw Stop(Outcome.Dropped("the other device stopped answering"))
        }
    }

    /** Like [next] but returns null instead of waiting when nothing is queued. */
    protected fun poll(ch: Channel): Msg? {
        checkCancel(ch); tick(ch)
        val f = ch.receive(1) ?: return null
        val m = try { Wire.decode(f) } catch (e: WireException) { throw Stop(Outcome.Failed(FailCode.PROTOCOL, e.message ?: "bad message")) }
        return when (m) {
            is Msg.Abort -> throw Stop(Outcome.Cancelled(true))
            is Msg.Pause -> { peerPaused = m.paused; onPauseChanged(); null }
            is Msg.Failed -> throw Stop(Outcome.Failed(FailCode.PEER, m.detail))
            else -> m
        }
    }

    protected open fun onPauseChanged() {}
    /** Called on every poll tick while waiting, so local state changes (pause) reach the peer even when nothing arrives. */
    protected open fun tick(ch: Channel) {}

    /**
     * The channel closed under us. The peer may have said why just before closing (an Abort or a Failed): read what is
     * still queued so an explicit cancel is reported as a cancel, not as a dropped connection.
     */
    protected fun closedOutcome(ch: Channel, fallback: Outcome): Outcome {
        repeat(64) {
            val f = try { ch.receive(0) } catch (_: Exception) { return fallback } ?: return fallback
            val m = try { Wire.decode(f) } catch (_: WireException) { return fallback }
            when (m) {
                is Msg.Abort -> return Outcome.Cancelled(true)
                is Msg.Failed -> return Outcome.Failed(FailCode.PEER, m.detail)
                else -> {}
            }
        }
        return fallback
    }

    protected fun checkCancel(ch: Channel) {
        if (cancelled) { runCatching { send(ch, Msg.Abort("cancelled by the user")) }; throw Stop(Outcome.Cancelled(false)) }
    }

    /** Both users confirm the verification words; nothing proceeds before both did. */
    protected fun confirmPhase(ch: Channel) {
        var sent = false
        val deadline = System.currentTimeMillis() + userTimeoutMs
        while (!(localConfirm.get() == true && peerConfirmed)) {
            if (localConfirm.get() == false) { runCatching { send(ch, Msg.Abort("the words did not match")) }; throw Stop(Outcome.Cancelled(false)) }
            if (localConfirm.get() == true && !sent) { send(ch, Msg.Confirmed); sent = true }
            val m = poll(ch)
            if (m == null) Thread.sleep(pollMs)
            else if (m == Msg.Confirmed) peerConfirmed = true
            else throw Stop(Outcome.Failed(FailCode.PROTOCOL, "unexpected message before both confirmed"))
            if (System.currentTimeMillis() > deadline) throw Stop(Outcome.Dropped("confirmation timed out"))
        }
        if (!sent) send(ch, Msg.Confirmed)
    }

    /** Waits for a user action while watching the connection and the peer. */
    protected fun <T : Any> awaitGate(ch: Channel, gate: Gate<T>, onMessage: (Msg) -> Unit = { throw Stop(Outcome.Failed(FailCode.PROTOCOL, "unexpected message")) }): T {
        val deadline = System.currentTimeMillis() + userTimeoutMs
        while (true) {
            gate.get()?.let { return it }
            val m = poll(ch)
            if (m != null) onMessage(m) else Thread.sleep(pollMs)
            if (System.currentTimeMillis() > deadline) throw Stop(Outcome.Dropped("timed out waiting for the user"))
        }
    }

    protected fun ioFail(e: Throwable): Nothing = throw Stop(Outcome.Failed(FailCode.IO, e.message ?: e.javaClass.simpleName))
}
