package dev.androkern.installer.safety

import dev.androkern.installer.Layout
import dev.androkern.installer.StateStore
import dev.androkern.installer.catalog.OptionRef
import dev.androkern.installer.look.LookEnv
import dev.androkern.installer.look.LookStatus
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Kill-at-every-step injection for the Look Studio (same method as [KillInjectionTest]): the data directory is frozen at every guest command and every
 * download step of an install, a commit and a removal; a restarted app finds that copy. After [dev.androkern.installer.look.LookEngine.recover] nothing
 * of fetching may be left (apt archives, staging, finished tarballs; a partial download only while its retry is still wanted), the journal has no open
 * look operation, the committed selection is untouched, and doing the same thing again ends exactly where an uninterrupted run ends.
 */
class LookKillInjectionTest {
    private fun env(l: Layout = Layout(File(tempRoot(), "data")).also { it.ensure() }) = LookEnv(l)

    private fun lookState(l: Layout) = StateStore(l).load().values.filterKeys { it.startsWith("look.") && it != "look.data" && it != "look.wanted" }
    private fun themes(l: Layout) = File(l.rootfs, "usr/share/themes").list()?.sorted().orEmpty()

    private fun assertClean(name: String, e: LookEnv) {
        assertTrue(e.journal.incomplete().none { it.opId.startsWith("look-") }, "$name: look operation still open")
        val left = e.leftovers().filter { !it.endsWith(".part") }
        assertEquals(emptyList(), left, "$name: leftovers of fetching")
        if (e.state.get("look.wanted") == null) assertEquals(emptyList(), e.leftovers(), "$name: a partial download without a wanted retry")
        assertTrue(!File(e.layout.rootfs, "var/tmp/androkern-look").exists() || File(e.layout.rootfs, "var/tmp/androkern-look").list().isNullOrEmpty(), "$name: staging")
    }

    @Test fun killedAnywhereDuringAPackageInstallRecoversCleanAndTheRetryConverges() {
        val base = env(); base.engine().select("icons", "papirus")
        val live = env(); val snaps = ArrayList<Pair<String, Layout>>()
        live.guest.before = { p -> snaps += p to Fixtures.snapshotOf(live.layout) }
        live.engine().select("icons", "papirus")
        assertTrue(snaps.map { it.first }.containsAll(listOf("apt-simulate", "apt-download", "apt-install")), snaps.map { it.first }.toString())
        for ((p, snap) in snaps) {
            val e = env(snap)
            val eng = e.engine()
            val rec = eng.recover()
            assertClean("killed at $p", e)
            assertTrue(eng.selection().options["icons"] == null, "killed at $p: the committed selection is untouched")
            // doing it again ends where an uninterrupted run ends
            val r = eng.select("icons", "papirus")
            assertTrue(r.ok, "killed at $p: ${r.message}")
            assertClean("retry after $p", e)
            assertEquals(lookState(base.layout), lookState(e.layout), "killed at $p: state differs from an uninterrupted run")
            assertTrue(rec.cleanedBytes >= 0)
        }
    }

    @Test fun killedAnywhereDuringAPinnedDownloadRecoversCleanAndResumes() {
        val base = env(); base.guest.markInstalled("xz-utils"); base.engine().select("gtk", "nordic")
        val live = env(); live.guest.markInstalled("xz-utils"); val snaps = ArrayList<Pair<String, Layout>>()
        live.guest.before = { p -> snaps += p to Fixtures.snapshotOf(live.layout) }
        live.downloader.before = { p -> snaps += p to Fixtures.snapshotOf(live.layout) }
        live.engine().select("gtk", "nordic")
        assertTrue(snaps.map { it.first }.containsAll(listOf("download", "download-mid", "download-done", "unpack")), snaps.map { it.first }.toString())
        for ((p, snap) in snaps) {
            val e = env(snap); e.guest.markInstalled("xz-utils")
            val eng = e.engine()
            val rec = eng.recover()
            assertClean("killed at $p", e)
            // the wanted install may keep its partial download for a resume; nothing else stays
            if (p == "download-mid") assertTrue(rec.pendingRetry == OptionRef("gtk", "nordic"), "killed at $p: the UI is told a retry is possible")
            val r = eng.select("gtk", "nordic")
            assertTrue(r.ok, "killed at $p: ${r.message}")
            assertClean("retry after $p", e)
            assertEquals(lookState(base.layout), lookState(e.layout), "killed at $p")
            assertEquals(themes(base.layout), themes(e.layout), "killed at $p: unpacked trees differ")
        }
    }

    private fun previewed(e: LookEnv): dev.androkern.installer.look.LookRunner {
        val eng = e.engine(); eng.select("icons", "papirus"); eng.select("icons", "elementary"); eng.select("gtk", "nord"); return eng
    }

    @Test fun killedWhileCommittingAndRemovingAPreviewOnlyOptionIsFinishedByCommittingAgain() {
        val base = env(); previewed(base).commit()
        val live = env(); val eng = previewed(live)
        val snaps = ArrayList<Pair<String, Layout>>()
        live.guest.before = { p -> if (p == "release" || p.startsWith("user:")) snaps += p to Fixtures.snapshotOf(live.layout) }
        eng.commit()
        assertTrue(snaps.any { it.first == "release" } && snaps.any { it.first.startsWith("user:apply") }, snaps.map { it.first }.toString())
        for ((p, snap) in snaps) {
            val e = env(snap); val again = e.engine()
            again.recover()
            assertClean("killed at $p", e)
            again.commit()
            assertEquals(lookState(base.layout), lookState(e.layout), "killed at $p: state differs from an uninterrupted commit")
            assertEquals(LookStatus.Done, again.status(), p)
            assertClean("after commit following $p", e)
        }
    }

    @Test fun killedWhilePreviewingNothingIsPersistedAndTheUnusedInstallIsOffered() {
        val live = env(); val snaps = ArrayList<Pair<String, Layout>>()
        live.guest.before = { p -> if (p.startsWith("user:")) snaps += p to Fixtures.snapshotOf(live.layout) }
        val eng = live.engine(); eng.select("icons", "papirus"); eng.select("gtk", "nord")
        assertTrue(snaps.size >= 2)
        for ((p, snap) in snaps) {
            val e = env(snap); val again = e.engine()
            val rec = again.recover()
            assertEquals(LookStatus.NotConfigured, again.status(), "killed at $p")
            assertTrue(again.selection().options.isEmpty(), "killed at $p: the preview is gone, the committed look (defaults) stays")
            assertEquals(listOf(OptionRef("icons", "papirus")), rec.previewLeft, "killed at $p: the install made for previewing is offered for removal")
            val r = again.revert()          // the user leaves the studio
            assertEquals(listOf(OptionRef("icons", "papirus")), r.removed, "killed at $p")
            assertTrue(e.guest.released.contains("papirus-icon-theme"))
            assertClean("after revert at $p", e)
        }
    }
}
