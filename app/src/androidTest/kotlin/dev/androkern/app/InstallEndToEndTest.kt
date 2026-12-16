package dev.androkern.app

import androidx.test.platform.app.InstrumentationRegistry
import dev.androkern.installer.*
import dev.androkern.installer.catalog.Catalog
import dev.androkern.installer.exec.ProcessRunner
import dev.androkern.installer.guest.LoginShell
import dev.androkern.installer.guest.Proot
import dev.androkern.installer.guest.ProotConfig
import dev.androkern.installer.net.Downloader
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/**
 * Real install (network, ~30 MB download, apt, git clones) in a scratch directory inside the app's private storage.
 * Slow, so opt-in: -Pandroid.testInstrumentationRunnerArguments.e2e=true  (add shell=bash for the bash path, keep=true to leave the install on the device for other tests).
 */
class InstallEndToEndTest {
    @Test fun fullInstallWorksUnderProot() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("opt-in: pass e2e=true", args.getString("e2e") == "true")
        val shell = if (args.getString("shell") == "bash") LoginShell.BASH else LoginShell.ZSH
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(ctx.filesDir, "e2e-${shell.name.lowercase()}").also { it.deleteRecursively(); it.mkdirs() }
        val layout = Layout(root).also { it.ensure() }
        val catalog = Catalog { ctx.assets.open("catalog/$it").bufferedReader().readText() }
        val store = StateStore(layout); store.update { it }
        val libDir = File(ctx.applicationInfo.nativeLibraryDir)
        val log = StringBuilder()
        val runner = InstallRunner(
            layout, store, Journal(File(layout.state, "journal.log")),
            InstallPlan(catalog.debian, catalog.zsh, catalog.bash, catalog.fonts), libDir, ProcessRunner(), Downloader(),
            object : InstallEvents {
                override fun stageStarted(stage: InstallStage) { android.util.Log.i("E2E", "stage ${stage.name}"); log.append("stage ${stage.name}\n") }
                override fun line(stage: InstallStage, text: String) { if (text.isNotBlank()) android.util.Log.i("E2E", text.take(200)) }
            },
        )
        val t0 = System.currentTimeMillis()
        runner.run(InstallRequest("alice", "correct horse 42".toCharArray(), shell))
        android.util.Log.i("E2E", "install took ${(System.currentTimeMillis() - t0) / 1000}s")
        assertEquals("done", store.load().get("install.base"))

        val cfg = ProotConfig(libDir, layout)
        fun asRoot(script: String) = ProcessRunner().run(Proot.asRoot(cfg, listOf("/bin/bash", "-c", script)), null, 120)
        fun asAlice(script: String) = ProcessRunner().run(Proot.asUser(cfg, "alice", script), null, 120)

        val id = asRoot("id alice; getent passwd alice; getent shadow alice | cut -d: -f2 | cut -c1-3")
        android.util.Log.i("E2E", id.output)
        assertTrue(id.output, id.ok && id.output.contains("sudo") && id.output.contains(shell.guestPath))
        assertTrue("password hashed: ${id.output}", id.output.contains("\$y\$") || id.output.contains("\$6\$"))
        val tools = asRoot("command -v ssh; command -v sudo; test -f /etc/sudoers.d/androkern && echo sudoers-ok")
        assertTrue(tools.output, tools.ok && tools.output.contains("/usr/bin/ssh") && tools.output.contains("sudoers-ok"))
        val sudoOk = asAlice("printf '%s\\n' 'correct horse 42' | sudo -S -p '' id")
        assertTrue(sudoOk.output, sudoOk.ok && sudoOk.output.contains("uid=0"))
        val sudoBad = asAlice("printf '%s\\n' wrong | sudo -S -p '' id")
        assertTrue(sudoBad.output, !sudoBad.ok)

        val whoami = asAlice("whoami; echo HOME=\$HOME; echo SHELL=\$SHELL; ls -d \$HOME")
        assertTrue(whoami.output, whoami.ok && whoami.output.contains("alice") && whoami.output.contains("HOME=/home/alice"))
        assertTrue("home lives outside rootfs", File(layout.home, "alice").isDirectory)

        if (shell == LoginShell.ZSH) {
            val z = asAlice("zsh -ic 'echo plugins=\$plugins; echo theme=\$ZSH_THEME; type z >/dev/null && echo z-ok; type fzf >/dev/null && echo fzf-ok' 2>&1")
            android.util.Log.i("E2E", z.output)
            assertTrue(z.output, z.output.contains("theme=powerlevel10k/powerlevel10k") && z.output.contains("fzf-ok"))
            for (c in catalog.zsh.components) assertTrue(c.name, File(layout.home, "alice/${c.dest}/.git").exists())
        }
        val net = asRoot("apt-get -s install htop | tail -2")
        assertTrue(net.output, net.ok)
        // keep=true leaves the install in place so TerminalSessionInstrumentedTest can use it.
        if (args.getString("keep") != "true") root.deleteRecursively()
    }
}
