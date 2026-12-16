package dev.androkern.installer.safety

import dev.androkern.installer.AddonEvents
import dev.androkern.installer.AddonRunner
import dev.androkern.installer.AddonStage
import dev.androkern.installer.InstallEvents
import dev.androkern.installer.InstallPlan
import dev.androkern.installer.InstallRequest
import dev.androkern.installer.InstallRunner
import dev.androkern.installer.InstallStage
import dev.androkern.installer.Journal
import dev.androkern.installer.Layout
import dev.androkern.installer.Migration
import dev.androkern.installer.Migrations
import dev.androkern.installer.StateStore
import dev.androkern.installer.exec.Command
import dev.androkern.installer.exec.CommandResult
import dev.androkern.installer.exec.CommandRunner
import dev.androkern.installer.guest.LoginShell
import dev.androkern.installer.net.Downloader
import dev.androkern.installer.safety.Fixtures.USER
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Kill-at-every-step injection. A "process death" is simulated by freezing a copy of the whole data directory at each point
 * where a real death would leave a distinct on-disk state (the code under test keeps running, the copy is what a restarted
 * app would find). Every frozen copy is then resumed with fresh objects and must end exactly where an uninterrupted run ends.
 */
class KillInjectionTest {
    private fun fresh(f: Fixtures.Fixture): Layout = Layout(File(tempRoot(), "data")).also { it.root.mkdirs(); f.populate(it) }

    private val future = Migrations.all + listOf(
        Migration(2, "rename-key") { _, v -> v["account.name"] = v["account.user"] ?: return@Migration; v["touched.v2"] = "1" },
        Migration(3, "move-dir") { l, _ ->
            val old = File(l.root, "fonts"); val new = File(l.root, "assets-fonts")
            if (old.isDirectory && !new.exists()) old.renameTo(new)
            File(l.root, "marker-v3").writeText("3")
        },
        Migration(4, "defaults") { _, v -> v.putIfAbsent("desktop.scale", "auto") },
    )

    private fun core(l: Layout, hook: (String) -> Unit = {}) =
        StartupCore(l, StateStore.forApp(l, 4), Journal(l.journalFile), future, onMigrationPoint = hook)

    private fun assertSameEnd(name: String, resumed: Layout, baseline: Layout) {
        assertEquals(Fixtures.stableState(baseline), Fixtures.stableState(resumed), "$name: state differs from an uninterrupted run")
        val skip = { r: String -> r.startsWith("state/") || r.startsWith("tmp") }
        assertEquals(Fixtures.listing(baseline.root, skip), Fixtures.listing(resumed.root, skip), "$name: files differ")
        assertEquals(Fixtures.treeHash(baseline.home), Fixtures.treeHash(resumed.home), "$name: home differs")
    }

    // --- migrations --------------------------------------------------------------------------------------------------

    private val migrationFixtures get() = listOf(Fixtures.phase1, Fixtures.schema0WithKeys, Fixtures.baseInstalled(), Fixtures.installInterrupted, Fixtures.addonAt(3, false), Fixtures.addonAt(9, true))

    @Test fun killedAtEveryMigrationStepResumesToTheSameResult() {
        var resumes = 0
        for (fx in migrationFixtures) {
            val baseline = fresh(fx).also { File(it.root, "fonts").mkdirs(); core(it).run() }
            val live = fresh(fx).also { File(it.root, "fonts").mkdirs() }
            val points = ArrayList<Pair<String, Layout>>()
            core(live) { p -> points += p to Fixtures.snapshotOf(live) }.run()
            assertTrue(points.size >= 10, "${fx.name}: expected many kill points, got ${points.map { it.first }}")
            for ((p, snap) in points) {
                val out = core(snap).run()
                assertIs<StartupCore.Outcome.Ready>(out, "${fx.name} killed at $p")
                assertEquals(4, StateStore(snap).load().schema, "${fx.name} killed at $p")
                assertTrue(Journal(snap.journalFile).incomplete().isEmpty(), "${fx.name} killed at $p: journal still open")
                assertSameEnd("${fx.name} killed at $p", snap, baseline)
                resumes++
            }
        }
        assertTrue(resumes > 60)
    }

    @Test fun killedAgainWhileResumingStillConverges() {
        val fx = Fixtures.baseInstalled()
        val baseline = fresh(fx).also { File(it.root, "fonts").mkdirs(); core(it).run() }
        val live = fresh(fx).also { File(it.root, "fonts").mkdirs() }
        val first = ArrayList<Layout>()
        core(live) { first += Fixtures.snapshotOf(live) }.run()
        var n = 0
        for (s1 in first) {
            val second = ArrayList<Layout>()
            core(s1) { second += Fixtures.snapshotOf(s1) }.run()   // the resume itself dies at every point too
            for (s2 in second) {
                // Three unhealthy starts in a row is exactly what safe mode is for: it must hold the migration back, and leaving it must finish the job.
                val out = core(s2).run()
                if (out is StartupCore.Outcome.SafeMode) { core(s2).leaveSafeMode(); assertIs<StartupCore.Outcome.Ready>(core(s2).run()) } else assertIs<StartupCore.Outcome.Ready>(out)
                assertSameEnd("double kill #${n++}", s2, baseline)
            }
        }
        assertTrue(n > 40)
    }

    @Test fun anInterruptedMigrationIsReportedOnceAndNotForever() {
        val l = fresh(Fixtures.baseInstalled()); File(l.root, "fonts").mkdirs()
        val points = ArrayList<Layout>()
        core(l) { p -> if (p == "ran:move-dir") points += Fixtures.snapshotOf(l) }.run()
        val snap = points.single()
        assertEquals(1, Journal(snap.journalFile).incomplete().size, "frozen copy has the open operation")
        val first = assertIs<StartupCore.Outcome.Ready>(core(snap).run()); core(snap).markHealthy()
        assertEquals(1, first.recovered.size); assertTrue(first.recovered[0].contains("migrate"), first.recovered.toString())
        assertTrue(first.report.results.first { it.name == "journal" }.status.name == "OK", "doctor must not warn about an operation that was handled")
        val second = assertIs<StartupCore.Outcome.Ready>(core(snap).run())
        assertTrue(second.recovered.isEmpty())
    }

    // --- base install ------------------------------------------------------------------------------------------------

    private class Chaos(val layout: Layout) {
        val snaps = ArrayList<Pair<String, Layout>>()
        fun point(why: String) { snaps += why to Fixtures.snapshotOf(layout) }
    }

    /** Fake guest: tar extracts in two visible steps, everything else only records. Optionally freezes the data dir around each command. */
    private class FakeGuest(val chaos: Chaos? = null) : CommandRunner {
        override fun run(cmd: Command, stdin: String?, timeoutSec: Long, onLine: (String) -> Unit): CommandResult {
            chaos?.point("before command ${cmd.argv.last().take(30)}")
            if ("/system/bin/tar" in cmd.argv) {
                val into = File(cmd.argv.last())
                File(into, "usr/bin").mkdirs(); File(into, "usr/bin/bash").writeText("#!")
                chaos?.point("half extracted")
                File(into, "etc/skel").mkdirs(); File(into, "etc/skel/.bashrc").writeText("# skel")
                File(into, "etc").mkdirs(); File(into, "etc/os-release").writeText("ID=debian\nVERSION_ID=\"13\"\n")
            }
            chaos?.point("after command ${cmd.argv.last().take(30)}")
            return CommandResult(0, "", false)
        }
    }

    private class FakeDownload(val chaos: Chaos? = null) : Downloader() {
        override fun download(url: String, dest: File, sha256: String, size: Long?, progress: (Long, Long) -> Unit, cancelled: () -> Boolean) {
            chaos?.point("before download")
            dest.parentFile!!.mkdirs(); File(dest.path + ".part").writeText("partial"); chaos?.point("mid download")
            File(dest.path + ".part").delete(); dest.writeText("x")
            chaos?.point("after download")
        }
    }

    private fun installer(l: Layout, chaos: Chaos? = null): InstallRunner {
        val c = Fixtures.catalog
        return InstallRunner(l, StateStore.forApp(l), Journal(l.journalFile), InstallPlan(c.debian, c.zsh, c.bash, c.fonts), File("/lib"),
            FakeGuest(chaos), FakeDownload(chaos),
            object : InstallEvents {
                override fun stageStarted(stage: InstallStage) { chaos?.point("stage ${stage.name} started") }
                override fun stageDone(stage: InstallStage) { chaos?.point("stage ${stage.name} done") }
            })
    }

    private fun req() = InstallRequest(USER, "hunter2 pass".toCharArray(), LoginShell.ZSH, installFonts = false)

    private fun preInstallLayout(): Layout = fresh(Fixtures.phase1).also {
        File(it.home, "$USER").mkdirs(); File(it.home, "$USER/notes.txt").writeText("written before the install")
    }

    @Test fun baseInstallKilledAtEveryPointResumesToTheSameResult() {
        val baseline = preInstallLayout().also { installer(it).run(req()) }
        val live = preInstallLayout(); val chaos = Chaos(live)
        installer(live, chaos).run(req())
        assertTrue(chaos.snaps.size >= 25, "kill points: ${chaos.snaps.map { it.first }}")
        for ((why, snap) in chaos.snaps) {
            installer(snap).run(req())
            assertEquals("done", StateStore(snap).load().get("install.base"), "killed at '$why'")
            assertTrue(File(snap.rootfs, ".androkern-extracted").exists(), "killed at '$why'")
            assertEquals("written before the install", File(snap.home, "$USER/notes.txt").readText(), "killed at '$why': user file lost")
            assertFalse(File(snap.downloads, "debian-${Fixtures.catalog.debian.version}.tar.gz").exists(), "killed at '$why': tarball not cleaned")
            assertTrue(snap.downloads.listFiles { f -> f.name.endsWith(".part") }.isNullOrEmpty(), "killed at '$why': partial download left")
            assertEquals(Fixtures.stableState(baseline), Fixtures.stableState(snap), "killed at '$why'")
            val skip = { r: String -> r.startsWith("state/") || r.startsWith("tmp") }
            assertEquals(Fixtures.listing(baseline.rootfs, skip), Fixtures.listing(snap.rootfs, skip), "killed at '$why': rootfs differs")
        }
    }

    @Test fun aKilledInstallIsClosedByTheNextStartupAndThenResumable() {
        val live = preInstallLayout(); val chaos = Chaos(live)
        installer(live, chaos).run(req())
        val (_, snap) = chaos.snaps.first { it.first == "half extracted" }
        val out = assertIs<StartupCore.Outcome.Ready>(StartupCore(snap, StateStore.forApp(snap), Journal(snap.journalFile)).run())
        assertTrue(out.recovered.any { it.startsWith("install") }, out.recovered.toString())
        installer(snap).run(req())
        assertEquals("done", StateStore(snap).load().get("install.base"))
    }

    // --- add-on ------------------------------------------------------------------------------------------------------

    /** Emulates the guest script's effects on the rootfs: the removal script deletes its snapshot and leaves a completion marker. */
    private class AddonGuest(val l: Layout, val chaos: Chaos?) : CommandRunner {
        val scripts = ArrayList<String>()
        override fun run(cmd: Command, stdin: String?, timeoutSec: Long, onLine: (String) -> Unit): CommandResult {
            val script = cmd.argv.last(); scripts += script
            chaos?.point("before guest script")
            val snapshot = File(l.rootfs, "var/lib/androkern/gui-xfce.manual-before")
            if ("apt-get autoremove" in script) {
                if (!snapshot.exists() && !File(l.rootfs, "var/lib/androkern/gui-xfce.removal-done").exists()) return CommandResult(1, "no pre-install snapshot; refusing to guess what to remove", false)
                File(l.rootfs, "var/lib/androkern/gui-xfce.removal-done").also { if ("removal-done" in script) it.writeText("") }
                if ("rm -f" in script) snapshot.delete()
            } else { snapshot.parentFile.mkdirs(); if (!snapshot.exists()) snapshot.writeText("bash\n") }
            chaos?.point("after guest script")
            return CommandResult(0, "", false)
        }
    }

    private fun addonRunner(l: Layout, guest: CommandRunner, chaos: Chaos? = null) = AddonRunner(
        l, StateStore.forApp(l), Journal(l.journalFile), Fixtures.catalog.guiXfce, setOf("bash"), File("/lib"), guest,
        object : AddonEvents { override fun stageStarted(stage: AddonStage) { chaos?.point("stage ${stage.name}") } }, freeBytes = { 10L shl 30 }, apps = Fixtures.catalog.apps)

    @Test fun addonInstallKilledAtEveryPointResumes() {
        val baseline = fresh(Fixtures.baseInstalled()).also { addonRunner(it, AddonGuest(it, null)).install() }
        val live = fresh(Fixtures.baseInstalled()); val chaos = Chaos(live)
        addonRunner(live, AddonGuest(live, chaos), chaos).install()
        assertTrue(chaos.snaps.size >= 5)
        for ((why, snap) in chaos.snaps) {
            val homeBefore = Fixtures.homeHash(snap)
            addonRunner(snap, AddonGuest(snap, null)).install()
            assertEquals(Fixtures.stableState(baseline), Fixtures.stableState(snap), "killed at '$why'")
            for (f in Fixtures.catalog.guiXfce.files) assertEquals(f.content, File(snap.rootfs, f.dest.removePrefix("/")).readText(), "killed at '$why': ${f.dest}")
            assertEquals(homeBefore, Fixtures.homeHash(snap), "killed at '$why'")
        }
    }

    @Test fun addonRepairKilledAtEveryPointResumes() {
        fun start() = fresh(Fixtures.addonAt(5, true))
        val baseline = start().also { addonRunner(it, AddonGuest(it, null)).repair() }
        val live = start(); val chaos = Chaos(live)
        addonRunner(live, AddonGuest(live, chaos), chaos).repair()
        assertTrue(chaos.snaps.size >= 4)
        for ((why, snap) in chaos.snaps) {
            addonRunner(snap, AddonGuest(snap, null)).repair()
            assertEquals(Fixtures.stableState(baseline), Fixtures.stableState(snap), "killed at '$why'")
            assertFalse(addonRunner(snap, AddonGuest(snap, null)).needsRepair(), "killed at '$why'")
        }
    }

    @Test fun changingTheAppsKilledAtEveryPointResumes() {
        // v13 install that still means Firefox; the user swaps it for Chrome (remove + add in one operation).
        fun start() = fresh(Fixtures.addonAt(13, true))
        val baseline = start().also { addonRunner(it, AddonGuest(it, null)).setApps(setOf("chrome")) }
        val live = start(); val chaos = Chaos(live)
        addonRunner(live, AddonGuest(live, chaos), chaos).setApps(setOf("chrome"))
        assertTrue(chaos.snaps.size >= 4)
        for ((why, snap) in chaos.snaps) {
            val homeBefore = Fixtures.homeHash(snap)
            addonRunner(snap, AddonGuest(snap, null)).setApps(setOf("chrome"))
            assertEquals(Fixtures.stableState(baseline), Fixtures.stableState(snap), "killed at '$why'")
            assertEquals(setOf("chrome"), addonRunner(snap, AddonGuest(snap, null)).selectedApps(), "killed at '$why'")
            assertFalse(addonRunner(snap, AddonGuest(snap, null)).needsRepair(), "killed at '$why'")
            assertTrue(File(snap.rootfs, "etc/apt/sources.list.d/androkern-google-chrome.sources").isFile, "killed at '$why'")
            assertEquals(homeBefore, Fixtures.homeHash(snap), "killed at '$why': the app change touched home")
        }
    }

    @Test fun addonRemovalKilledAfterTheGuestScriptFinishedCanStillBeCompleted() {
        // Bug found by this suite: the removal script deleted its pre-install snapshot as its last act; a kill between the
        // script and the state update left an add-on recorded as installed whose removal then refused forever
        // ("no pre-install snapshot; refusing to guess").
        val live = fresh(Fixtures.addonAt(9, true)); val chaos = Chaos(live)
        addonRunner(live, AddonGuest(live, chaos), chaos).remove()
        assertTrue(chaos.snaps.size >= 2)
        for ((why, snap) in chaos.snaps) {
            val homeBefore = Fixtures.homeHash(snap)
            addonRunner(snap, AddonGuest(snap, null)).remove()
            val s = StateStore(snap).load()
            assertEquals(null, s.get("addon.gui-xfce"), "killed at '$why'")
            assertEquals(null, s.get("component.gui-xfce.packages"), "killed at '$why'")
            for (f in Fixtures.catalog.guiXfce.files) assertFalse(File(snap.rootfs, f.dest.removePrefix("/")).exists(), "killed at '$why': ${f.dest} left")
            assertEquals(homeBefore, Fixtures.homeHash(snap), "killed at '$why': removal touched home")
            assertFalse(File(snap.rootfs, "var/lib/androkern/gui-xfce.removal-done").exists(), "killed at '$why': marker left")
        }
    }
}
