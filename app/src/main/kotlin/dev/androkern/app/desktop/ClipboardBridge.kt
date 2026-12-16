package dev.androkern.app.desktop

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle

/**
 * Pure rules of the clipboard bridge (host-tested): the size cap and loop prevention.
 *
 * One last-seen value serves both directions: text that equals it is not a change (so what we wrote to Android is not
 * sent back to the guest, and what the guest sent is not re-read from Android on the next focus).
 * Nothing here logs or persists clipboard contents.
 */
class ClipboardPolicy(private val maxBytes: Int = MAX_BYTES) {
    private var last: String? = null

    /** Android's clipboard now holds [text]. Returns the text to send to the guest, or null to ignore it. */
    fun fromAndroid(text: String?): String? {
        if (text.isNullOrEmpty() || tooBig(text) || text == last) return null
        last = text
        return text
    }

    /** The guest copied [text]. True when it should be written to Android's clipboard. */
    fun fromGuest(text: String): Boolean {
        if (text.isEmpty() || tooBig(text) || text == last) return false
        last = text
        return true
    }

    private fun tooBig(text: String): Boolean {
        // A UTF-16 char is at most 3 UTF-8 bytes: only measure exactly when it could matter.
        if (text.length > maxBytes) return true
        if (text.length * 3 <= maxBytes) return false
        return text.toByteArray(Charsets.UTF_8).size > maxBytes
    }

    companion object { const val MAX_BYTES = 1 shl 20 }
}

/** What the bridge needs from Android's clipboard. */
interface ClipboardPort {
    /** The plain text of the current primary clip, or null (empty, or not text). Only called while the desktop has focus. */
    fun readText(): String?
    fun writeText(text: String, sensitive: Boolean)
    /** Starts/stops delivering Android clipboard changes to [onChange]. */
    fun listen(onChange: (() -> Unit)?)
}

/** Where text goes in the compositor. */
fun interface ClipboardSink { fun setAndroidText(text: String) }

/**
 * Connects Android's clipboard to the guest desktop (text only).
 *
 * Privacy: Android's clipboard is read only when the desktop's window gains focus and, while it keeps focus, when the
 * system reports a change. It is never polled and never read in the background (Android 10+ forbids that anyway). Text
 * copied in the guest is written to Android; it is marked sensitive (hidden from clipboard previews) when the guest
 * source said it holds a secret. Over the size cap, text is dropped, not truncated.
 */
class ClipboardBridge(
    private val port: ClipboardPort,
    private val sink: ClipboardSink,
    private val policy: ClipboardPolicy = ClipboardPolicy(),
    private val runOnMain: (() -> Unit) -> Unit = { r -> Handler(Looper.getMainLooper()).post(r) },
) {
    @Volatile private var focused = false

    /** The desktop window gained or lost focus. */
    fun onFocus(hasFocus: Boolean) {
        focused = hasFocus
        if (hasFocus) {
            port.listen { if (focused) pull() }
            pull()
        } else {
            port.listen(null)
        }
    }

    /** Text copied in the guest (called on the compositor thread). */
    fun onGuestText(text: String, sensitive: Boolean) = runOnMain {
        if (policy.fromGuest(text)) port.writeText(text, sensitive)
    }

    fun stop() {
        focused = false
        port.listen(null)
    }

    private fun pull() {
        policy.fromAndroid(port.readText())?.let { sink.setAndroidText(it) }
    }
}

/** The real [ClipboardManager]. */
class AndroidClipboardPort(context: Context) : ClipboardPort {
    private val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private var listener: ClipboardManager.OnPrimaryClipChangedListener? = null

    override fun readText(): String? = try {
        if (!cm.hasPrimaryClip() || cm.primaryClipDescription?.hasMimeType("text/*") != true) null
        else cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
    } catch (_: RuntimeException) { null } // SecurityException when the system denies the read

    override fun writeText(text: String, sensitive: Boolean) {
        val clip = ClipData.newPlainText("AndroKern", text)
        if (sensitive) clip.description.extras = PersistableBundle().apply { putBoolean(EXTRA_IS_SENSITIVE, true) }
        try { cm.setPrimaryClip(clip) } catch (_: RuntimeException) {}
    }

    override fun listen(onChange: (() -> Unit)?) {
        listener?.let { cm.removePrimaryClipChangedListener(it) }
        listener = onChange?.let { f -> ClipboardManager.OnPrimaryClipChangedListener { f() }.also { cm.addPrimaryClipChangedListener(it) } }
    }

    private companion object {
        /** `ClipDescription.EXTRA_IS_SENSITIVE` (API 33, the minimum SDK). */
        const val EXTRA_IS_SENSITIVE = ClipDescription.EXTRA_IS_SENSITIVE
    }
}
