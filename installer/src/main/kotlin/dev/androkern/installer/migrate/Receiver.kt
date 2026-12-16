package dev.androkern.installer.migrate

import dev.androkern.installer.Journal
import dev.androkern.installer.Layout
import dev.androkern.installer.StagedSwap
import dev.androkern.installer.SwapException
import dev.androkern.installer.SwapStep
import java.io.File
import java.io.RandomAccessFile
import java.util.Properties

/** How the receiver reached the sender: scanned the QR code (pinned certificate) or typed the 6-digit code. */
sealed interface PairTarget {
    val mode: AuthMode
    val secret: ByteArray
    class Qr(val payload: PairingPayload) : PairTarget { override val mode = AuthMode.QR; override val secret get() = payload.nonce }
    class Code(val code: String) : PairTarget { override val mode = AuthMode.CODE; override val secret get() = code.toByteArray() }
}

/**
 * The new device. Everything is written to a staging area first and verified (per-chunk MAC, overall SHA-256, a checked
 * extraction); the existing data is swapped out only at the very end, kept as `*.before-restore`. A failed or cancelled
 * transfer removes its staging and leaves the device as it was. After a dropped connection the partial stream is kept so
 * the transfer resumes by offset (also after the app was killed, with a fresh pairing, when the plan is unchanged).
 */
class ReceiverSession(
    val info: DeviceInfo,
    private val layout: Layout,
    private val journal: Journal,
    private val target: PairTarget,
    private val events: Events = Events.None,
    private val swap: StagedSwap = StagedSwap(),
    private val freeSpace: () -> Long = { layout.root.usableSpace },
    pollMs: Long = 20, idleTimeoutMs: Long = 30_000, userTimeoutMs: Long = 15 * 60_000,
    private val speed: SpeedMeter = SpeedMeter(),
) : Peer(pollMs, idleTimeoutMs, userTimeoutMs) {
    private class Est(val key: ByteArray, val id: ByteArray, val peer: DeviceInfo, val compat: Compat.Ok, val fp: String)
    @Volatile private var est: Est? = null
    private var summary: PlanSummary? = null
    private var chunkSize = 0
    @Volatile private var accepted = false
    @Volatile private var finished = false
    private val acceptGate = Gate<Boolean>()
    private var received = 0L
    private var lastSentPause = false
    private val loadedFromDisk: Boolean

    private val dir = File(layout.root, "migrate-incoming")
    private val part get() = File(dir, "stream.part")
    private val meta get() = File(dir, "meta.properties")
    private val tree get() = File(dir, "tree")

    init { loadedFromDisk = meta.isFile }

    val words: List<String>? get() = est?.let { Words.derive(it.key, PairCrypto.wordCount(target.mode)) }
    val resumable: Boolean get() = accepted
    val peerInfo: DeviceInfo? get() = est?.peer

    /** The user accepts or declines what the sender announced. */
    fun acceptPlan(accept: Boolean) = acceptGate.set(accept)
    /** Drops the partial data of an interrupted transfer (the user gave up). */
    fun discardPartial() { TreeOps.deleteTree(dir) }
    fun hasPartial(): Boolean = part.isFile && meta.isFile

    override fun tick(ch: Channel) { if (accepted && localPaused != lastSentPause) { send(ch, Msg.Pause(localPaused)); lastSentPause = localPaused; events.paused(localPaused, peerPaused) } }

    override fun onPauseChanged() = events.paused(localPaused, peerPaused)

    fun run(ch: Channel): Outcome = try {
        events.phase(Phase.Connecting)
        val c = next(ch) as? Msg.Challenge ?: throw Stop(Outcome.Failed(FailCode.PROTOCOL, "expected a challenge"))
        if (c.proto != Protocol.VERSION) throw Stop(Outcome.Failed(FailCode.INCOMPATIBLE, "Different transfer protocol versions. Update AndroKern on both devices."))
        if (accepted && est != null) resume(ch, c) else { authenticate(ch, c); afterPairing(ch) }
    } catch (s: Stop) { finish(s.outcome) } catch (_: ChannelClosedException) { if (finished) Outcome.Done else finish(closedOutcome(ch, Outcome.Dropped("connection lost"))) }
    catch (e: java.io.IOException) { finish(Outcome.Failed(FailCode.IO, e.message ?: "I/O error")) }
    finally { runCatching { ch.close() } }

    /** Anything final removes the staging, so the device is exactly as before. A drop keeps it for resuming. */
    private fun finish(o: Outcome): Outcome {
        if (o !is Outcome.Dropped && o !is Outcome.Done) { TreeOps.deleteTree(dir); accepted = false }
        return o
    }

    private fun authenticate(ch: Channel, c: Msg.Challenge) {
        events.phase(Phase.Pairing)
        val nonce = Crypto.random(16)
        val fp = ch.serverFingerprint
        (target as? PairTarget.Qr)?.let { if (!it.payload.fingerprint.equals(fp, ignoreCase = true)) throw Stop(Outcome.Failed(FailCode.PROTOCOL, "The other device's certificate does not match the QR code.")) }
        send(ch, Msg.Auth(Protocol.VERSION, target.mode, nonce, PairCrypto.proofReceiver(target.secret, c.nonce, nonce, fp), info))
        when (val m = next(ch)) {
            is Msg.Reject -> throw Stop(Outcome.Rejected(m.code, m.detail, m.remaining))
            is Msg.AuthOk -> {
                val expected = PairCrypto.proofSender(target.secret, c.nonce, nonce, fp)
                if (!Crypto.constantTimeEquals(expected, m.proof)) throw Stop(Outcome.Failed(FailCode.PROTOCOL, "The other device could not prove it knows the code."))
                val compat = when (val d = Compat.decide(Protocol.VERSION, Protocol.VERSION, m.info, info)) {
                    is Compat.Blocked -> { runCatching { send(ch, Msg.Abort(d.message)) }; throw Stop(Outcome.Failed(FailCode.INCOMPATIBLE, d.message)) }
                    is Compat.Ok -> d
                }
                val key = PairCrypto.sessionKey(target.secret, c.nonce, nonce, fp)
                est = Est(key, PairCrypto.sessionId(key), m.info, compat, fp)
                events.words(words!!, m.info, compat.notes)
            }
            else -> throw Stop(Outcome.Failed(FailCode.PROTOCOL, "unexpected answer to the pairing request"))
        }
    }

    private fun afterPairing(ch: Channel) : Outcome {
        val e = est!!
        events.phase(Phase.Confirm)
        confirmPhase(ch)
        events.phase(Phase.Planning)
        val pm = awaitPlan(ch)
        val s = pm.summary
        if (pm.chunkSize !in 1024..Wire.MAX_FRAME / 2) throw Stop(Outcome.Failed(FailCode.PROTOCOL, "bad chunk size"))
        val roots = s.roots.split(',').filter { it.isNotEmpty() }
        if (roots.any { it !in setOf("home", "rootfs", "settings", "meta") }) throw Stop(Outcome.Failed(FailCode.PROTOCOL, "the plan has an unexpected part"))
        if ("rootfs" in roots && !e.compat.rootfsAllowed) { send(ch, Msg.Refuse(RefuseCode.INCOMPATIBLE, 0, 0, "different processor type")); throw Stop(Outcome.Failed(FailCode.INCOMPATIBLE, "The installed system cannot move between different processor types.")) }
        summary = s; chunkSize = pm.chunkSize
        val resumeFrom = resumableOffset(s, pm.chunkSize)
        val space = Estimate.check(s, freeSpace() + if (resumeFrom > 0) resumeFrom else 0)
        events.plan(s, space)
        if (!space.ok) { send(ch, Msg.Refuse(RefuseCode.NO_SPACE, space.needed, space.free, "not enough free space")); throw Stop(Outcome.Refused(RefuseCode.NO_SPACE, space.needed, space.free, "Not enough free space")) }
        val ok = awaitGate(ch, acceptGate)
        if (!ok) { send(ch, Msg.Refuse(RefuseCode.DECLINED, 0, 0, "declined")); throw Stop(Outcome.Cancelled(false)) }
        prepareStaging(s, pm.chunkSize, resumeFrom)
        accepted = true
        send(ch, Msg.Accept(resumeFrom))
        return receive(ch, resumeFrom)
    }

    private fun awaitPlan(ch: Channel): Msg.PlanMsg = next(ch, userTimeoutMs) as? Msg.PlanMsg ?: throw Stop(Outcome.Failed(FailCode.PROTOCOL, "expected the transfer plan"))

    private fun resumableOffset(s: PlanSummary, chunk: Int): Long {
        if (!part.isFile || !meta.isFile) return 0
        val m = Properties().also { p -> meta.inputStream().use { p.load(it) } }
        if (m.getProperty("digest") != s.digest || m.getProperty("chunk") != chunk.toString() || m.getProperty("total") != s.totalBytes.toString()) return 0
        val whole = part.length() / chunk * chunk
        return maxOf(0, if (loadedFromDisk) whole - chunk else whole)
    }

    private fun prepareStaging(s: PlanSummary, chunk: Int, resumeFrom: Long) {
        if (resumeFrom == 0L) TreeOps.deleteTree(dir)
        dir.mkdirs()
        val p = Properties(); p.setProperty("digest", s.digest); p.setProperty("chunk", chunk.toString()); p.setProperty("total", s.totalBytes.toString())
        meta.outputStream().use { p.store(it, null) }
    }

    private fun resume(ch: Channel, c: Msg.Challenge): Outcome {
        val e = est!!; val s = summary!!
        if (ch.serverFingerprint != e.fp) throw Stop(Outcome.Failed(FailCode.PROTOCOL, "The other device presented a different certificate."))
        val nonce = Crypto.random(16)
        val have = if (finished) s.totalBytes else part.length() / chunkSize * chunkSize
        send(ch, Msg.Resume(e.id, nonce, PairCrypto.resumeProof(e.key, "R", c.nonce, nonce, ch.serverFingerprint), have, s.digest))
        when (val m = next(ch)) {
            is Msg.AuthOk -> {
                val expected = PairCrypto.resumeProof(e.key, "S", c.nonce, nonce, ch.serverFingerprint)
                if (!Crypto.constantTimeEquals(expected, m.proof)) throw Stop(Outcome.Failed(FailCode.PROTOCOL, "The other device could not prove it is the same sender."))
            }
            is Msg.Reject -> throw Stop(Outcome.Rejected(m.code, m.detail, m.remaining).let { if (m.code == RejectCode.PLAN_CHANGED || m.code == RejectCode.UNKNOWN_SESSION) Outcome.Failed(FailCode.PEER, m.detail) else it })
            else -> throw Stop(Outcome.Failed(FailCode.PROTOCOL, "unexpected answer to the resume request"))
        }
        return receive(ch, have)
    }

    private fun receive(ch: Channel, resumeFrom: Long): Outcome {
        events.phase(Phase.Transferring)
        val s = summary!!
        speed.add(resumeFrom)
        RandomAccessFile(part, "rw").use { raf ->
            if (!finished) raf.setLength(resumeFrom)
            var pos = resumeFrom
            while (true) {
                when (val m = next(ch)) {
                    is Msg.Chunk -> {
                        if (finished) continue
                        if (m.offset != pos || m.data.isEmpty() || m.data.size > chunkSize || pos + m.data.size > s.totalBytes) throw Stop(Outcome.Failed(FailCode.PROTOCOL, "chunk out of order"))
                        if (!Crypto.constantTimeEquals(PairCrypto.chunkTag(est!!.key, m.offset, m.data), m.tag)) {
                            runCatching { send(ch, Msg.Failed("A chunk failed its integrity check.")) }
                            throw Stop(Outcome.Failed(FailCode.TAMPERED, "A piece of the data was modified on the way and was rejected. Nothing was changed on this device."))
                        }
                        raf.seek(pos); raf.write(m.data); pos += m.data.size; received = pos
                        send(ch, Msg.Ack(pos))
                        speed.add(pos); events.progress(pos, s.totalBytes, speed.bytesPerSecond)
                    }
                    is Msg.End -> {
                        if (finished) { runCatching { send(ch, Msg.Done) }; return Outcome.Done }
                        raf.fd.sync()
                        return finalize(ch, m, pos)
                    }
                    else -> throw Stop(Outcome.Failed(FailCode.PROTOCOL, "unexpected message during transfer"))
                }
            }
        }
    }

    private fun finalize(ch: Channel, end: Msg.End, pos: Long): Outcome {
        val s = summary!!; val key = est!!.key
        events.phase(Phase.Verifying)
        if (end.total != s.totalBytes || pos != s.totalBytes || !Crypto.constantTimeEquals(PairCrypto.endTag(key, end.total, end.sha256), end.tag))
            throw failFinal(ch, FailCode.CHECKSUM, "The transfer ended with a wrong size.")
        val d = Crypto.newSha256()
        part.inputStream().buffered(1 shl 16).use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }
        if (!Crypto.constantTimeEquals(d.digest(), end.sha256)) throw failFinal(ch, FailCode.CHECKSUM, "The checksum of the received data does not match. Nothing was changed on this device.")

        events.phase(Phase.Finalizing)
        val op = "migrate-${System.currentTimeMillis()}"
        journal.begin(op, "receive migration")
        try {
            journal.step(op, "extract")
            TreeOps.deleteTree(tree); tree.mkdirs()
            try { part.inputStream().use { ArchiveExtractor(tree).extract(it) } }
            catch (e: ArchiveException) { throw failFinal(ch, FailCode.EXTRACT, "The received data could not be unpacked safely: ${e.message}") }
            val sel = Selection.decode(s.selection)
            val steps = ArrayList<SwapStep>()
            val th = File(tree, "home")
            if (th.isDirectory) {
                if (Item.HOME in sel.items) steps += SwapStep(th, layout.home)
                else { // only dotfiles or sensitive items: merge them into a copy of the current home
                    val merged = File(tree, "home-merged"); TreeOps.copyTree(layout.home, merged); TreeOps.overlay(th, merged); steps += SwapStep(merged, layout.home)
                }
            }
            File(tree, "rootfs").takeIf { it.isDirectory }?.let { steps += SwapStep(it, layout.rootfs) }
            val imp = File(tree, "import")
            for (n in listOf("settings", "meta")) File(tree, n).takeIf { it.isDirectory }?.let { imp.mkdirs(); it.renameTo(File(imp, n)) }
            if (imp.isDirectory) steps += SwapStep(imp, File(layout.state, "migration-import"))
            journal.step(op, "swap")
            try { swap.swapAll(steps) } catch (e: SwapException) { throw failFinal(ch, FailCode.SWAP, "${e.message} Your data on this device was kept as it was.") }
            catch (e: Throwable) { throw failFinal(ch, FailCode.SWAP, "Putting the data in place failed (${e.message}). Your data on this device was kept as it was.") }
            journal.commit(op)
        } catch (e: Stop) { journal.abort(op, e.outcome.toString()); throw e }
        catch (e: Throwable) { journal.abort(op, e.message ?: e.javaClass.simpleName); throw failFinal(ch, FailCode.IO, e.message ?: "I/O error") }
        finished = true
        TreeOps.deleteTree(dir)
        runCatching { send(ch, Msg.Done) }
        events.phase(Phase.Done)
        return Outcome.Done
    }

    private fun failFinal(ch: Channel, code: FailCode, detail: String): Stop {
        runCatching { send(ch, Msg.Failed(detail)) }
        return Stop(Outcome.Failed(code, detail))
    }

    /** The folder holding the old home and so on after a successful swap, for the done screen. */
    fun keptPrevious(): List<File> = listOf(layout.home, layout.rootfs, File(layout.state, "migration-import")).map { SwapStep.previousOf(it) }.filter { it.exists() }
}
