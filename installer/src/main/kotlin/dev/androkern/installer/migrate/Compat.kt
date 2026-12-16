package dev.androkern.installer.migrate

/** What each side tells the other in the handshake. [schema] is the data schema (MigrationRunner.supportedSchema). */
data class DeviceInfo(val name: String, val appVersion: String, val schema: Int, val arch: String, val debian: String) {
    init { require(name.length <= 64 && appVersion.length <= 32 && arch.length <= 32 && debian.length <= 32) { "device info too long" } }
}

object Protocol {
    /** Wire protocol version; bumped for incompatible framing changes. Both sides must speak the same one. */
    const val VERSION = 1
    /** The pairing code is valid for this long after it was shown. */
    const val CODE_TTL_MS = 120_000L
    const val MAX_WRONG_ATTEMPTS = 3
}

sealed interface Compat {
    /** [rootfsAllowed]: same CPU architecture, so the installed system can travel. [notes] are shown to the user. */
    data class Ok(val rootfsAllowed: Boolean, val notes: List<String>) : Compat
    data class Blocked(val code: Code, val message: String) : Compat
    enum class Code { PROTOCOL, UPDATE_RECEIVER }

    companion object {
        /**
         * Receiver must support the sender's data schema (it can migrate older data forward but cannot read newer data),
         * otherwise "update the app on the new device first". A system (rootfs) transfer needs the same CPU architecture.
         * A different Debian version only matters for the package list, which is reinstalled fresh and so works across versions.
         */
        fun decide(protocolSender: Int, protocolReceiver: Int, sender: DeviceInfo, receiver: DeviceInfo): Compat {
            if (protocolSender != protocolReceiver) return Blocked(Code.PROTOCOL, "The two devices run different transfer protocol versions. Update AndroKern on both.")
            if (receiver.schema < sender.schema) return Blocked(Code.UPDATE_RECEIVER, "Update AndroKern on ${receiver.name} first: it is older than the data on ${sender.name}.")
            val notes = ArrayList<String>()
            val same = sender.arch == receiver.arch
            if (!same) notes += "Different processor types (${sender.arch} and ${receiver.arch}): the installed system cannot move, but your files, settings and the package list can."
            if (sender.debian != receiver.debian) notes += "Debian ${sender.debian} on ${sender.name}, ${receiver.debian} on ${receiver.name}: the package list is reinstalled fresh."
            if (sender.schema < receiver.schema) notes += "The data from ${sender.name} is older and will be upgraded on ${receiver.name}."
            return Ok(same, notes)
        }
    }
}
