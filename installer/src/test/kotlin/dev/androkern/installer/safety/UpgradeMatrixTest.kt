package dev.androkern.installer.safety

import dev.androkern.installer.AddonRunner
import dev.androkern.installer.AppState
import dev.androkern.installer.Journal
import dev.androkern.installer.Layout
import dev.androkern.installer.Migration
import dev.androkern.installer.MigrationRunner
import dev.androkern.installer.Migrations
import dev.androkern.installer.StateStore
import dev.androkern.installer.Status
import dev.androkern.installer.exec.Command
import dev.androkern.installer.exec.CommandResult
import dev.androkern.installer.exec.CommandRunner
import dev.androkern.installer.safety.Fixtures.USER
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Upgrade matrix: every data layout / state schema / add-on version the app has shipped (see [Fixtures]) is run through the
 * real startup path (StartupCore: downgrade guard, layout, crash counter, journal recovery, migrations, doctor) and the add-on
 * refresh path (syncFiles + repair), then checked for loss (home, rootfs, state keys), healthy doctor, idempotence.
 */
class UpgradeMatrixTest {
    private fun fresh(f: Fixtures.Fixture): Layout = Layout(File(tempRoot(), "data")).also { it.root.mkdirs(); f.populate(it) }

    private fun core(l: Layout, migrations: List<Migration> = Migrations.all, hook: (String) -> Unit = {}) =
        StartupCore(l, StateStore.forApp(l, migrations.maxOf { it.to }), Journal(l.journalFile), migrations, onMigrationPoint = hook)

    /** Records every command; creates nothing (the add-on only runs apt). */
    private class Apt : CommandRunner {
        val scripts = ArrayList<String>()
        override fun run(cmd: Command, stdin: String?, timeoutSec: Long, onLine: (String) -> Unit): CommandResult { scripts += cmd.argv.last(); return CommandResult(0, "", false) }
    }

    @Test fun fixtureSetCoversEveryEraAndAddonVersion() {
        val names = Fixtures.all().map { it.name }
        for (v in 1..14) assertTrue("addon-v$v" in names, "add-on version $v missing")
        assertEquals(names.size, names.toSet().size)
        assertEquals(14, Fixtures.catalog.guiXfce.version, "a new add-on version needs a new fixture row (update Fixtures.filesAt / packageSince)")
    }

    @Test fun everyFixtureStartsUpToTheCurrentSchemaWithNothingLost() {
        for (fx in Fixtures.all()) {
            val l = fresh(fx)
            val homeBefore = Fixtures.homeHash(l)
            val rootfsBefore = Fixtures.treeHash(l.rootfs, skip = { it.startsWith("tmp") })
            val stateBefore = Fixtures.stableState(l)
            val markerBefore = File(l.rootfs, ".androkern-extracted").exists()

            val out = core(l).run()
            assertIs<StartupCore.Outcome.Ready>(out, "${fx.name}: $out")
            assertTrue(out.report.healthy, "${fx.name}: doctor FAIL\n${out.report.toText()}")

            assertEquals(Migrations.CURRENT_SCHEMA, StateStore(l).load().schema, fx.name)
            assertEquals(homeBefore, Fixtures.homeHash(l), "${fx.name}: home changed")
            assertEquals(rootfsBefore, Fixtures.treeHash(l.rootfs, skip = { it.startsWith("tmp") }), "${fx.name}: rootfs changed")
            assertEquals(markerBefore, File(l.rootfs, ".androkern-extracted").exists(), fx.name)
            val after = Fixtures.stableState(l)
            for ((k, v) in stateBefore) assertEquals(v, after[k], "${fx.name}: state key $k lost or changed")
        }
    }

    @Test fun runningStartupTwiceChangesNothingFurther() {
        for (fx in Fixtures.all()) {
            val l = fresh(fx)
            core(l).run(); core(l).markHealthy()
            val state1 = StateStore(l).load(); val tree1 = Fixtures.treeHash(l.root, skip = { it.startsWith("state/") || it.startsWith("tmp") })
            core(l).run(); core(l).markHealthy()
            assertEquals(state1, StateStore(l).load(), "${fx.name}: state differs after the second run")
            assertEquals(tree1, Fixtures.treeHash(l.root, skip = { it.startsWith("state/") || it.startsWith("tmp") }), "${fx.name}: tree differs after the second run")
        }
    }

    @Test fun anOldSchemaZeroFixtureGetsABackupOfItsStateBeforeTheMigration() {
        val l = fresh(Fixtures.schema0WithKeys)
        val before = l.stateFile.readText()
        core(l).run()
        val backups = l.backups.listFiles()!!.filter { it.name.startsWith("state-schema0-") }
        assertEquals(1, backups.size)
        assertTrue(backups[0].readText().contains("ui.theme=dark"))
        assertTrue(before.contains("ui.theme=dark"))
    }

    // --- add-on versions 1..14: scripts refreshed, missing packages repaired, nothing else touched -----------------------

    @Test fun everyAddonVersionUpgradesToCurrentThroughSyncAndRepair() {
        val cat = Fixtures.catalog
        for (fx in Fixtures.all().filter { it.name.startsWith("addon-v") }) {
            val l = fresh(fx)
            core(l).run()
            val homeBefore = Fixtures.homeHash(l)
            val apt = Apt()
            fun addon() = AddonRunner(l, StateStore.forApp(l), Journal(l.journalFile), cat.guiXfce, emptySet(), File("/lib"), apt, freeBytes = { 10L shl 30 }, apps = cat.apps)

            assertTrue(addon().isInstalled, fx.name)
            addon().repair()          // what the app does when the catalog asks for more than the recorded install has

            val s = StateStore(l).load()
            assertEquals("done", s.get("addon.gui-xfce"), fx.name)
            assertEquals("14", s.get("component.gui-xfce"), fx.name)
            assertEquals(addon().effectivePackages().sorted().joinToString(","), s.get("component.gui-xfce.packages"), "${fx.name}: package record not refreshed")
            // an install that never chose still means Firefox; one that chose keeps exactly its choice
            val expectedApps = if (fx.name.contains("apps-chrome-vscode")) setOf("chrome", "vscode") else setOf("firefox")
            assertEquals(expectedApps, addon().selectedApps(), fx.name)
            for (other in cat.apps.filter { it.id !in expectedApps }) for (p in other.packages) assertFalse(p in addon().effectivePackages(), "${fx.name}: unselected ${other.id} must not be part of the add-on ($p)")
            for (f in cat.guiXfce.files) assertEquals(f.content, File(l.rootfs, f.dest.removePrefix("/")).readText(), "${fx.name}: ${f.dest} not refreshed")
            assertEquals(homeBefore, Fixtures.homeHash(l), "${fx.name}: home changed by the add-on refresh")
            assertTrue(File(l.rootfs, "var/lib/androkern/gui-xfce.manual-before").isFile, "${fx.name}: removal snapshot must survive")
            assertTrue(File(l.rootfs, ".androkern-extracted").exists())
            // unknown keys written by other features / newer builds survive
            assertEquals("kept\nwith=odd\\chars", s.get("future.unknown-key"), fx.name)
            // the Look Studio's choices are none of the add-on runner's business: refresh and repair keep them and its option files exactly as they were
            if ("look" in fx.name) {
                if (fx.name.contains("look-done")) {
                    assertEquals("1", s.get("look.done"), fx.name); assertEquals("gtk:orchis,icons:papirus", s.get("look.installed"), fx.name); assertEquals("orchis", s.get("look.gtk"), fx.name)
                    assertEquals("# old copy of the option conf\nid=orchis\n", File(l.rootfs, "opt/androkern/share/looks/gtk/orchis.conf").readText(), "${fx.name}: add-on refresh must not touch the option data")
                } else assertEquals("1", s.get("look.skipped"), fx.name)
                assertTrue(apt.scripts.none { "papirus" in it || "orchis" in it }, "${fx.name}: repair must never install look packages")
            }

            val firstRunCommands = apt.scripts.size
            addon().repair(); addon().syncFiles()     // idempotent: the second round runs no package manager
            assertEquals(firstRunCommands, apt.scripts.size, "${fx.name}: second repair ran apt again")
            assertFalse(addon().needsRepair(), fx.name)
        }
    }

    @Test fun repairInstallsOnlyThePackagesTheOldVersionDidNotHave() {
        val cat = Fixtures.catalog
        val l = fresh(Fixtures.addonAt(5, recordsPackages = true)); core(l).run()
        val apt = Apt()
        AddonRunner(l, StateStore.forApp(l), Journal(l.journalFile), cat.guiXfce, emptySet(), File("/lib"), apt, freeBytes = { 10L shl 30 }, apps = cat.apps).repair()
        val script = apt.scripts.single()
        val install = script.lines().first { it.startsWith("apt-get install") }
        for (p in listOf("firefox-esr", "socat")) assertTrue(" $p" in install, "$p must be installed")
        assertFalse(" xfce4 " in "$install ", "already installed packages are not reinstalled")
        assertTrue("dpkg --configure -a" in script, "a dpkg run cut off earlier must be finished first")
    }

    // --- future migrations: the harness itself runs generically over any migration list ------------------------------

    /** Realistic future migrations (rename a key, move a directory, add defaults), idempotent as the contract requires. */
    private val future = Migrations.all + listOf(
        Migration(2, "split-account-key") { _, v -> v["account.name"] = v["account.user"] ?: return@Migration },
        Migration(3, "move-fonts-dir") { l, _ ->
            val old = File(l.root, "fonts"); val new = File(l.root, "assets-fonts")
            if (old.isDirectory && !new.exists()) old.renameTo(new)
        },
        Migration(4, "default-scale") { _, v -> v.putIfAbsent("desktop.scale", "auto") },
    )

    @Test fun futureMigrationsRunFromEveryFixtureKeepingEverything() {
        for (fx in Fixtures.all()) {
            val l = fresh(fx); File(l.root, "fonts").mkdirs(); File(l.root, "fonts/Meslo.ttf").writeText("font")
            val homeBefore = Fixtures.homeHash(l); val stateBefore = Fixtures.stableState(l)
            val out = core(l, future).run()
            assertIs<StartupCore.Outcome.Ready>(out, fx.name)
            val s = StateStore(l).load()
            assertEquals(4, s.schema, fx.name)
            assertEquals(homeBefore, Fixtures.homeHash(l), fx.name)
            for ((k, v) in stateBefore) assertEquals(v, s.get(k), "${fx.name}: $k")
            assertEquals("font", File(l.root, "assets-fonts/Meslo.ttf").readText(), fx.name)
            stateBefore["account.user"]?.let { assertEquals(it, s.get("account.name"), fx.name) }
            assertNotNull(s.get("desktop.scale"), fx.name)
            val again = Fixtures.stableState(l); core(l, future).run(); assertEquals(again, Fixtures.stableState(l), "${fx.name}: not idempotent")
        }
    }

    @Test fun stateBackupsKeepTheNewestWhenSchemaNumbersGoToTwoDigits() {
        // Bug found by this suite: retention sorted backup NAMES as text, so "schema9-..." outranked "schema10-..." and the
        // newest backups were the ones deleted.
        val l = Layout(File(tempRoot(), "d")).also { it.ensure() }
        var t = 1_000L
        val migs = (1..14).map { n -> Migration(n, "m$n") { _, v -> v["k$n"] = "1" } }
        for (n in 1..13) {
            val store = StateStore(l)
            store.save(AppState(n - 1, store.load().values))
            val m = migs.filter { it.to <= n }
            MigrationRunner(l, store, Journal(l.journalFile), m, clock = { t++ }).run()
        }
        val names = l.backups.listFiles()!!.map { it.name }
        assertEquals(10, names.size)
        assertEquals((3..12).toSet(), names.map { it.removePrefix("state-schema").substringBefore('-').toInt() }.toSet(), "the 10 NEWEST backups must be kept: $names")
    }

    @Test fun anAddonFixtureIsHealthyForTheDoctorToo() {
        val l = fresh(Fixtures.addonAt(9, true))
        val out = assertIs<StartupCore.Outcome.Ready>(core(l).run())
        assertTrue(out.report.results.none { it.status == Status.FAIL }, out.report.toText())
    }
}
