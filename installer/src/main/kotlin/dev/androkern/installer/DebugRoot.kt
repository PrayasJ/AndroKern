package dev.androkern.installer

/**
 * The debug-only `--es root <name>` intent extra (device tests install into a second data root). Pure so the rule is
 * tested: a release build (not debuggable) ignores the extra completely, and the name is one safe path segment.
 */
object DebugRoot {
    private val NAME = Regex("[A-Za-z0-9_-]{1,40}")

    fun resolve(debuggable: Boolean, extra: String?): String? = if (debuggable && extra != null && NAME.matches(extra)) extra else null
}
