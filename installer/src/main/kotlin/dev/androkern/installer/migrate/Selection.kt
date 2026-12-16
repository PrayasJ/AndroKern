package dev.androkern.installer.migrate

/** What can be brought. Sensitive items are separate ([Sensitive]) and always off by default. */
enum class Item(val title: String) {
    HOME("Home folder"),
    DOTFILES("Shell and dotfiles only"),
    SYSTEM_FULL("The installed system (with packages)"),
    PACKAGE_LIST("Package list only"),
    ADDON_SETTINGS("Desktop add-on settings"),
    APP_SETTINGS("App settings and layout"),
}

enum class Sensitive(val title: String, val warning: String, val paths: List<String>) {
    SSH("SSH keys", "Anyone with these can log in to your servers as you.", listOf(".ssh")),
    GPG("GPG keys", "Private keys that sign and decrypt for you.", listOf(".gnupg")),
    BROWSER("Browser profiles", "Cookies and saved logins of your browsers.", listOf(".mozilla", ".config/chromium", ".config/google-chrome", ".config/BraveSoftware", ".config/epiphany")),
    PASSWORDS("Saved passwords and tokens", "Password stores and access tokens of command line tools.",
        listOf(".password-store", ".netrc", ".git-credentials", ".config/gh", ".aws", ".docker/config.json", ".local/share/keyrings", ".config/rclone", ".kube/config")),
}

/**
 * The user's pick. [homeExcludes] are folders left out of [Item.HOME], relative to `home/` (for example `alice/Downloads`).
 * Invariants checked by [validate]: the system and the package list are alternatives, and the system needs the same architecture.
 */
data class Selection(
    val items: Set<Item>,
    val homeExcludes: Set<String> = emptySet(),
    val sensitive: Set<Sensitive> = emptySet(),
) {
    fun validate(compat: Compat.Ok): String? {
        if (items.isEmpty() && sensitive.isEmpty()) return "Nothing is selected."
        if (Item.SYSTEM_FULL in items && Item.PACKAGE_LIST in items) return "Choose either the whole system or only the package list."
        if (Item.SYSTEM_FULL in items && !compat.rootfsAllowed) return "The installed system can only move between devices with the same processor type."
        if (homeExcludes.any { !SafeRel.ok(it) }) return "A folder name is not valid."
        return null
    }

    fun encode(): String = "items=${items.joinToString(",") { it.name }};sens=${sensitive.joinToString(",") { it.name }};ex=${homeExcludes.joinToString("|")}"

    companion object {
        /** Everything the user normally wants: files, dotfiles and settings; no system, nothing sensitive. */
        fun default() = Selection(setOf(Item.HOME, Item.DOTFILES, Item.APP_SETTINGS, Item.ADDON_SETTINGS, Item.PACKAGE_LIST))

        fun decode(s: String): Selection {
            val m = s.split(';').associate { it.substringBefore('=') to it.substringAfter('=', "") }
            fun <T> names(v: String?, f: (String) -> T): Set<T> = v.orEmpty().split(',').filter { it.isNotEmpty() }.map(f).toSet()
            return Selection(
                names(m["items"]) { Item.valueOf(it) },
                m["ex"].orEmpty().split('|').filter { it.isNotEmpty() }.toSet(),
                names(m["sens"]) { Sensitive.valueOf(it) },
            )
        }
    }
}

/** Relative path checks shared by the planner and the extractor. */
object SafeRel {
    fun ok(p: String): Boolean {
        if (p.isEmpty() || p.length > 4096 || p.startsWith("/") || p.contains('\u0000') || p.contains('\\')) return false
        return p.split('/').none { it.isEmpty() || it == "." || it == ".." }
    }
    fun under(path: String, prefix: String): Boolean = path == prefix || path.startsWith("$prefix/")
}

object Dotfiles {
    /** Top-level names in a user's home that count as "shell and dotfiles": zsh, Oh My Zsh, Powerlevel10k config, git, editor basics. */
    val names = setOf(
        ".zshrc", ".zprofile", ".zshenv", ".zlogin", ".zlogout", ".zsh_history", ".zcompdump", ".oh-my-zsh", ".p10k.zsh", ".powerlevel10k",
        ".bashrc", ".bash_profile", ".bash_logout", ".bash_aliases", ".profile", ".inputrc", ".gitconfig", ".gitignore_global", ".vimrc", ".vim", ".tmux.conf", ".nanorc",
    )
    fun isDotfile(relUnderUser: String): Boolean = names.any { SafeRel.under(relUnderUser, it) }
}
