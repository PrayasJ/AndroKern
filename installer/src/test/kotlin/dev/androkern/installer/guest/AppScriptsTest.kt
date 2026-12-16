package dev.androkern.installer.guest

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Runs the guest scripts of the optional apps (runtime/session/androkern-app and androkern-apps-env) with bash on the host, against
 * a fake guest root (ANDROKERN_ROOT) holding stub programs that print their arguments. This proves the logic and that the sourced
 * env survives the session's `set -eu`; it does not prove that the real programs start under proot (docs/PHASE9-APPS.md).
 */
class AppScriptsTest {
    private val session = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "runtime/session") }.first { it.isDirectory }
    private val appScript get() = File(session, "androkern-app")
    private val envScript get() = File(session, "androkern-apps-env")
    private val wl = mapOf("WAYLAND_DISPLAY" to "wayland-0")

    private class Guest(val root: File, val home: File) {
        fun put(path: String, content: String, exec: Boolean = false): File = File(root, path).also { it.parentFile.mkdirs(); it.writeText(content); if (exec) it.setExecutable(true) }
        /** A program that prints its arguments in brackets, then whether Zed's emulated-GPU switch and the Wayland socket name reach it. */
        fun putHome(path: String, content: String): File = File(home, path).also { it.parentFile.mkdirs(); it.writeText(content) }
        fun stub(path: String) = put(path, STUB, exec = true)
        companion object {
            val STUB = """#!/bin/sh
printf 'ARGS:'; for a in "${'$'}@"; do printf ' [%s]' "${'$'}a"; done; printf '\n'
printf 'ZED_EMU=%s WL=%s\n' "${'$'}{ZED_ALLOW_EMULATED_GPU:-}" "${'$'}{WAYLAND_DISPLAY:-}"
"""
        }
    }

    private fun guest(): Guest {
        val scratch = File("build/tmp/script-tests").absoluteFile.also { it.mkdirs() }
        val d = Files.createTempDirectory(scratch.toPath(), "g").toFile()
        return Guest(File(d, "root").also { it.mkdirs() }, File(d, "home").also { it.mkdirs() })
    }

    private fun bash(g: Guest, script: String, env: Map<String, String> = emptyMap()): Pair<Int, String> {
        val pb = ProcessBuilder("bash", "-c", script).redirectErrorStream(true)
        pb.environment().apply {
            clear(); put("PATH", System.getenv("PATH") ?: "/usr/bin:/bin"); put("HOME", g.home.path); put("ANDROKERN_ROOT", g.root.path)
            putAll(env)
        }
        val p = pb.start()
        val out = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(60, TimeUnit.SECONDS))
        return p.exitValue() to out
    }

    /** A copy of androkern-app inside the fake guest, where the env script expects it. */
    private fun withLauncher(g: Guest) = g.put("opt/androkern/bin/androkern-app", appScript.readText(), exec = true)

    private fun run(g: Guest, args: String, env: Map<String, String> = emptyMap()) = bash(g, "'${appScript.path}' $args", env)

    // --- androkern-app ---------------------------------------------------------------------------------------------------------

    @Test fun chromeGetsTheProotWaylandAndSoftwareFlagsByDefault() {
        val g = guest(); g.stub("usr/bin/google-chrome-stable")
        val (code, out) = run(g, "chrome https://example.org", wl)
        assertEquals(0, code, out)
        for (f in listOf("--no-sandbox", "--disable-dev-shm-usage", "--password-store=basic", "--ozone-platform=wayland", "--enable-features=UseOzonePlatform", "--disable-gpu", "--no-first-run")) assertTrue("[$f]" in out, "$f missing: $out")
        assertTrue(out.trim().lines().first().endsWith("[https://example.org]"), "user arguments come last: $out")
    }

    @Test fun x11IsUsedWhenAskedForOrWhenThereIsNoWaylandSocket() {
        val g = guest(); g.stub("usr/bin/code")
        val none = run(g, "vscode").second
        assertTrue("[--ozone-platform=x11]" in none && "UseOzonePlatform" !in none, none)
        g.putHome(".config/androkern/vscode-x11", "")
        assertTrue("[--ozone-platform=x11]" in run(g, "vscode", wl).second)
    }

    @Test fun theGpuOptInNeedsTheStackAndTheFile() {
        val g = guest(); g.stub("usr/bin/cursor")
        val env = wl + ("ANDROKERN_GPU" to "turnip-zink")
        assertTrue("[--disable-gpu]" in run(g, "cursor", env).second, "software without the opt-in file")
        g.putHome(".config/androkern/apps-gpu", "")
        val on = run(g, "cursor", env).second
        assertTrue("[--use-angle=vulkan]" in on && "[--enable-features=UseOzonePlatform,Vulkan]" in on && "--disable-gpu" !in on, on)
        assertTrue("[--disable-gpu]" in run(g, "cursor", wl + ("ANDROKERN_GPU" to "llvmpipe")).second, "llvmpipe stays software even with the file")
    }

    @Test fun userFlagsAndTheSandboxOptInAreHonoured() {
        val g = guest(); g.stub("usr/bin/google-chrome-stable")
        g.putHome(".config/androkern/chrome-flags", "# comment\n--force-dark-mode\n\n--lang=de\n")
        g.putHome(".config/androkern/chrome-sandbox", "")
        val out = run(g, "chrome", wl).second
        assertTrue("[--force-dark-mode] [--lang=de]" in out && "--no-sandbox" !in out && "comment" !in out, out)
    }

    @Test fun zedGetsEmulatedGpuUnlessTheStackIsOptedInAndHasNoChromiumFlags() {
        val g = guest(); g.stub("opt/androkern-apps/zed/zed.app/bin/zed")
        val sw = run(g, "zed a.txt", wl).second
        assertTrue("ARGS: [a.txt]" in sw && "ZED_EMU=1 " in sw && "WL=wayland-0" in sw, sw)
        val gpuEnv = wl + ("ANDROKERN_GPU" to "turnip-zink")
        assertTrue("ZED_EMU=1 " in run(g, "zed", gpuEnv).second, "without the apps-gpu file Zed stays on the emulated device")
        g.putHome(".config/androkern/apps-gpu", "")
        assertTrue("ZED_EMU= " in run(g, "zed", gpuEnv).second, "the real GPU device is used when opted in")
        g.putHome(".config/androkern/zed-x11", "")
        assertTrue("WL=\n" in run(g, "zed", wl).second, "zed-x11 hides the Wayland socket from Zed")
    }

    @Test fun aMissingOrUnknownAppFailsClearly() {
        val g = guest()
        val (c1, o1) = run(g, "zed"); assertEquals(127, c1); assertTrue("not installed" in o1, o1)
        val (c2, o2) = run(g, "emacs"); assertEquals(2, c2); assertTrue("unknown app" in o2, o2)
    }

    // --- androkern-apps-env ----------------------------------------------------------------------------------------------------

    private val vendorChrome = "[Desktop Entry]\nName=Google Chrome\nExec=/usr/bin/google-chrome-stable %U\nTryExec=/usr/bin/google-chrome-stable\nIcon=google-chrome\n\n[Desktop Action new-window]\nExec=/usr/bin/google-chrome-stable\n"
    private val vendorCode = "[Desktop Entry]\nName=Visual Studio Code\nExec=/usr/share/code/code --new-window %F\nIcon=vscode\n"
    private val source get() = "set -eu; . '${envScript.path}'; echo PATH=\$PATH; echo BROWSER=\${BROWSER:-}"

    private fun installChromeAndCode(g: Guest) {
        withLauncher(g); g.stub("usr/bin/google-chrome-stable"); g.stub("usr/bin/code")
        g.put("usr/share/applications/google-chrome.desktop", vendorChrome); g.put("usr/share/applications/code.desktop", vendorCode)
    }

    private fun files(g: Guest) = g.home.walkTopDown().filter { it.isFile }.associate { it.path to it.readText() }

    @Test fun theEnvLinksMenuEntriesAndDefaultBrowserForInstalledAppsUnderSetEu() {
        val g = guest(); installChromeAndCode(g)
        val (code, out) = bash(g, source)
        assertEquals(0, code, out)
        val bin = File(g.home, ".local/share/androkern/bin")
        assertEquals(setOf("code", "google-chrome", "google-chrome-stable"), bin.list()!!.toSet())
        assertTrue("PATH=${bin.path}:" in out && "BROWSER=google-chrome-stable" in out, out)
        val chrome = File(g.home, ".local/share/applications/google-chrome.desktop").readText()
        assertTrue("Exec=${g.root}/opt/androkern/bin/androkern-app chrome %U" in chrome && "# androkern-managed" in chrome && "TryExec" !in chrome, chrome)
        assertTrue("Exec=${g.root}/opt/androkern/bin/androkern-app chrome\n" in chrome, "the action entry is rewritten too: $chrome")
        assertTrue("androkern-app vscode --new-window %F" in File(g.home, ".local/share/applications/code.desktop").readText())
        assertEquals("WebBrowser=google-chrome\n", File(g.home, ".config/xfce4/helpers.rc").readText())
        assertFalse(File(g.home, ".local/share/applications/cursor.desktop").exists())
        val before = files(g)
        assertEquals(0, bash(g, source).first)     // a second run changes nothing
        assertEquals(before, files(g))
    }

    @Test fun theShimWorksAsTheProgramNameAndAddsTheFlags() {
        val g = guest(); installChromeAndCode(g)
        val (_, out) = bash(g, "set -eu; . '${envScript.path}'; code --version", wl)
        assertTrue("[--no-sandbox]" in out && out.trim().lines().first().endsWith("[--version]"), out)
    }

    @Test fun removedAppsLoseTheirLinksAndManagedEntriesButUserFilesStay() {
        val g = guest(); installChromeAndCode(g)
        assertEquals(0, bash(g, source).first)
        File(g.root, "usr/bin/code").delete(); File(g.root, "usr/share/applications/code.desktop").delete()
        val mine = File(g.home, ".local/share/applications/cursor.desktop").also { it.parentFile.mkdirs(); it.writeText("[Desktop Entry]\nName=my own\n") }
        assertEquals(0, bash(g, source).first)
        assertFalse(File(g.home, ".local/share/androkern/bin/code").exists() || File(g.home, ".local/share/applications/code.desktop").exists())
        assertTrue(File(g.home, ".local/share/androkern/bin/google-chrome-stable").exists())
        assertEquals("[Desktop Entry]\nName=my own\n", mine.readText())
    }

    @Test fun withNoAppsInstalledTheEnvDoesNothing() {
        val g = guest(); withLauncher(g)
        val (code, out) = bash(g, source)
        assertEquals(0, code, out)
        assertTrue(File(g.home, ".local/share/androkern/bin").list()!!.isEmpty())
        assertFalse(File(g.home, ".config/xfce4/helpers.rc").exists())
    }

    @Test fun chromeAlongsideFirefoxDoesNotTakeOverTheDefaultBrowser() {
        val g = guest(); installChromeAndCode(g)
        g.put("usr/bin/firefox-esr", "#!/bin/sh\n", exec = true)
        val (code, out) = bash(g, source)
        assertEquals(0, code, out)
        assertFalse(File(g.home, ".config/xfce4/helpers.rc").exists(), "with Firefox installed the Chrome default is not set")
        assertTrue("BROWSER=\n" in out, out)
    }

    @Test fun aHelperRcLeftByTheFirefoxSetupMovesToChromeOnlyWhenFirefoxIsGone() {
        val g = guest(); installChromeAndCode(g)
        g.putHome(".config/xfce4/helpers.rc", "WebBrowser=firefox\n")
        assertEquals(0, bash(g, source).first)
        assertEquals("WebBrowser=google-chrome\n", File(g.home, ".config/xfce4/helpers.rc").readText())
        g.putHome(".config/xfce4/helpers.rc", "WebBrowser=epiphany\n")
        assertEquals(0, bash(g, source).first)
        assertEquals("WebBrowser=epiphany\n", File(g.home, ".config/xfce4/helpers.rc").readText(), "a choice of the user is never overwritten")
    }
}
