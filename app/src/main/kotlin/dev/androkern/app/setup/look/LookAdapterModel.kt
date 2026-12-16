package dev.androkern.app.setup.look

import dev.androkern.installer.catalog.OptionRef
import dev.androkern.installer.look.LookError
import dev.androkern.installer.look.LookErrorKind
import dev.androkern.installer.look.LookProgress
import dev.androkern.installer.look.LookStage
import dev.androkern.installer.look.SizeQuote

/**
 * The pure translations between the engine's types (installer `look`) and the UI's ([FetchProgress], [FetchError], [Size], option ids).
 * Kept free of Android so they are host-tested; [LookEngineBackend] is the class that uses them.
 */
object LookAdapterModel {
    private const val MB = 1_000_000L

    fun stage(s: LookStage): FetchStage = when (s) {
        LookStage.RESOLVING -> FetchStage.RESOLVING
        LookStage.DOWNLOADING -> FetchStage.DOWNLOADING
        LookStage.VERIFYING -> FetchStage.VERIFYING
        LookStage.UNPACKING -> FetchStage.UNPACKING
        LookStage.INSTALLING -> FetchStage.INSTALLING
        LookStage.APPLYING -> FetchStage.APPLYING
        LookStage.CLEANING -> FetchStage.CLEANING
        LookStage.DONE -> FetchStage.DONE
    }

    fun progress(p: LookProgress) = FetchProgress(
        stage(p.stage), p.detail, p.bytesDone, p.bytesTotal, p.bytesPerSec, p.itemIndex, p.itemCount, p.packages,
    )

    private val SPACE = Regex("(\\d+) MB needed, (\\d+) MB free", RegexOption.IGNORE_CASE)

    /** The engine's error in the UI's terms. For NO_SPACE the numbers are read from the engine's own sentence ("about 387 MB needed, 150 MB free"). */
    fun error(e: LookError?, fallback: String = "That did not work."): FetchError {
        if (e == null) return FetchError(FetchErrorKind.OTHER, fallback)
        return when (e.kind) {
            LookErrorKind.NO_NETWORK -> FetchError(FetchErrorKind.NO_NETWORK, e.message, e.retryable)
            LookErrorKind.NO_SPACE -> SPACE.find(e.message)?.let { FetchError(FetchErrorKind.NO_SPACE, e.message, e.retryable, it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
                ?: FetchError(FetchErrorKind.NO_SPACE, e.message, e.retryable)
            LookErrorKind.CHECKSUM -> FetchError(FetchErrorKind.CHECKSUM, e.message, e.retryable)
            LookErrorKind.CANCELLED -> FetchError(FetchErrorKind.CANCELLED, e.message, e.retryable)
            LookErrorKind.PACKAGE_MANAGER, LookErrorKind.GUEST, LookErrorKind.REFUSED, LookErrorKind.OTHER ->
                FetchError(FetchErrorKind.OTHER, e.message.ifBlank { fallback }, e.retryable && e.kind != LookErrorKind.REFUSED)
        }
    }

    /** MB, rounded up, so a 0.2 MB download does not read as 0. */
    fun mb(bytes: Long): Int = if (bytes <= 0) 0 else ((bytes + MB - 1) / MB).toInt()

    /** The engine's quote as the UI's size; an option that is already installed costs nothing. */
    fun size(q: SizeQuote): Size = if (q.alreadyInstalled) Size.ZERO else Size(mb(q.downloadBytes), mb(q.installBytes))

    /**
     * "Cleaned up N MB": what was on disk for the fetch ([peakLeftoverBytes], sampled once the downloads were complete) minus what is
     * left after the engine cleaned ([afterBytes]). When the engine had nothing to measure, the bytes that were downloaded stand in.
     */
    fun cleanedMb(peakLeftoverBytes: Long, afterBytes: Long, downloadedBytes: Long): Int {
        val base = if (peakLeftoverBytes > 0) peakLeftoverBytes else downloadedBytes
        return mb((base - afterBytes).coerceAtLeast(0))
    }

    // ---------- ids ----------

    fun uiId(ref: OptionRef): String = "${ref.area}.${ref.id}"
    fun ref(uiId: String): OptionRef? {
        val area = uiId.substringBefore('.', ""); val key = uiId.substringAfter('.', "")
        return if (area.isEmpty() || key.isEmpty()) null else OptionRef(area, key)
    }
    fun refs(ids: Set<String>): Set<OptionRef> = ids.mapNotNull { ref(it) }.toSet()

    /** What an engine result's restart tokens say to the user (spec 10.1). Unknown tokens are shown as they are. */
    fun restartLabel(token: String): String = when (token) {
        "libadwaita" -> "the accent colour in GTK 4 apps"
        "gtk3-css" -> "touch sizes in themed apps"
        else -> token
    }
}
