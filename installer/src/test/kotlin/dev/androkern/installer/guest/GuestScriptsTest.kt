package dev.androkern.installer.guest

import dev.androkern.installer.catalog.Catalog
import dev.androkern.installer.catalog.ShellProfile
import dev.androkern.installer.exec.Command
import dev.androkern.installer.exec.ProcessRunner
import dev.androkern.installer.tempRoot
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class GuestScriptsTest {
    private val catalogDir = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "catalog") }.first { it.isDirectory }
    private val catalog = Catalog { File(catalogDir, it).readText() }
    private val runner = ProcessRunner()

    private fun stubDir(files: Map<String, String>): File {
        val d = tempRoot(); for ((n, body) in files) File(d, n).apply { writeText("#!/bin/bash\n$body\n"); setExecutable(true) }; return d
    }

    private fun bash(script: String, env: Map<String, String>, stdin: String? = null) =
        runner.run(Command(listOf("/bin/bash", "-c", script), env), stdin, 30)

    @Test fun usernameAndPasswordValidation() {
        assertEquals(null, Accounts.validateUsername("alice_1"))
        for (bad in listOf("", "Alice", "1abc", "a b", "root", "a;b", "x".repeat(40), "../x", "nobody")) assertNotEquals(null, Accounts.validateUsername(bad), bad)
        assertEquals(null, Accounts.validatePassword("p@ss:word with spaces"))
        for (bad in listOf("", "a\nb", "a\u0000b", "x".repeat(200))) assertNotEquals(null, Accounts.validatePassword(bad))
    }

    @Test fun generatedScriptsAreSyntacticallyValidBash() {
        val scripts = listOf(
            GuestScripts.aptInstall(listOf("git", "curl")), GuestScripts.createUser("alice", LoginShell.ZSH),
            GuestScripts.prepareSudo(), GuestScripts.repairAccount("alice"),
            GuestScripts.zshSetup(catalog.zsh), GuestScripts.zshSetup(catalog.zsh, overwriteExisting = true),
        )
        for (s in scripts) { val r = runner.run(Command(listOf("/bin/bash", "-n", "-c", s)), null, 10); assertTrue(r.ok, r.output + "\n---\n" + s) }
    }

    @Test fun powerlevel10kWizardDoesNotNagInEveryShell() {
        assertTrue("POWERLEVEL9K_DISABLE_CONFIGURATION_WIZARD=true" in GuestScripts.zshSetup(catalog.zsh))
    }

    @Test fun injectionAttemptsAreRejectedBeforeAnyScriptIsBuilt() {
        assertFailsWith<IllegalArgumentException> { GuestScripts.createUser("a; rm -rf /", LoginShell.BASH) }
        assertFailsWith<IllegalArgumentException> { GuestScripts.aptInstall(listOf("git; reboot")) }
        assertFailsWith<IllegalArgumentException> { GuestScripts.zshSetup(ShellProfile("z", "Z", emptyList(), emptyList(), listOf("a b"), null)) }
        assertFailsWith<IllegalArgumentException> { GuestScripts.zshSetup(ShellProfile("z", "Z", emptyList(), emptyList(), emptyList(), "x\"; id; \"")) }
    }

    @Test fun passwordGoesToChpasswdOnStdinAndNeverIntoArgvOrTheScript() {
        val bin = stubDir(mapOf(
            "useradd" to "echo \"useradd \$*\" >> \"\$LOG\"",
            "usermod" to "echo \"usermod \$*\" >> \"\$LOG\"",
            "chpasswd" to "cat >> \"\$LOG.pw\"",
            "chown" to "echo \"chown \$*\" >> \"\$LOG\"",
            "chmod" to "true", "visudo" to "true", "cp" to "true",
            // The account does not exist until useradd has run (it logs itself), so `id -u` must fail first.
            "id" to "case \"\$*\" in *-nG*) echo 'alice sudo' ;; *) grep -q '^useradd' \"\$LOG\" 2>/dev/null ;; esac",
        ))
        val log = File(tempRoot(), "log"); val homeRoot = tempRoot().path; val sudoers = tempRoot().path
        val secret = "S3cr3t'\"\$x pass"
        val script = GuestScripts.createUser("alice", LoginShell.ZSH, homeRoot, sudoers)
        assertFalse(script.contains("S3cr3t"))
        val r = bash(script, mapOf("PATH" to "${bin.path}:/usr/bin:/bin", "LOG" to log.path), secret + "\n")
        assertTrue(r.ok, r.output)
        assertEquals("alice:$secret\n", File(log.path + ".pw").readText())
        val argvLog = log.readText()
        assertFalse(argvLog.contains("S3cr3t"), "password must not appear in any command line")
        assertTrue(argvLog.contains("useradd -M -d $homeRoot/alice -s /usr/bin/zsh -G sudo alice"), argvLog)
        assertTrue(argvLog.contains("usermod -aG sudo alice"), argvLog)
        assertTrue(File(homeRoot, "alice").isDirectory)
        assertTrue(script.contains("alice ALL=(ALL:ALL) ALL"))
        assertFalse(script.contains("S3cr3t"))
        assertTrue(File(sudoers, "androkern").readText().contains("alice ALL=(ALL:ALL) ALL"))
    }

    @Test fun anExistingAccountIsAddedToSudoWithoutCreatingItAgain() {
        val bin = stubDir(mapOf(
            "useradd" to "echo useradd >> \"\$LOG\"; exit 1",
            "usermod" to "echo \"usermod \$*\" >> \"\$LOG\"",
            "chpasswd" to "cat >/dev/null",
            "chown" to "true", "chmod" to "true", "visudo" to "true", "cp" to "true",
            "id" to "case \"\$*\" in *-nG*) echo 'alice sudo' ;; *) exit 0 ;; esac",
        ))
        val log = File(tempRoot(), "log"); val homeRoot = tempRoot().path
        val r = bash(GuestScripts.createUser("alice", LoginShell.BASH, homeRoot, tempRoot().path), mapOf("PATH" to "${bin.path}:/usr/bin:/bin", "LOG" to log.path), "pw\n")
        assertTrue(r.ok, r.output)
        assertFalse(log.readText().contains("useradd"), log.readText())
        assertTrue(log.readText().contains("usermod -aG sudo alice"), log.readText())
    }

    @Test fun repairAccountDoesNotReadOrRewriteThePassword() {
        val script = GuestScripts.repairAccount("alice")
        assertFalse(script.contains("chpasswd"))
        assertFalse(script.contains("read -r PW"))
        assertTrue(script.contains("usermod -aG sudo alice"))
        assertTrue(script.contains("/etc/group.lock"))
        assertFailsWith<IllegalArgumentException> { GuestScripts.repairAccount("a; reboot") }
    }

    private fun gitStub() = stubDir(mapOf("git" to """
        d=; [ "${'$'}1" = -C ] && { d=${'$'}2; shift 2; }
        case "${'$'}1" in
          init) mkdir -p "${'$'}d/.git" ;;
          fetch) echo "${'$'}{@: -1}" > "${'$'}d/.git/COMMIT" ;;
          rev-parse) cat "${'$'}d/.git/COMMIT" ;;
        esac"""))

    private fun runZsh(home: File, bin: File, overwrite: Boolean = false, profile: ShellProfile = catalog.zsh) =
        bash(GuestScripts.zshSetup(profile, overwrite), mapOf("HOME" to home.path, "PATH" to "${bin.path}:/usr/bin:/bin"))

    @Test fun zshSetupInstallsPinnedComponentsAndWritesZshrcOnce() {
        val home = tempRoot(); val bin = gitStub()
        val r = runZsh(home, bin); assertTrue(r.ok, r.output)
        for (c in catalog.zsh.components) assertEquals(c.commit, File(home, "${c.dest}/.git/COMMIT").readText().trim(), c.name)
        val rc = File(home, ".zshrc").readText()
        assertTrue(rc.contains("ZSH_THEME=\"powerlevel10k/powerlevel10k\"") && rc.contains("plugins=(git sudo z history-substring-search fzf"))
        assertTrue(rc.contains("source \"\$HOME/.p10k.zsh\""))
        assertTrue(File(home, ".androkern/shell-setup.done").exists())
        // user edits survive a rerun (marker) ...
        File(home, ".zshrc").writeText("# mine\n")
        assertTrue(runZsh(home, bin).ok); assertEquals("# mine\n", File(home, ".zshrc").readText())
    }

    @Test fun anExistingZshrcIsNeverOverwrittenUnlessAskedAndThenBackedUp() {
        val home = tempRoot(); val bin = gitStub()
        File(home, ".zshrc").writeText("# precious user config\n")
        assertTrue(runZsh(home, bin).ok)
        assertEquals("# precious user config\n", File(home, ".zshrc").readText())
        File(home, ".androkern/shell-setup.done").delete()
        assertTrue(runZsh(home, bin, overwrite = true).ok)
        assertTrue(File(home, ".zshrc").readText().contains("oh-my-zsh.sh"))
        val backup = home.listFiles()!!.single { it.name.startsWith(".zshrc.androkern-backup-") }
        assertEquals("# precious user config\n", backup.readText())
    }

    @Test fun aWrongCommitAbortsTheSetup() {
        val home = tempRoot()
        val badGit = stubDir(mapOf("git" to """
            d=; [ "${'$'}1" = -C ] && { d=${'$'}2; shift 2; }
            case "${'$'}1" in init) mkdir -p "${'$'}d/.git" ;; rev-parse) echo 0000000000000000000000000000000000000000 ;; esac"""))
        val r = runZsh(home, badGit)
        assertFalse(r.ok); assertTrue(r.output.contains("commit mismatch"), r.output)
        assertFalse(File(home, ".androkern/shell-setup.done").exists())
    }
}
