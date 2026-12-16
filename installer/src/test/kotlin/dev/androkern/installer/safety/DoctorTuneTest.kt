package dev.androkern.installer.safety

import dev.androkern.installer.Doctor
import dev.androkern.installer.CoreChecks
import dev.androkern.installer.Journal
import dev.androkern.installer.Layout
import dev.androkern.installer.StateStore
import dev.androkern.installer.Status
import dev.androkern.installer.tempRoot
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class DoctorTuneTest {
    private val DAY = 86_400_000L
    private fun layout(f: Fixtures.Fixture = Fixtures.addonAt(9, true)) = Layout(File(tempRoot(), "data")).also { it.root.mkdirs(); f.populate(it) }
    private fun lists(l: Layout, ageDays: Long, now: Long) {
        val d = File(l.rootfs, "var/lib/apt/lists").also { it.mkdirs() }
        File(d, "deb.debian.org_debian_dists_trixie_InRelease").also { it.writeText("x"); it.setLastModified(now - ageDays * DAY) }
    }
    private class NoProcs : ProcessTable { override fun list() = emptyList<ProcInfo>(); override fun signal(pid: Int, signal: Int) {} }
    private fun checks(l: Layout, active: Boolean = false, now: Long = 1_000 * DAY, failFree: Long = 64L shl 20) =
        SafetyChecks.all(l, StateStore(l), ProcessRegistry(l), NoProcs(), 500, { active }, { now }, failFree)

    @Test fun aHealthyInstallReportsEverythingOk() {
        val l = layout(); lists(l, 1, 1_000 * DAY)
        val r = Doctor(checks(l)).run()
        assertTrue(r.results.all { it.status == Status.OK }, r.toText())
        assertEquals(setOf("stale-files", "orphan-processes", "storage", "layers", "runtime-layer", "tune"), r.results.map { it.name }.toSet())
    }

    @Test fun staleStateAndOrphansAreReported() {
        val l = layout(); lists(l, 1, 1_000 * DAY)
        val xdg = DesktopSessionDir.of(l); File(xdg, "wayland-0").writeText(""); File(xdg, "wayland-0.lock").writeText("")
        val r = Doctor(checks(l)).run().results.associateBy { it.name }
        assertEquals(Status.WARN, r.getValue("stale-files").status); assertTrue("wayland-0" in r.getValue("stale-files").detail)
        assertEquals(Status.OK, Doctor(checks(l, active = true)).run().results.first { it.name == "stale-files" }.status, "a live session's sockets are not stale")

        val proc = ProcInfo(900, 1, 1, listOf("libproot.so", "-r", l.rootfs.path))
        val t = object : ProcessTable { override fun list() = listOf(ProcInfo(500, 1, 1, listOf("app")), proc); override fun signal(pid: Int, signal: Int) {} }
        val orphan = SafetyChecks.orphans(ProcessRegistry(l), t, 500).run()
        assertEquals(Status.WARN, orphan.status); assertTrue("900" in orphan.detail)
    }

    @Test fun lowStorageFailsTheDoctorAndNamesTheConsequence() {
        val l = layout()
        val r = SafetyChecks.lowStorage(l, failBytes = Long.MAX_VALUE).run()
        assertEquals(Status.FAIL, r.status); assertTrue("refuse" in r.detail)
    }

    @Test fun layerHealthSeparatesBrokenFromMerelyUnfinished() {
        val l = layout()
        File(l.rootfs, ".androkern-extracted").delete()
        assertEquals(Status.FAIL, SafetyChecks.layers(l, StateStore(l)).run().status, "install recorded but rootfs marker gone")
        val half = layout(Fixtures.installInterrupted); File(half.downloads, "x.tar.gz.part").also { it.parentFile.mkdirs(); it.writeText("12345") }
        val h = SafetyChecks.layers(half, StateStore(half)).run()
        assertEquals(Status.WARN, h.status); assertTrue("did not finish" in h.detail && "partial download" in h.detail, h.detail)
        val restoring = layout(); File(restoring.root, "home.restoring").mkdirs()
        assertEquals(Status.WARN, SafetyChecks.layers(restoring, StateStore(restoring)).run().status)
    }

    // --- tune ------------------------------------------------------------------------------------------------------------

    @Test fun tuneAdvisesAptUpdateWhenListsAreMissingOrOld() {
        val now = 1_000 * DAY
        val l = layout()
        val none = Tune.advise(l, now).single { it.id == "apt-update" }
        assertEquals("sudo apt update", none.command); assertTrue("empty" in none.message)
        lists(l, 30, now)
        val old = Tune.advise(l, now).single { it.id == "apt-update" }
        assertTrue("30 days" in old.message, old.message)
        lists(l, 2, now)
        assertTrue(Tune.advise(l, now).none { it.id == "apt-update" })
    }

    @Test fun tunePackageManagerCompatibilityRange() {
        val now = 1_000 * DAY
        fun adviceFor(osRelease: String?): List<Tune.Advice> {
            val l = layout(); lists(l, 1, now)
            val f = File(l.rootfs, "etc/os-release"); if (osRelease == null) f.delete() else f.writeText(osRelease)
            return Tune.advise(l, now).filter { it.id == "pm-compat" }
        }
        assertTrue(adviceFor("ID=debian\nVERSION_ID=\"13\"\n").isEmpty())
        assertTrue(adviceFor("ID=debian\nVERSION_ID=\"12\"\n").isEmpty())
        assertTrue("Debian 11" in adviceFor("ID=debian\nVERSION_ID=\"11\"\n").single().message)
        assertTrue("Debian 14" in adviceFor("ID=debian\nVERSION_ID=\"14\"\n").single().message)
        assertTrue("ID=ubuntu" in adviceFor("ID=ubuntu\nVERSION_ID=\"24.04\"\n").single().message)
        assertEquals(1, adviceFor(null).size, "a missing os-release is reported, not a crash")
        assertEquals(mapOf("A" to "b c", "D" to "e"), Tune.parseOsRelease("# c\nA=\"b c\"\nD='e'\n"))
    }

    @Test fun tuneFindsAnInterruptedDpkgAndAMissingPackageDatabase() {
        val now = 1_000 * DAY; val l = layout(); lists(l, 1, now)
        File(l.rootfs, "var/lib/dpkg/updates").mkdirs(); File(l.rootfs, "var/lib/dpkg/updates/0001").writeText("")
        val a = Tune.advise(l, now).single { it.id == "dpkg-interrupted" }
        assertEquals("sudo dpkg --configure -a", a.command)
        File(l.rootfs, "var/lib/dpkg/status").delete()
        assertEquals(Status.FAIL, Tune.advise(l, now).single { it.id == "dpkg-db" }.severity)
        val text = Tune.render(Tune.advise(l, now)); assertTrue("fix: sudo dpkg --configure -a" in text)
        assertEquals("No tuning advice: the package manager looks healthy.", Tune.render(emptyList()))
    }

    @Test fun tuneHasNothingToSayBeforeTheGuestExists() {
        assertEquals(emptyList(), Tune.advise(layout(Fixtures.phase1), 1_000 * DAY))
    }

    private object DesktopSessionDir { fun of(l: Layout): File = dev.androkern.installer.guest.DesktopSession.prepareSocketDir(l) }
}
