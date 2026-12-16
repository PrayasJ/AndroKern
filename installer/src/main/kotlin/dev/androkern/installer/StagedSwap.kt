package dev.androkern.installer

import java.io.File

/**
 * Staging-then-swap, shared by the file backup restore ([HomeBackup]) and the device-to-device migration.
 *
 * Content is first built in a staging directory next to its target. Only when everything verified is it swapped in:
 * the current target is renamed to `<target>.before-restore` (never deleted, the user removes it later) and the staging
 * directory takes its place. [swapAll] does several targets all-or-nothing: if any step fails, the ones already done
 * are put back, so a failure leaves the device exactly as it was.
 */
class SwapStep(val staging: File, val target: File) {
    val previous: File get() = previousOf(target)
    companion object { fun previousOf(target: File) = File(target.parentFile, target.name + ".before-restore") }
}

class SwapException(message: String) : Exception(message)

class StagedSwap(private val rename: (File, File) -> Boolean = { a, b -> a.renameTo(b) }) {
    fun swap(step: SwapStep) = swapAll(listOf(step))

    fun swapAll(steps: List<SwapStep>) {
        // Old `.before-restore` copies are removed only after every step succeeded, so a rollback can restore them.
        val done = ArrayList<SwapStep>()
        val movedOldPrevious = ArrayList<Pair<File, File>>()
        try {
            for (s in steps) {
                if (s.previous.exists()) {
                    val parked = File(s.previous.parentFile, s.previous.name + ".old-${System.nanoTime()}")
                    if (!rename(s.previous, parked)) throw SwapException("Could not move the earlier ${s.previous.name} aside.")
                    movedOldPrevious += parked to s.previous
                }
                val hadTarget = s.target.exists()
                if (hadTarget && !rename(s.target, s.previous)) throw SwapException("Could not move the current ${s.target.name} aside.")
                if (!rename(s.staging, s.target)) {
                    if (hadTarget) rename(s.previous, s.target) // put it back
                    throw SwapException("Could not put the new ${s.target.name} in place; your current one was kept.")
                }
                done += s
            }
        } catch (e: Throwable) {
            for (s in done.asReversed()) {
                // Undo: the new content goes back to staging, the old one to its place. Best effort, never throws.
                runCatching {
                    rename(s.target, s.staging)
                    if (s.previous.exists()) rename(s.previous, s.target)
                }
            }
            for ((parked, original) in movedOldPrevious.asReversed()) runCatching { if (!original.exists()) rename(parked, original) }
            throw e
        }
        for ((parked, _) in movedOldPrevious) parked.deleteRecursively()
    }
}
