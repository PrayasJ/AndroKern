package dev.androkern.installer.safety

import dev.androkern.installer.Layout
import dev.androkern.installer.StateStore
import dev.androkern.installer.exec.Command
import dev.androkern.installer.guest.DesktopSession
import dev.androkern.installer.guest.ProotConfig
import dev.androkern.installer.guest.Proot
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CrashRecoveryTest {
    private fun layout() = Layout(File(tempRoot(), "data")).also { it.root.mkdirs(); Fixtures.addonAt(9, true).populate(it) }

    // --- process table fake ---------------------------------------------------------------------------------------------

    private class FakeTable(procs: List<ProcInfo>, val diesOnTerm: Set<Int> = emptySet()) : ProcessTable {
        val live = procs.associateBy { it.pid }.toMutableMap()
        val signals = ArrayList<Pair<Int, Int>>()
        override fun list() = live.values.toList()
        override fun signal(pid: Int, signal: Int) {
            signals += pid to signal
            if (signal == 9 || (signal == 15 && pid in diesOnTerm)) live.remove(pid)
        }
    }

    private fun proot(l: Layout, pid: Int, ppid: Int, tail: String = "session") =
        ProcInfo(pid, ppid, pid * 10L, listOf("/data/app/lib/arm64/libproot.so", "-r", l.rootfs.path, "-b", "/dev", "/usr/bin/env", tail))
    private fun child(pid: Int, ppid: Int, name: String) = ProcInfo(pid, ppid, pid * 10L, listOf("/usr/bin/$name"))
    private val init = ProcInfo(1, 0, 1, listOf("init"))
    private val app = ProcInfo(500, 1, 5000, listOf("dev.androkern"))

    private fun sweeper(l: Layout, t: ProcessTable, me: Int = 500) = OrphanSweeper(ProcessRegistry(l), t, me)

    @Test fun orphanGuestTreeAfterAnAppKillIsFoundAndKilledWithItsDescendants() {
        val l = layout(); val reg = ProcessRegistry(l)
        val t = FakeTable(listOf(init, app, proot(l, 900, 1), child(901, 900, "labwc"), child(902, 901, "Xwayland"), child(903, 900, "pipewire"), child(40, 1, "unrelated")), diesOnTerm = setOf(900, 901, 903))
        reg.dir.mkdirs(); reg.pidFile("desktop").writeText("900\n")
        val found = sweeper(l, t).sweep(graceMs = 0, sleep = {}, now = { 0 })
        assertEquals(setOf(900, 901, 902, 903), found.map { it.pid }.toSet())
        assertEquals("desktop", found.first { it.pid == 900 }.registered)
        assertEquals(setOf(1, 500, 40), t.live.keys, "only our guest tree is gone")
        assertTrue(t.signals.any { it == 902 to 9 }, "a process that ignores SIGTERM gets SIGKILL")
        assertFalse(reg.pidFile("desktop").exists(), "the stale pid file is dropped")
    }

    @Test fun liveSessionsOfThisProcessAreNeverTouched() {
        val l = layout()
        val t = FakeTable(listOf(init, app, proot(l, 600, 500, "terminal"), child(601, 600, "zsh"), proot(l, 900, 1)))
        val found = sweeper(l, t).find()
        assertEquals(listOf(900), found.map { it.pid })
    }

    @Test fun otherInstallationsOtherAppsAndRecycledPidsAreNeverTouched() {
        val l = layout(); val reg = ProcessRegistry(l)
        val other = Layout(File(tempRoot(), "other-install"))
        val t = FakeTable(listOf(init, app, proot(other, 700, 1), child(701, 1, "chrome"), ProcInfo(702, 1, 1, listOf("/usr/bin/sleep", "100"))))
        reg.dir.mkdirs(); reg.pidFile("desktop").writeText("702\n")       // registered pid was recycled by an unrelated process
        assertTrue(sweeper(l, t).find().isEmpty())
        sweeper(l, t).sweep(0, {}, { 0 })
        assertTrue(t.signals.isEmpty(), "nothing was signalled: ${t.signals}")
        assertFalse(reg.pidFile("desktop").exists().and(false))
    }

    @Test fun neverSignalsInitTheAppItselfOrItsAncestors() {
        val l = layout()
        // pathological: even a process matching the marker that is our own ancestor/self/pid 1 must be skipped
        val me = ProcInfo(500, 400, 1, listOf("zygote", l.root.path))
        val parent = ProcInfo(400, 1, 1, listOf("zygote64", l.root.path))
        val initLike = ProcInfo(1, 0, 1, listOf("init", l.root.path))
        val t = FakeTable(listOf(initLike, parent, me))
        assertTrue(sweeper(l, t, me = 500).find().isEmpty())
    }

    @Test fun stoppingASessionKillsItsRegisteredTreeEvenThoughItsOurLiveChild() {
        val l = layout(); val reg = ProcessRegistry(l); reg.dir.mkdirs(); reg.pidFile("desktop").writeText("600\n")
        val t = FakeTable(listOf(init, app, proot(l, 600, 500), child(601, 600, "labwc"), proot(l, 610, 500, "terminal")), diesOnTerm = setOf(600, 601))
        sweeper(l, t).killRegistered(graceMs = 0, sleep = {}, now = { 0 })
        assertEquals(setOf(1, 500, 610), t.live.keys, "the desktop tree is gone, the terminal tab is not")
        assertTrue(reg.entries().isEmpty())
    }

    @Test fun procfsParsingHandlesCommNamesWithSpacesAndParentheses() {
        val proc = File(tempRoot(), "proc"); File(proc, "1234").mkdirs()
        File(proc, "1234/stat").writeText("1234 (we (ird) name) S 77 1 1 0 -1 4194304 1 0 0 0 0 0 0 0 20 0 1 0 987654 1 1 18446744073709551615 0 0 0 0 0 0 0 0 0 0 0 0 17 0 0 0 0 0 0\n")
        File(proc, "1234/cmdline").writeBytes("/lib/libproot.so\u0000-r\u0000/x\u0000".toByteArray())
        File(proc, "self").mkdirs(); File(proc, "abc").mkdirs()
        val p = ProcFsTable(proc, { _, _ -> }).list().single()
        assertEquals(ProcInfo(1234, 77, 987654, listOf("/lib/libproot.so", "-r", "/x")), p)
    }

    @Test fun theWrappedCommandRecordsItsOwnPidAndThenBecomesTheRealCommand() {
        val l = layout(); val reg = ProcessRegistry(l)
        val w = reg.wrap("desktop", Command(listOf("/bin/echo", "hello"), mapOf("A" to "b")))
        val argv = listOf("/bin/sh") + w.argv.drop(1)
        val p = ProcessBuilder(argv).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText().trim(); assertEquals(0, p.waitFor())
        assertEquals("hello", out)
        assertTrue(reg.entries().single().pid > 1); assertEquals("b", w.env["A"])
    }

    // --- stale files ---------------------------------------------------------------------------------------------------

    @Test fun staleSocketsLocksAndFifosFromAKilledSessionAreRemoved() {
        val l = layout(); val xdg = DesktopSession.prepareSocketDir(l)
        val sock = File(xdg, "wayland-0")
        ProcessBuilder("python3", "-I", "-c", "import socket; s=socket.socket(socket.AF_UNIX); s.bind('wayland-0')").directory(xdg).start().waitFor()   // a real socket file stays behind after the process exits
        assertTrue(sock.exists())
        File(xdg, "wayland-0.lock").writeText(""); File(xdg, "wayland-1").writeText("")
        ProcessBuilder("mkfifo", File(xdg, "androkern-audio.pcm").path).start().waitFor()
        File(xdg, "androkern-open.sock").writeText(""); File(xdg, "xwm-ready").writeText("")
        File(l.rootfs, "tmp/.X11-unix").mkdirs(); File(l.rootfs, "tmp/.X11-unix/X0").writeText(""); File(l.rootfs, "tmp/.X0-lock").writeText("1234")
        File(xdg, "dbus-keep").writeText("not ours to delete"); File(l.rootfs, "tmp/user-file").writeText("keep")
        val homeBefore = Fixtures.homeHash(l)

        val r = StaleCleanup.run(l)
        assertEquals(setOf("tmp/xdg/wayland-0", "tmp/xdg/wayland-0.lock", "tmp/xdg/wayland-1", "tmp/xdg/androkern-audio.pcm", "tmp/xdg/androkern-open.sock", "tmp/xdg/xwm-ready", "tmp/.X11-unix/X0", "tmp/.X0-lock"), r.removed.toSet())
        assertTrue(File(xdg, "dbus-keep").exists() && File(l.rootfs, "tmp/user-file").exists(), "unrelated files stay")
        assertTrue(StaleCleanup.find(l).isEmpty())
        assertEquals(homeBefore, Fixtures.homeHash(l))
        assertEquals(emptyList(), StaleCleanup.run(l).removed, "idempotent")
    }

    @Test fun aPlantedSymlinkIsRemovedAsALinkAndNeverFollowedAndADirectoryIsLeftAlone() {
        val l = layout(); val xdg = DesktopSession.prepareSocketDir(l)
        val victim = File(tempRoot(), "victim").also { it.mkdirs(); File(it, "precious").writeText("data") }
        Files.createSymbolicLink(File(xdg, "wayland-0").toPath(), victim.toPath())
        File(xdg, "wayland-1").mkdirs(); File(xdg, "wayland-1/inner").writeText("x")
        val r = StaleCleanup.run(l)
        assertTrue("tmp/xdg/wayland-0" in r.removed); assertTrue("tmp/xdg/wayland-1" in r.skipped)
        assertEquals("data", File(victim, "precious").readText())
        assertTrue(File(xdg, "wayland-1/inner").exists())
    }

    @Test fun cleanupOnAMissingRuntimeDirIsANoOp() {
        val l = Layout(File(tempRoot(), "empty")).also { it.ensure() }
        assertEquals(StaleCleanup.Report(emptyList(), emptyList()), StaleCleanup.run(l))
    }

    // --- restart policy -----------------------------------------------------------------------------------------------

    @Test fun backoffDoublesThenGivesUpAndAStableRunResetsTheCount() {
        val p = RestartPolicy(maxCrashes = 3, windowMs = 120_000, baseDelayMs = 1_000, maxDelayMs = 15_000, stableMs = 60_000)
        p.onStarted(0)
        assertEquals(RestartPolicy.Decision.Restart(1_000, 1), p.onUnexpectedExit(5_000)); p.onStarted(6_000)
        assertEquals(RestartPolicy.Decision.Restart(2_000, 2), p.onUnexpectedExit(10_000)); p.onStarted(12_000)
        assertEquals(RestartPolicy.Decision.Restart(4_000, 3), p.onUnexpectedExit(15_000)); p.onStarted(20_000)
        assertEquals(RestartPolicy.Decision.GiveUp(4), p.onUnexpectedExit(22_000))
        p.reset(); p.onStarted(100_000)
        assertEquals(RestartPolicy.Decision.Restart(1_000, 1), p.onUnexpectedExit(100_000 + 61_000), "ran a minute: not a loop")
        p.onStarted(200_000); p.onUnexpectedExit(200_100)
        assertEquals(RestartPolicy.Decision.Restart(1_000, 1), p.onUnexpectedExit(200_100 + 130_000), "old crashes fall out of the window")
    }

    @Test fun backoffIsCapped() {
        val p = RestartPolicy(maxCrashes = 20, windowMs = 10_000_000, baseDelayMs = 1_000, maxDelayMs = 15_000, stableMs = 10_000_000)
        var last = 0L
        for (i in 1..10) last = (p.onUnexpectedExit(i * 1000L) as RestartPolicy.Decision.Restart).delayMs
        assertEquals(15_000, last)
    }

    // --- terminal restore ---------------------------------------------------------------------------------------------

    @Test fun terminalSnapshotRoundTripsAndSurvivesDamage() {
        val l = layout(); val store = SessionSnapshotStore(l)
        val tabs = listOf(TabSnapshot("zsh 1", "/home/alice/projects"), TabSnapshot("tab\twith\ttabs", "/etc"), TabSnapshot("odd", "/home/alice/café テ"))
        store.save(tabs)
        val expected = tabs.map { if (it.title.contains('\t')) it.copy(title = "tabwithtabs") else it }   // control characters never survive in a title
        assertEquals(expected, store.load())
        File(l.state, "sessions.txt").appendText("garbage line without tab\n\u0000\u0000\n")
        assertEquals(expected, store.load(), "damaged lines are skipped")
        store.save(emptyList()); assertEquals(emptyList(), store.load()); assertFalse(File(l.state, "sessions.txt").exists())
    }

    @Test fun restoredDirectoriesAreValidatedAndFallBackToHome() {
        val l = layout()
        assertEquals(null, SessionSnapshot.cleanCwd("../etc")); assertEquals(null, SessionSnapshot.cleanCwd("/a/../b")); assertEquals(null, SessionSnapshot.cleanCwd("/a\nb"))
        assertEquals("/a/b", SessionSnapshot.cleanCwd("//a/./b/"))
        File(l.home, "alice/notes").mkdirs()
        assertEquals("/home/alice/notes", SessionSnapshot.resolveCwd(l, "alice", "/home/alice/notes"))
        assertEquals("/home/alice", SessionSnapshot.resolveCwd(l, "alice", "/home/alice/deleted-meanwhile"))
        assertEquals("/home/alice", SessionSnapshot.resolveCwd(l, "alice", "/../../etc"))
        assertEquals("/usr/bin", SessionSnapshot.resolveCwd(l, "alice", "/usr/bin"))
        assertEquals("/home/alice/notes", SessionSnapshot.toGuestPath(l, "alice", File(l.home, "alice/notes").path))
        assertEquals("/usr/lib", SessionSnapshot.toGuestPath(l, "alice", File(l.rootfs, "usr/lib").path))
        assertEquals(null, SessionSnapshot.toGuestPath(l, "alice", "/data/other"))
        assertEquals(SessionSnapshot.MAX_TABS, SessionSnapshot.decode(SessionSnapshot.encode(List(40) { TabSnapshot("t$it", "/") })).size)
    }

    @Test fun theShellsDirectoryIsFoundUnderTheTabsProotProcess() {
        val l = layout()
        val t = FakeTable(listOf(ProcInfo(600, 500, 1, listOf("libproot.so")), ProcInfo(601, 600, 2, listOf("/bin/su", "-l", "alice")),
            ProcInfo(602, 601, 3, listOf("-zsh")), ProcInfo(603, 602, 4, listOf("vim", "x")), ProcInfo(900, 1, 1, listOf("-zsh"))))
        val cwd = SessionSnapshot.shellCwd(l, "alice", t, 600) { pid -> if (pid == 602) File(l.home, "alice/projects").path else null }
        assertEquals("/home/alice/projects", cwd)
        assertEquals(null, SessionSnapshot.shellCwd(l, "alice", t, 600) { null })
        assertEquals(null, SessionSnapshot.shellCwd(l, "alice", t, 12345) { "/x" }, "an unrelated shell is never picked")
    }

    @Test fun theRestoredShellCommandQuotesTheDirectoryAndStartsALoginShell() {
        val l = layout(); val cfg = ProotConfig(File("/lib"), l)
        val c = Proot.loginShell(cfg, "alice", "/home/alice/it's here")
        val script = c.argv.last()
        assertTrue(script.startsWith("cd '/home/alice/it'\\''s here'"), script)
        assertTrue("exec \"\$SHELL\" -l" in script)
        assertEquals(Proot.loginShell(cfg, "alice").argv, Proot.loginShell(cfg, "alice", null).argv)
        assertFalse("-c" in Proot.loginShell(cfg, "alice").argv)
    }
}
