package dev.androkern.installer.files

import dev.androkern.installer.Check
import dev.androkern.installer.CheckResult
import dev.androkern.installer.Status
import java.io.File

/** Doctor checks for the Android file access; the app passes the Android facts in (pure, so unit tested). */
object FilesChecks {
    fun checks(sharedDir: () -> File?, allFilesGranted: () -> Boolean, allFilesWanted: () -> Boolean): List<Check> = listOf(
        Check {
            val d = sharedDir()
            when {
                d == null -> CheckResult("shared-folder", Status.WARN, "no app storage folder on this device")
                !d.isDirectory -> CheckResult("shared-folder", Status.WARN, "not created yet (made when a session starts)")
                !d.canWrite() -> CheckResult("shared-folder", Status.WARN, "not writable")
                else -> CheckResult("shared-folder", Status.OK, "~/${SharedStorage.SHARED_NAME} ready")
            }
        },
        Check {
            val granted = allFilesGranted()
            when {
                granted -> CheckResult("all-files-access", Status.OK, "granted (~/${SharedStorage.ALL_FILES_NAME} shows all of shared storage)")
                allFilesWanted() -> CheckResult("all-files-access", Status.WARN, "was turned on but Android no longer allows it; grant it again in Settings > Files")
                else -> CheckResult("all-files-access", Status.OK, "off (optional)")
            }
        },
    )
}
