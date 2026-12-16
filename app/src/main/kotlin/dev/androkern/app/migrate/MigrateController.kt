package dev.androkern.app.migrate

import android.content.Context
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.androkern.app.BuildInfo
import dev.androkern.installer.Journal
import dev.androkern.installer.Layout
import dev.androkern.installer.Migrations
import dev.androkern.installer.StateStore
import dev.androkern.installer.migrate.DeviceInfo
import dev.androkern.installer.migrate.Estimate
import dev.androkern.installer.migrate.Events
import dev.androkern.installer.migrate.Outcome
import dev.androkern.installer.migrate.PackageList
import dev.androkern.installer.migrate.PairTarget
import dev.androkern.installer.migrate.PairingPayload
import dev.androkern.installer.migrate.PairingSession
import dev.androkern.installer.migrate.Phase
import dev.androkern.installer.migrate.PlanSummary
import dev.androkern.installer.migrate.ReceiverSession
import dev.androkern.installer.migrate.RejectCode
import dev.androkern.installer.migrate.Selection
import dev.androkern.installer.migrate.SenderSession
import dev.androkern.installer.migrate.SessionCert
import dev.androkern.installer.migrate.Sources
import dev.androkern.installer.migrate.TlsTransport
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Owns one device-to-device transfer for the UI: starts the engine on a worker thread, turns its events into [MigrateUi]
 * and keeps the foreground service alive while it runs. The engine (installer/migrate) holds all the rules; this class is wiring.
 * UNVERIFIED ON DEVICE: see docs/PHASE7C-MIGRATE.md for the checks.
 */
class MigrateController(context: Context, private val layout: Layout, private val discovery: DeviceDiscovery = AndroidNsd(context), val scanner: QrScanner = NoScanner) {
    private val app = context.applicationContext
    var ui by mutableStateOf(MigrateUi()); private set

    @Volatile private var sender: SenderSession? = null
    @Volatile private var receiver: ReceiverSession? = null
    @Volatile private var generation = 0
    private val lock = Any()

    private fun update(f: (MigrateUi) -> MigrateUi) { synchronized(lock) { val prev = ui; ui = f(prev).stamped(prev, System.currentTimeMillis()) } }
    private fun fail(o: Outcome) { MigrateText.errorFor(o)?.let { e -> update { it.copy(step = Step.Error, error = e) } } ?: update { it.copy(step = Step.ChooseRole, role = null) } }

    val deviceInfo: DeviceInfo by lazy {
        val name = runCatching { android.provider.Settings.Global.getString(app.contentResolver, "device_name") }.getOrNull()?.takeIf { it.isNotBlank() } ?: Build.MODEL
        val debian = runCatching { StateStore(layout).load().get("component.debian") }.getOrNull()?.substringBefore('.') ?: "13"
        DeviceInfo(name.take(64), BuildInfo.versionName, Migrations.all.maxOf { it.to }, Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown", debian.take(32))
    }

    // ---- shared steps
    fun chooseRole(role: Role) { if (role == Role.Sender) startSend() else { update { MigrateUi(step = Step.ReceiveEntry, role = Role.Receiver) }; browse() } }
    fun back() { cancelInternal(); update { MigrateUi() } }
    fun confirmWords(ok: Boolean) { val s = sender; val r = receiver; if (ok) { s?.confirmWords(); r?.confirmWords(); update { it.copy(localConfirmed = true) } } else { s?.denyWords(); r?.denyWords() } }
    fun togglePause() { val p = !ui.paused; sender?.pause(p); receiver?.pause(p); update { it.copy(paused = p) } }
    fun cancel() { sender?.cancel(); receiver?.cancel(); cancelInternal(); update { MigrateUi() } }
    fun acceptPlan(ok: Boolean) { receiver?.acceptPlan(ok); if (!ok) { cancel() } else update { it.copy(step = Step.Progress) } }
    fun select(sel: Selection): String? { val e = sender?.select(sel); if (e == null) update { it.copy(selection = sel, step = Step.Progress) }; return e }
    @Volatile private var keptFiles: List<File> = emptyList()
    /** Deletes what the receive kept aside (e.g. home.before-restore); the done screen asks first. */
    fun deleteKept() { val f = keptFiles; keptFiles = emptyList(); Thread({ f.forEach { it.deleteRecursively() }; update { it.copy(keptPrevious = emptyList()) } }, "androkern-migrate-delete").start() }
    fun discardPartial() { receiver?.discardPartial() ?: ReceiverSession(deviceInfo, layout, Journal(File(layout.state, "journal.log")), PairTarget.Code("")).discardPartial() }

    private fun cancelInternal() {
        generation++
        sender?.cancel(); receiver?.cancel(); sender = null; receiver = null
        runCatching { discovery.stop() }; MigrateService.stop(app)
    }

    private val events = object : Events {
        override fun phase(p: Phase) { when (p) {
            Phase.Transferring -> update { if (it.step != Step.Progress) it.copy(step = Step.Progress) else it }
            Phase.Choosing -> { update { it.copy(step = Step.Choose) }; loadInventory() }
            Phase.Planning -> update { if (it.role == Role.Receiver) it.copy(step = Step.WaitingForChoice) else it }
            else -> {}
        } }
        override fun words(words: List<String>, peer: DeviceInfo, notes: List<String>) = update { it.copy(step = Step.Confirm, words = words, peer = peer, notes = notes) }
        override fun progress(done: Long, total: Long, bytesPerSecond: Long) {
            update { it.copy(done = done, total = total, bytesPerSecond = bytesPerSecond, step = if (it.step == Step.Interrupted) Step.Progress else it.step) }
            if (total > 0) MigrateService.update(app, "${MigrateText.size(done)} of ${MigrateText.size(total)}", (done * 100 / total).toInt())
        }
        override fun paused(local: Boolean, peer: Boolean) = update { it.copy(paused = local, peerPaused = peer) }
        override fun plan(summary: PlanSummary, space: Estimate.Space) = update { it.copy(plan = summary, space = space, step = Step.PlanAsk) }
    }

    // ---- sender
    private fun sources(): Sources {
        val dir = File(layout.tmp, "migrate-export").also { TreeDelete(it); it.mkdirs() }
        val state = runCatching { StateStore(layout).load() }.getOrNull()
        fun export(prefix: String, name: String): List<File> {
            val lines = state?.let { st -> listOf("app.theme", "desktop.scale").filter { it.startsWith(prefix) }.mapNotNull { k -> st.get(k)?.let { "$k=$it" } } }.orEmpty()
            return if (lines.isEmpty()) emptyList() else listOf(File(dir, name).also { it.writeText(lines.joinToString("\n") + "\n") })
        }
        val audio = File(app.filesDir, dev.androkern.app.audio.AudioBridge.SETTINGS_FILE).takeIf { it.isFile }
        return Sources(layout.home, layout.rootfs, appSettings = export("app.", "app.properties") + listOfNotNull(audio), addonSettings = export("desktop.", "desktop.properties"), packageList = { PackageList.fromRootfs(layout.rootfs) })
    }

    private fun TreeDelete(f: File) { f.deleteRecursively() }

    fun startSend() {
        cancelInternal()
        val gen = generation
        update { MigrateUi(step = Step.Connecting, role = Role.Sender) }
        MigrateService.update(app, "Waiting for the new device")
        Thread({
            var listener: TlsTransport.Listener? = null
            try {
                val cert = SessionCert.generate(); val l = TlsTransport.listen(cert); listener = l
                val pairing = PairingSession()
                val s = SenderSession(deviceInfo, sources(), pairing, events); sender = s
                val host = localAddress() ?: throw IOException("This device has no Wi-Fi address. Connect to Wi-Fi first (or turn on a hotspot on one device).")
                discovery.announce(deviceInfo.name, l.port)
                val payload = PairingPayload(deviceInfo.name, host, l.port, cert.fingerprint, pairing.nonce)
                update { it.copy(step = Step.SendWaiting, code = pairing.code, qr = payload.encode(), address = "$host:${l.port}", secondsLeft = pairing.secondsLeft()) }
                while (gen == generation) {
                    if (s.peerInfo == null) {
                        update { if (it.step == Step.SendWaiting) it.copy(secondsLeft = pairing.secondsLeft()) else it }
                        if (pairing.expired()) { fail(Outcome.Rejected(RejectCode.EXPIRED, "")); break }
                        if (pairing.locked) { fail(Outcome.Rejected(RejectCode.LOCKED, "")); break }
                    }
                    val ch = l.accept(500) ?: continue
                    when (val o = s.run(ch)) {
                        Outcome.Done -> { update { it.copy(step = Step.Done) }; break }
                        is Outcome.Rejected -> { if (o.code == RejectCode.LOCKED || o.code == RejectCode.EXPIRED) { fail(o); break } }
                        is Outcome.Dropped -> if (s.resumable) update { it.copy(step = Step.Interrupted) } else { fail(o); break }
                        else -> { if (gen == generation) fail(o); break }
                    }
                }
            } catch (e: Exception) { if (gen == generation) update { it.copy(step = Step.Error, error = ErrorInfo(ErrorKind.Network, "Could not start", e.message ?: e.javaClass.simpleName)) } }
            finally { listener?.close(); runCatching { discovery.stop() }; MigrateService.stop(app); File(layout.tmp, "migrate-export").deleteRecursively() }
        }, "androkern-migrate-send").start()
    }

    fun inventory() = sender?.inventory()
    fun loadInventory() { Thread({ val inv = sender?.inventory(); update { it.copy(inventory = inv, selection = it.selection ?: inv?.let { _ -> Selection.default() }) } }, "androkern-migrate-inv").start() }

    // ---- receiver
    private fun browse() { runCatching { discovery.startBrowsing { list -> update { it.copy(discovered = list) } } } }

    /** [address] is `host:port` (picked from discovery, or typed); [payload] is the scanned QR code when there is one. */
    fun startReceive(address: String, code: String, payload: PairingPayload? = null) {
        val host = payload?.host ?: address.substringBeforeLast(':', "")
        val port = payload?.port ?: address.substringAfterLast(':', "").toIntOrNull() ?: 0
        if (host.isEmpty() || port !in 1..65535) { update { it.copy(step = Step.Error, error = ErrorInfo(ErrorKind.Retry, "Address needed", "Pick the other device from the list, or type its address as shown on its screen (for example 192.168.1.20:40123).")) }; return }
        if (payload == null && !Regex("\\d{6}").matches(code)) { update { it.copy(step = Step.Error, error = ErrorInfo(ErrorKind.Retry, "Enter the 6-digit code", "The code is shown on the old device.")) }; return }
        runCatching { discovery.stop() }
        val gen = ++generation
        update { MigrateUi(step = Step.Connecting, role = Role.Receiver) }
        MigrateService.update(app, "Connecting to the other device")
        val r = ReceiverSession(deviceInfo, layout, Journal(File(layout.state, "journal.log")), payload?.let { PairTarget.Qr(it) } ?: PairTarget.Code(code), events); receiver = r
        Thread({
            var attempt = 0
            try {
                while (gen == generation) {
                    val ch = try { TlsTransport.connect(host, port, payload?.fingerprint) } catch (e: IOException) {
                        if (r.resumable && attempt++ < MAX_RECONNECTS) { update { it.copy(step = Step.Interrupted, reconnectAttempt = attempt) }; Thread.sleep(3000); continue }
                        fail(Outcome.Dropped("Could not reach the other device")); break
                    }
                    when (val o = r.run(ch)) {
                        Outcome.Done -> { keptFiles = r.keptPrevious(); update { it.copy(step = Step.Done, keptPrevious = keptFiles.map { f -> f.name }) }; applyImportedSettings(); break }
                        is Outcome.Dropped -> if (r.resumable && attempt++ < MAX_RECONNECTS) { update { it.copy(step = Step.Interrupted, reconnectAttempt = attempt) }; Thread.sleep(3000) } else { fail(o); break }
                        else -> { if (gen == generation) fail(o); break }
                    }
                }
            } catch (e: Exception) { if (gen == generation) update { it.copy(step = Step.Error, error = ErrorInfo(ErrorKind.Other, "Something went wrong", e.message ?: e.javaClass.simpleName)) } }
            finally { MigrateService.stop(app) }
        }, "androkern-migrate-receive").start()
    }

    /** Applies the few app settings that came along; the rest of `state/migration-import` is kept for the installer to use. Best effort. */
    private fun applyImportedSettings() = runCatching {
        val dir = File(layout.state, "migration-import/settings")
        fun props(f: File) = f.takeIf { it.isFile }?.readLines().orEmpty().mapNotNull { l -> l.indexOf('=').takeIf { it > 0 }?.let { l.substring(0, it) to l.substring(it + 1) } }
        val pairs = props(File(dir, "app/app.properties")) + props(File(dir, "addon/desktop.properties"))
        if (pairs.isNotEmpty()) StateStore(layout).update { st -> pairs.fold(st) { a, (k, v) -> a.with(k, v) } }
        File(dir, "app/${dev.androkern.app.audio.AudioBridge.SETTINGS_FILE}").takeIf { it.isFile }?.copyTo(File(app.filesDir, dev.androkern.app.audio.AudioBridge.SETTINGS_FILE), overwrite = true)
    }

    private fun localAddress(): String? = NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().firstOrNull { it.isSiteLocalAddress }?.hostAddress

    companion object { const val MAX_RECONNECTS = 40 }
}
