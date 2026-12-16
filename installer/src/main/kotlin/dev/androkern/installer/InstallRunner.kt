package dev.androkern.installer

import dev.androkern.installer.catalog.Distro
import dev.androkern.installer.catalog.FontSet
import dev.androkern.installer.catalog.ShellProfile
import dev.androkern.installer.exec.CommandRunner
import dev.androkern.installer.guest.GuestScripts
import dev.androkern.installer.guest.LoginShell
import dev.androkern.installer.guest.Proot
import dev.androkern.installer.guest.ProotConfig
import dev.androkern.installer.net.Downloader
import java.io.File

/** What the user chose in first-run setup. The password lives in memory only: it is sent to `chpasswd` on stdin and never persisted or logged. */
class InstallRequest(val username: String, val password: CharArray, val shell: LoginShell, val installFonts: Boolean = true)

/** Everything the base install needs from the catalog. */
class InstallPlan(val distro: Distro, val zsh: ShellProfile, val bash: ShellProfile, val fonts: FontSet)

interface InstallEvents {
    fun stageStarted(stage: InstallStage) {}
    fun progress(stage: InstallStage, done: Long, total: Long) {}
    fun line(stage: InstallStage, text: String) {}
    fun stageDone(stage: InstallStage) {}
}

enum class InstallStage(val title: String) {
    PREFLIGHT("Checking space"), DOWNLOAD("Downloading Debian"), EXTRACT("Unpacking"), CONFIGURE("Configuring"),
    PACKAGES("Installing base packages"), ACCOUNT("Creating your account"), SHELL("Setting up your shell"), FINALIZE("Finishing"),
}

class InstallException(val stage: InstallStage, message: String, cause: Throwable? = null) : Exception("${stage.title} failed: $message", cause)
class InsufficientSpaceException(val neededMb: Long, val availableMb: Long) : Exception("Not enough free space: need about $neededMb MB, have $availableMb MB")

/**
 * Base (terminal-only) install as resumable, journaled stages. Completed stages are recorded in the state file
 * (`install.<stage>=done`), so after a failure, kill or reboot the next run continues where it stopped; a stage that
 * was interrupted is redone from its own start (every stage is idempotent). Nothing outside the rootfs and the
 * downloads directory is touched, and the user's `home/` is never deleted.
 */
class InstallRunner(
    private val layout: Layout,
    private val store: StateStore,
    private val journal: Journal,
    private val plan: InstallPlan,
    private val nativeLibDir: File,
    private val runner: CommandRunner,
    private val downloader: Downloader,
    private val events: InstallEvents = object : InstallEvents {},
    private val freeBytes: () -> Long = { layout.root.usableSpace },
    private val cancelled: () -> Boolean = { false },
) {
    private val proot get() = ProotConfig(nativeLibDir, layout)
    private fun key(s: InstallStage) = "install.${s.name.lowercase()}"
    // "set" is what builds before the Phase 7 fix left in `install.shell`: finalize overwrote the SHELL stage's "done" with "set"
    // (same key), so every later run saw the stage as unfinished and ran the shell setup again. Both values mean done.
    private fun done(s: InstallStage) = store.load().get(key(s)).let { it == "done" || (s == InstallStage.SHELL && it == "set") }
    private fun markDone(s: InstallStage) { store.update { it.with(key(s), "done") }; events.stageDone(s) }
    val isInstalled: Boolean get() = store.load().get("install.base") == "done"

    fun run(req: InstallRequest) {
        Accounts_check(req)
        store.requireWritable()
        layout.ensure()
        val op = "install-base-${System.currentTimeMillis()}"
        journal.begin(op, "install ${plan.distro.id} ${plan.distro.version}")
        try {
            for (stage in InstallStage.values()) {
                if (cancelled()) throw InstallException(stage, "cancelled")
                if (done(stage)) continue
                events.stageStarted(stage); journal.step(op, stage.name)
                try {
                    when (stage) {
                        InstallStage.PREFLIGHT -> preflight()
                        InstallStage.DOWNLOAD -> download()
                        InstallStage.EXTRACT -> extract()
                        InstallStage.CONFIGURE -> configure()
                        InstallStage.PACKAGES -> packages(req)
                        InstallStage.ACCOUNT -> account(req)
                        InstallStage.SHELL -> shell(req)
                        InstallStage.FINALIZE -> finalizeInstall()
                    }
                } catch (e: InstallException) { throw e } catch (e: InsufficientSpaceException) { throw e }
                catch (e: Exception) { throw InstallException(stage, e.message ?: e.javaClass.simpleName, e) }
                // PREFLIGHT is re-evaluated on every run (space can change); everything else is remembered.
                if (stage != InstallStage.PREFLIGHT) markDone(stage) else events.stageDone(stage)
            }
            journal.commit(op)
        } catch (t: Throwable) {
            journal.abort(op, t.message ?: t.javaClass.simpleName)
            throw t
        } finally {
            req.password.fill('\u0000')
        }
    }

    @Suppress("FunctionName")
    private fun Accounts_check(req: InstallRequest) {
        dev.androkern.installer.guest.Accounts.validateUsername(req.username)?.let { throw IllegalArgumentException(it) }
        dev.androkern.installer.guest.Accounts.validatePassword(String(req.password))?.let { throw IllegalArgumentException(it) }
    }

    private fun preflight() {
        // Bytes already on disk from an earlier run (a finished or partial download) do not need to be found again: a resume
        // after a kill during unpacking must not be refused on a nearly full disk for space it already holds.
        val already = minOf(plan.distro.rootfsSize, tarball().length() + File(tarball().path + ".part").length())
        val needMb = plan.distro.diskMb.toLong() + (plan.distro.rootfsSize - already) / (1024 * 1024) + 64
        val haveMb = freeBytes() / (1024 * 1024)
        if (haveMb < needMb && !rootfsPresent()) throw InsufficientSpaceException(needMb, haveMb)
    }

    private fun tarball() = File(layout.downloads, "debian-${plan.distro.version}.tar.gz")

    private fun download() {
        if (rootfsPresent()) return
        downloader.download(plan.distro.rootfsUrl, tarball(), plan.distro.rootfsSha256, plan.distro.rootfsSize,
            progress = { d, t -> events.progress(InstallStage.DOWNLOAD, d, t) }, cancelled = cancelled)
    }

    /** Written only after a complete, checked extraction, so a half-extracted tree is never mistaken for a finished one. */
    private fun marker() = File(layout.rootfs, ".androkern-extracted")
    private fun rootfsPresent() = marker().exists()

    private fun extract() {
        if (rootfsPresent()) return
        // Extract in place: proot's --link2symlink records absolute paths, so a tree extracted elsewhere and renamed
        // would have broken hard-link replacements (e.g. /usr/bin/perl).
        layout.rootfs.deleteRecursively(); layout.rootfs.mkdirs()
        val r = runner.run(Proot.extract(nativeLibDir, layout, tarball(), layout.rootfs), timeoutSec = 1800) { events.line(InstallStage.EXTRACT, it) }
        if (!r.ok) throw IOExceptionWithOutput("extract exited ${r.exitCode}", r.output)
        if (!File(layout.rootfs, "usr/bin/bash").exists()) throw IOExceptionWithOutput("the archive does not look like a Debian rootfs", r.output)
        AtomicFile.writeText(marker(), plan.distro.version + "\n")
        tarball().delete()
    }

    private class IOExceptionWithOutput(msg: String, output: String) : java.io.IOException("$msg: ${output.takeLast(300)}")

    private fun configure() {
        for ((path, text) in GuestScripts.baseConfigFiles()) AtomicFile.writeText(File(layout.rootfs, path), text)
    }

    private fun guestRoot(script: String, stdin: String? = null, timeoutSec: Long = 1800, stage: InstallStage) {
        val r = runner.run(Proot.asRoot(proot, listOf("/bin/bash", "-c", script)), stdin, timeoutSec) { events.line(stage, it) }
        if (!r.ok) throw IOExceptionWithOutput("guest command exited ${r.exitCode}", r.output)
    }

    private fun wantedPackages(shell: LoginShell): List<String> {
        val extra = if (shell == LoginShell.ZSH) plan.zsh.packages else plan.bash.packages
        return (plan.distro.packages + extra).distinct()
    }

    private fun packages(req: InstallRequest) {
        guestRoot(GuestScripts.aptInstall(wantedPackages(req.shell)), stage = InstallStage.PACKAGES)
        guestRoot(GuestScripts.prepareSudo(), stage = InstallStage.PACKAGES)
    }

    /**
     * Brings a finished base install up to the current catalog: missing packages (including `ssh`) are installed, and the
     * account is put back in sudoers. The password and `home/` are left alone. Safe to call on every start; a matching
     * package record and the guest files already in place skip apt.
     */
    fun repairBase(onLine: (String) -> Unit = {}) {
        if (!isInstalled) return
        store.requireWritable()
        val state = store.load()
        val user = state.get("account.user") ?: return
        if (dev.androkern.installer.guest.Accounts.validateUsername(user) != null) return
        val shell = if (state.get("account.shell") == "bash") LoginShell.BASH else LoginShell.ZSH
        val wanted = wantedPackages(shell)
        val recorded = state.get("component.debian.packages")?.split(',')?.filter { it.isNotEmpty() }?.toSet()
        val missingBinary = !File(layout.rootfs, "usr/bin/ssh").isFile || !File(layout.rootfs, "usr/bin/sudo").isFile
        val needApt = recorded == null || wanted.any { it !in recorded } || missingBinary
        val op = "install-repair-${System.currentTimeMillis()}"
        journal.begin(op, "repair base: ${if (needApt) "packages " else ""}account")
        try {
            if (needApt) {
                val r = runner.run(Proot.asRoot(proot, listOf("/bin/bash", "-c", GuestScripts.aptInstall(wanted))), null, 1800, onLine)
                if (!r.ok) throw IOExceptionWithOutput("guest command exited ${r.exitCode}", r.output)
            }
            val repaired = runner.run(Proot.asRoot(proot, listOf("/bin/bash", "-c", GuestScripts.repairAccount(user))), null, 300, onLine)
            if (!repaired.ok) throw IOExceptionWithOutput("guest command exited ${repaired.exitCode}", repaired.output)
            store.update { it.with("component.debian.packages", wanted.sorted().joinToString(",")) }
            journal.commit(op)
        } catch (t: Throwable) {
            journal.abort(op, t.message ?: t.javaClass.simpleName)
            throw t
        }
    }

    /**
     * The account's home is a bind mount from outside the rootfs, so useradd inside the guest cannot fill it from /etc/skel.
     * Do it from the host, only when the home is empty (never overwrite anything the user has).
     */
    private fun seedHome(user: String) {
        val home = File(layout.home, user).apply { mkdirs() }
        val skel = File(layout.rootfs, "etc/skel")
        if (home.list().isNullOrEmpty() && skel.isDirectory) skel.copyRecursively(home, overwrite = false)
    }

    private fun account(req: InstallRequest) {
        guestRoot(GuestScripts.createUser(req.username, req.shell), String(req.password) + "\n", 300, InstallStage.ACCOUNT)
        seedHome(req.username)
        // The name and shell are not secret; the app needs them to open a terminal. The password is never stored.
        store.update { it.with("account.user", req.username).with("account.shell", req.shell.name.lowercase()) }
    }

    private fun shell(req: InstallRequest) {
        if (req.shell != LoginShell.ZSH) return
        val r = runner.run(Proot.asUser(proot, req.username, GuestScripts.zshSetup(plan.zsh)), null, 1800) { events.line(InstallStage.SHELL, it) }
        if (!r.ok) throw IOExceptionWithOutput("zsh setup exited ${r.exitCode}", r.output)
        if (req.installFonts) installFonts()
    }

    /** MesloLGS NF for Powerlevel10k: downloaded and verified, kept for the app's terminal and copied into the guest for desktop terminals. */
    private fun installFonts() {
        val dir = File(layout.root, "fonts").also { it.mkdirs() }
        val guestDir = File(layout.rootfs, "usr/local/share/fonts/meslo-lgs-nf").also { it.mkdirs() }
        for (f in plan.fonts.files) {
            val dest = File(dir, f.name)
            downloader.download(plan.fonts.baseUrl + f.name.replace(" ", "%20"), dest, f.sha256, f.size, cancelled = cancelled)
            dest.copyTo(File(guestDir, f.name), overwrite = true)
        }
    }

    private fun finalizeInstall() {
        val shell = if (store.load().get("account.shell") == "bash") LoginShell.BASH else LoginShell.ZSH
        store.update {
            it.with("component.${plan.distro.id}", plan.distro.version)
                .with("component.debian.packages", wantedPackages(shell).sorted().joinToString(","))
                .with("install.base", "done")
        }
    }
}
