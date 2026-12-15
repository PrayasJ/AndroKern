package dev.androkern.installer.guest

enum class LoginShell(val guestPath: String) { ZSH("/usr/bin/zsh"), BASH("/bin/bash") }

/** Validation for the first-run account. Returns an error message for the UI, or null if fine. */
object Accounts {
    private val USER = Regex("^[a-z_][a-z0-9_-]{0,30}$")
    private val RESERVED = setOf(
        "root", "daemon", "bin", "sys", "sync", "games", "man", "lp", "mail", "news", "uucp", "proxy", "www-data", "backup", "list",
        "irc", "gnats", "nobody", "_apt", "messagebus", "sshd", "systemd-network", "systemd-resolve", "sudo", "adm", "shadow", "staff", "users",
    )

    fun validateUsername(name: String): String? = when {
        name.isEmpty() -> "Choose a username."
        !USER.matches(name) -> "Use lowercase letters, digits, '_' or '-', starting with a letter or '_' (max 31)."
        name in RESERVED -> "'$name' is reserved by the system."
        else -> null
    }

    /** The password is passed to `chpasswd` on stdin and never stored or logged by the app. */
    fun validatePassword(pw: String): String? = when {
        pw.isEmpty() -> "Choose a password."
        pw.length > 128 -> "The password is too long (max 128)."
        pw.any { it == '\n' || it == '\r' || it == '\u0000' } -> "The password may not contain line breaks."
        else -> null
    }

    /** A hint only; weak passwords are allowed because this is a local sandbox on the user's own device. */
    fun passwordHint(pw: String): String? = if (pw.length < 8) "Short passwords are easy to guess; sudo inside the guest uses this password." else null
}
