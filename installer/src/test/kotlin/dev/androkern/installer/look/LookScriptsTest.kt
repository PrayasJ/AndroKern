package dev.androkern.installer.look

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LookScriptsTest {
    @Test fun aptLinesBecomeEvents() {
        assertEquals(AptEvent.Fetch("fonts-inter", 4_508_000), AptOutput.parse("Get:3 http://deb.debian.org/debian trixie/main arm64 fonts-inter all 4.1+ds-1 [4,508 kB]"))
        assertEquals(AptEvent.Need(21_600_000), AptOutput.parse("Need to get 21.6 MB of archives."))
        assertEquals(AptEvent.Need(4_508_000), AptOutput.parse("Need to get 1,024 kB/4,508 kB of archives."), "a resumed download names the remainder first")
        assertEquals(AptEvent.Disk(182_000_000), AptOutput.parse("After this operation, 182 MB of additional disk space will be used."))
        assertEquals(AptEvent.Fetched(4_508_000, 2_254_000), AptOutput.parse("Fetched 4,508 kB in 2s (2,254 kB/s)"))
        assertEquals(AptEvent.Unpack("papirus-icon-theme"), AptOutput.parse("Unpacking papirus-icon-theme (20250501-1) ..."))
        assertEquals(AptEvent.Setup("papirus-icon-theme"), AptOutput.parse("Setting up papirus-icon-theme (20250501-1) ..."))
        assertEquals(AptEvent.Unpack("libfoo"), AptOutput.parse("Unpacking libfoo:arm64 (1.2-3) ..."))
        assertEquals(AptEvent.Inst("orchis-gtk-theme"), AptOutput.parse("Inst orchis-gtk-theme (2024-11-03+ds-1 Debian:13.1/stable [all])"))
        assertIs<AptEvent.Error>(AptOutput.parse("E: Unable to locate package nope"))
        assertNull(AptOutput.parse("Reading package lists..."))
    }

    @Test fun failuresAreExplainedInPlainLanguage() {
        assertEquals(LookErrorKind.NO_NETWORK, AptOutput.classify("Err:1 http://x\nE: Failed to fetch http://x  Temporary failure resolving 'deb.debian.org'").kind)
        assertEquals(LookErrorKind.NO_NETWORK, AptOutput.classify("Could not resolve 'deb.debian.org'").kind)
        assertEquals(LookErrorKind.NO_SPACE, AptOutput.classify("E: You don't have enough free space in /var/cache/apt/archives/.").kind)
        assertEquals(LookErrorKind.NO_SPACE, AptOutput.classify("dpkg: error: failed to write: No space left on device").kind)
        val e = AptOutput.classify("E: Unable to locate package x"); assertEquals(LookErrorKind.PACKAGE_MANAGER, e.kind); assertTrue(!e.retryable)
        val other = AptOutput.classify("something odd\nE: dpkg was interrupted"); assertTrue(other.retryable && "dpkg was interrupted" in other.message)
    }

    @Test fun scriptsRefuseWhatCouldBecomeShellSyntax() {
        for (bad in listOf("a b", "a;b", "\$(id)", "-o", "A", "")) assertFailsWith<IllegalArgumentException>(bad) { LookScripts.download(listOf(bad)) }
        assertFailsWith<IllegalArgumentException> { LookScripts.install(emptyList()) }
        assertFailsWith<IllegalArgumentException> { LookScripts.unpack("x.tar.xz", "/etc", "x") }
        assertFailsWith<IllegalArgumentException> { LookScripts.unpack("../x.tar.xz", "/usr/share/themes", "x") }
        assertFailsWith<IllegalArgumentException> { LookScripts.unpack("x.tar.xz", "/usr/share/themes", "X;rm") }
        assertFailsWith<IllegalArgumentException> { LookScripts.removeEntries("/usr/share/themes", listOf("../../etc")) }
        assertFailsWith<IllegalArgumentException> { LookScripts.removeEntries("/", listOf("x")) }
    }

    @Test fun theDownloadScriptOnlyDownloadsAndTheInstallScriptNeedsNoNetwork() {
        val d = LookScripts.download(listOf("a", "b-c")); val i = LookScripts.install(listOf("a", "b-c"))
        assertTrue("apt-get update" in d && "--download-only a b-c" in d && "dpkg --configure -a" in d)
        assertTrue("apt-get update" !in i && "--download-only" !in i && i.contains("--no-install-recommends a b-c"))
        assertTrue("apt-get -s install" in LookScripts.simulate(listOf("a")))
        val u = LookScripts.unpack("Nordic.tar.xz", "/usr/share/themes", "nordic")
        assertTrue("--no-same-owner" in u && u.contains("rm -rf \"\$S\" '${LookScripts.STAGING}/Nordic.tar.xz'"), u)
    }
}
