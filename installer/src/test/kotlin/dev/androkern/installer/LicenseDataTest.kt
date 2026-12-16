// SPDX-License-Identifier: GPL-3.0-or-later
package dev.androkern.installer

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LicenseDataTest {
    @Test fun parsesTheSections() {
        val d = LicenseData.parse("# c\n[components]\nA\t1\tMIT\tme\tG1\nB\t2\tApache-2.0\t\tG2\n[source-offer]\nhello\n[texts]\n=== MIT\nline1\nline2\n=== Apache-2.0\ntext\n")
        assertEquals(listOf("A", "B"), d.entries.map { it.name }); assertEquals(listOf("G1", "G2"), d.groups)
        assertEquals("hello", d.sourceOffer); assertEquals("line1\nline2", d.texts["MIT"]); assertEquals("text", d.texts["Apache-2.0"])
    }

    @Test fun theGeneratedAssetIsCompleteAndEveryListedLicenseHasAText() {
        val f = File("../app/src/main/assets/open_source_licenses.txt")
        val d = LicenseData.parse(f.readText())
        for (must in listOf("PRoot (termux/proot)", "talloc", "Mesa (Turnip, Zink, libgallium)", "libxkbcommon", "Smithay", "Termux terminal-emulator and terminal-view", "Inter", "JetBrains Mono")) assertTrue(d.entries.any { it.name == must }, must)
        assertTrue(d.entries.size > 150 && d.sourceOffer.contains("PRoot"))
        // every license id that appears in a plain (single id) entry has its text, except the ones we only reference by id
        val ids = d.entries.map { it.license }.filter { Regex("[A-Za-z0-9.\\-]+").matches(it) }.toSet()
        for (id in ids) assertTrue(id in d.texts || id in setOf("Unicode-3.0", "CC0-1.0"), "no text for $id")
        assertTrue(d.texts.getValue("GPL-3.0-or-later").contains("GNU GENERAL PUBLIC LICENSE"))
    }
}
