package dev.androkern.app

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.w3c.dom.Element

/** Guards the attack surface declared in the manifest (docs/SECURITY.md): a new exported component or permission fails here. */
class ManifestSecurityTest {
    private val ns = "http://schemas.android.com/apk/res/android"
    private val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))

    private fun elements(tag: String) = (0 until doc.getElementsByTagName(tag).length).map { doc.getElementsByTagName(tag).item(it) as Element }
    private fun Element.attr(n: String): String? = getAttributeNS(ns, n).takeIf { it.isNotEmpty() }

    @Test fun onlyTheLauncherActivityAndTheProtectedProvidersAreExported() {
        val exported = (elements("activity") + elements("service") + elements("receiver") + elements("provider"))
            .filter { it.attr("exported") == "true" }.map { it.attr("name")!! }.sorted()
        assertEquals(listOf(".MainActivity", ".files.GuestDocumentsProvider", "rikka.shizuku.ShizukuProvider"), exported)
        assertTrue(elements("receiver").isEmpty(), "no broadcast receivers expected")
    }

    @Test fun theDocumentsProviderIsGuardedByManageDocuments() {
        val p = elements("provider").single { it.attr("name") == ".files.GuestDocumentsProvider" }
        assertEquals("android.permission.MANAGE_DOCUMENTS", p.attr("permission"))
    }

    /** Shizuku hands its binder to the app through this exported provider; only the system-level permission lets a caller in. */
    @Test fun theShizukuProviderIsGuardedBySystemPermission() {
        val p = elements("provider").single { it.attr("name") == "rikka.shizuku.ShizukuProvider" }
        assertEquals("android.permission.INTERACT_ACROSS_USERS_FULL", p.attr("permission"))
    }

    @Test fun everyComponentWithAFilterIsExplicitlyExported() {
        for (c in elements("activity") + elements("service") + elements("provider"))
            assertTrue(c.attr("exported") != null, "${c.attr("name")} must declare android:exported")
    }

    @Test fun permissionsStayTheKnownSet() {
        val perms = elements("uses-permission").map { it.attr("name")!!.removePrefix("android.permission.") }.toSet()
        assertEquals(
            setOf(
                "INTERNET", "ACCESS_NETWORK_STATE", "ACCESS_WIFI_STATE", "WAKE_LOCK",
                "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_SPECIAL_USE", "FOREGROUND_SERVICE_DATA_SYNC",
                "POST_NOTIFICATIONS", "MANAGE_EXTERNAL_STORAGE",
            ),
            perms,
        )
    }

    @Test fun backupCleartextAndDebugFlagsAreLockedDown() {
        val app = elements("application").single()
        assertEquals("false", app.attr("allowBackup"))
        assertEquals("false", app.attr("usesCleartextTraffic"))
        assertNull(app.attr("debuggable"), "debuggable comes from the build type only")
        assertTrue(app.attr("dataExtractionRules") != null && app.attr("networkSecurityConfig") != null)
    }
}
