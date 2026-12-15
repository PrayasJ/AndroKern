package dev.androkern.installer

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MigrationsTest {
    private fun env() = newLayout().let { l -> Triple(l, StateStore(l), Journal(l.journalFile)) }

    private val v1 = Migration(1, "one") { _, v -> v["a"] = "1" }
    private val v2 = Migration(2, "two") { _, v -> v["b"] = "2" }
    private val v3 = Migration(3, "three") { _, v -> v["c"] = "3" }

    @Test fun freshInstallRunsAllMigrations() {
        val (l, s, j) = env()
        val r = MigrationRunner(l, s, j, listOf(v1, v2, v3)).run()
        assertTrue(r is MigrationRunner.Result.Migrated)
        val st = s.load()
        assertEquals(3, st.schema)
        assertEquals(listOf("1", "2", "3"), listOf("a", "b", "c").map { st.get(it) })
        assertTrue(j.incomplete().isEmpty())
    }

    @Test fun upToDateDoesNothing() {
        val (l, s, j) = env()
        MigrationRunner(l, s, j, listOf(v1)).run()
        assertEquals(MigrationRunner.Result.UpToDate, MigrationRunner(l, s, j, listOf(v1)).run())
    }

    @Test fun upgradeFromOlderStateKeepsDataAndCreatesBackup() {
        val (l, s, j) = env()
        s.save(AppState(1).with("a", "1").with("user.setting", "keep"))
        val r = MigrationRunner(l, s, j, listOf(v1, v2)).run() as MigrationRunner.Result.Migrated
        assertEquals(1, r.from); assertEquals(2, r.to)
        assertNotNull(r.backup); assertTrue(r.backup!!.readText().contains("user.setting=keep"))
        assertEquals("keep", s.load().get("user.setting"))
        assertEquals("2", s.load().get("b"))
    }

    @Test fun downgradeIsRefusedAndStateUntouched() {
        val (l, s, j) = env()
        s.save(AppState(5).with("x", "y"))
        val before = l.stateFile.readText()
        val e = assertFailsWith<DowngradeRefusedException> { MigrationRunner(l, s, j, listOf(v1, v2)).run() }
        assertEquals(5, e.stored); assertEquals(2, e.supported)
        assertEquals(before, l.stateFile.readText())
    }

    @Test fun failingMigrationLeavesLastGoodSchemaAndIsResumable() {
        val (l, s, j) = env()
        var fail = true
        val flaky = Migration(3, "flaky") { _, v -> if (fail) error("disk full"); v["c"] = "3" }
        assertFailsWith<MigrationFailedException> { MigrationRunner(l, s, j, listOf(v1, v2, flaky)).run() }
        assertEquals(2, s.load().schema, "steps before the failure stay applied")
        assertTrue(j.incomplete().isEmpty(), "failed operation is journaled as aborted")
        fail = false
        MigrationRunner(l, s, j, listOf(v1, v2, flaky)).run()
        assertEquals(3, s.load().schema)
    }

    @Test fun migrationsAreIdempotentWhenRerunAfterACrashBeforeSave() {
        val (l, s, j) = env()
        var runs = 0
        val m = Migration(1, "counting") { _, v -> runs++; v["n"] = "set" }
        // crash after run but before the schema was saved is equivalent to running it again on the old state
        m.run(l, LinkedHashMap()); m.run(l, LinkedHashMap())
        MigrationRunner(l, s, j, listOf(m)).run()
        assertEquals("set", s.load().get("n"))
    }

    @Test fun realMigrationsCreateTheLayout() {
        val root = tempRoot()
        val l = Layout(root)
        MigrationRunner(l, StateStore(l), Journal(l.journalFile)).run()
        for (d in listOf("runtime", "rootfs", "home", "state", "tmp")) assertTrue(File(root, d).isDirectory, d)
    }

    @Test fun backupsAreCapped() {
        val (l, s, j) = env()
        var t = 1000L
        repeat(15) { i ->
            s.save(AppState(i))
            MigrationRunner(l, s, j, listOf(Migration(i + 1, "m$i") { _, _ -> }), clock = { t++ }).run()
        }
        assertTrue(l.backups.listFiles()!!.size <= 10)
    }
}
