package dev.androkern.installer.look

/** Guest scripts of the Look Studio (run as root through proot) and the parser for apt's output. Pure; unit tested. */
object LookScripts {
    private val PKG = Regex("^[a-z0-9][a-z0-9+.-]*$")
    const val STAGING = "/var/tmp/androkern-look"

    private fun check(packages: List<String>) { require(packages.isNotEmpty() && packages.all { PKG.matches(it) }) { "bad package name" } }

    private const val PRE = "set -eu\nexport DEBIAN_FRONTEND=noninteractive\n"

    /** Finishes an interrupted dpkg run, refreshes the lists, then only downloads (the output has one `Get:` line per package). */
    fun download(packages: List<String>): String {
        check(packages)
        return PRE + "dpkg --configure -a || true\napt-get update\napt-get install -y --no-install-recommends --download-only ${packages.joinToString(" ")}\n"
    }

    /** Installs from the archives the download step left (no network needed). */
    fun install(packages: List<String>): String {
        check(packages)
        return PRE + "apt-get install -y --no-install-recommends ${packages.joinToString(" ")}\n"
    }

    /** Dry run: what would be fetched and how much space it needs (`Need to get`, `After this operation`). */
    fun simulate(packages: List<String>): String {
        check(packages)
        return PRE + "apt-get -s install -y --no-install-recommends ${packages.joinToString(" ")}\n"
    }

    /** Untars a verified tarball from [STAGING] into a staging tree and moves its top-level entries into [guestDir]; prints the entry names. */
    fun unpack(fileName: String, guestDir: String, slug: String): String {
        require(Regex("^[A-Za-z0-9._-]+$").matches(fileName) && Regex("^[a-z0-9-]+$").matches(slug)) { "bad name" }
        require(guestDir in dev.androkern.installer.catalog.LookIds.DOWNLOAD_DIRS) { "bad destination" }
        return PRE + "S=$STAGING/unpack-$slug\nrm -rf \"\$S\"; mkdir -p \"\$S\" '$guestDir'\n" +
            "tar -xf '$STAGING/$fileName' -C \"\$S\" --no-same-owner\n" +
            "for e in \"\$S\"/*; do n=\$(basename \"\$e\"); rm -rf '$guestDir'/\"\$n\"; mv \"\$e\" '$guestDir'/\"\$n\"; echo \"entry:\$n\"; done\n" +
            "rm -rf \"\$S\" '$STAGING/$fileName'\n"
    }

    /** Removes the named top-level entries an option's download put into [guestDir] (names come from the state record, validated). */
    fun removeEntries(guestDir: String, names: List<String>): String {
        require(guestDir in dev.androkern.installer.catalog.LookIds.DOWNLOAD_DIRS) { "bad destination" }
        require(names.all { Regex("^[A-Za-z0-9][A-Za-z0-9._+-]*$").matches(it) }) { "bad entry name" }
        return PRE + names.joinToString("") { "rm -rf '$guestDir/$it'\n" }
    }
}

/** What the lines of `apt-get` tell the UI. */
sealed interface AptEvent {
    data class Fetch(val pkg: String, val bytes: Long) : AptEvent
    /** One package a simulation would install (`Inst name (version ...)`). */
    data class Inst(val pkg: String) : AptEvent
    data class Need(val bytes: Long) : AptEvent
    data class Disk(val bytes: Long) : AptEvent
    data class Unpack(val pkg: String) : AptEvent
    data class Setup(val pkg: String) : AptEvent
    data class Fetched(val bytes: Long, val bytesPerSec: Long) : AptEvent
    data class Error(val text: String) : AptEvent
}

object AptOutput {
    private val SIZE = "([0-9][0-9,.]*)\\s*(B|kB|MB|GB)"
    private val GET = Regex("^Get:\\d+ \\S+ \\S+ \\S+ (\\S+) \\S+ \\S+ \\[$SIZE]")
    private val NEED = Regex("^Need to get (?:$SIZE/)?$SIZE of archives")
    private val DISK = Regex("^After this operation, $SIZE of additional disk space will be used")
    private val FETCHED = Regex("^Fetched $SIZE in .*\\(($SIZE)/s\\)")
    private val UNPACK = Regex("^Unpacking (\\S+?)(?::\\S+)? \\(")
    private val INST = Regex("^Inst (\\S+?)(?::\\S+)? \\(")
    private val SETUP = Regex("^Setting up (\\S+?)(?::\\S+)? \\(")

    fun bytes(num: String, unit: String): Long {
        val n = num.replace(",", "").toDoubleOrNull() ?: return 0
        val f = when (unit) { "B" -> 1.0; "kB" -> 1000.0; "MB" -> 1_000_000.0; else -> 1_000_000_000.0 }
        return (n * f).toLong()
    }

    fun parse(line: String): AptEvent? {
        GET.find(line)?.let { return AptEvent.Fetch(it.groupValues[1], bytes(it.groupValues[2], it.groupValues[3])) }
        NEED.find(line)?.let { return AptEvent.Need(bytes(it.groupValues[3], it.groupValues[4])) }
        DISK.find(line)?.let { return AptEvent.Disk(bytes(it.groupValues[1], it.groupValues[2])) }
        FETCHED.find(line)?.let { return AptEvent.Fetched(bytes(it.groupValues[1], it.groupValues[2]), bytes(it.groupValues[4], it.groupValues[5])) }
        INST.find(line)?.let { return AptEvent.Inst(it.groupValues[1]) }
        UNPACK.find(line)?.let { return AptEvent.Unpack(it.groupValues[1]) }
        SETUP.find(line)?.let { return AptEvent.Setup(it.groupValues[1]) }
        if (line.startsWith("E: ")) return AptEvent.Error(line.removePrefix("E: "))
        return null
    }

    /** Maps a failed apt run to something the UI can say. */
    fun classify(output: String): LookError {
        val t = output.lowercase()
        return when {
            "no space left" in t || "you don't have enough free space" in t -> LookError(LookErrorKind.NO_SPACE, "The phone ran out of space. Free some storage and try again.", retryable = true)
            "could not resolve" in t || "temporary failure resolving" in t || "failed to fetch" in t || "connection timed out" in t || "network is unreachable" in t || "unable to connect" in t ->
                LookError(LookErrorKind.NO_NETWORK, "Could not reach the package servers. Check the connection and try again.", retryable = true)
            "unable to locate package" in t -> LookError(LookErrorKind.PACKAGE_MANAGER, "A package is not available for this system version.", retryable = false)
            else -> LookError(LookErrorKind.PACKAGE_MANAGER, "Installing failed: ${output.lines().lastOrNull { it.isNotBlank() }?.take(160) ?: "unknown error"}", retryable = true)
        }
    }
}
