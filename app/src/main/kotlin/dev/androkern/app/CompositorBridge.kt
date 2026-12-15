package dev.androkern.app

/** JNI entry points of libandrokern_compositor.so. Phase 1: version only; the compositor API arrives in Phase 3. */
object CompositorBridge {
    @Volatile private var loaded: Boolean? = null

    fun load(): Boolean {
        loaded?.let { return it }
        val ok = try { System.loadLibrary("androkern_compositor"); true } catch (_: UnsatisfiedLinkError) { false }
        loaded = ok
        return ok
    }

    @JvmStatic external fun nativeVersion(): String
}
