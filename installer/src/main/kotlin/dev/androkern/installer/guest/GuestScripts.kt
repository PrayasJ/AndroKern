package dev.androkern.installer.guest

import dev.androkern.installer.catalog.ShellProfile

/**
 * Text of the scripts run inside the guest. Everything interpolated is validated first (usernames, package names,
 * plugin names, commits, destinations come from validated catalog entries), values are single-quoted, and
 * secrets (the password) are never part of a script: they arrive on stdin.
 */
object GuestScripts {
    private fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /**
     * `dpkg --configure -a`, `apt-get update`, then install [packages] without recommends. The first step finishes a package
     * installation that an earlier kill cut off: without it apt refuses ("dpkg was interrupted") and a resumed install or
     * repair can never succeed.
     */
    fun aptInstall(packages: List<String>, preseed: List<String> = emptyList()): String {
        require(packages.all { Regex("^[a-z0-9][a-z0-9+.-]*$").matches(it) }) { "bad package name" }
        require(preseed.all { Regex("^[a-z0-9][a-z0-9+.-]* [a-z0-9][a-z0-9/+._-]* (boolean|string|select) [A-Za-z0-9/+._-]+$").matches(it) }) { "bad debconf line" }
        // debconf answers go in first: a vendor package asks its questions while it is configured, and nobody can answer then.
        val seeds = preseed.joinToString("") { "echo '$it' | debconf-set-selections\n" }
        return "set -eu\nexport DEBIAN_FRONTEND=noninteractive\ndpkg --configure -a || true\n$seeds" +
            "apt-get update\napt-get install -y --no-install-recommends ${packages.joinToString(" ")}\napt-get clean\n"
    }

    /**
     * Hands [packages] back to apt's automatic set (except those that were manually installed before the add-on, listed in
     * [snapshot]) and removes whatever nothing depends on any more. Nothing is purged by name. Refuses when there is no snapshot.
     */
    fun releasePackages(packages: List<String>, snapshot: String): String {
        require(packages.all { Regex("^[a-z0-9][a-z0-9+.-]*$").matches(it) }) { "bad package name" }
        require(Regex("^[A-Za-z0-9/._-]+$").matches(snapshot)) { "bad snapshot path" }
        return "set -eu\nexport DEBIAN_FRONTEND=noninteractive\n" +
            "[ -f $snapshot ] || { echo 'no pre-install snapshot; refusing to guess what to remove' >&2; exit 1; }\n" +
            "for p in ${packages.joinToString(" ")}; do grep -qx \"\$p\" $snapshot || apt-mark auto \"\$p\" >/dev/null || true; done\n" +
            "apt-get autoremove --purge -y\napt-get clean\n"
    }

    /**
     * Creates the account, or finishes one that already exists. Reads the password from stdin (first line).
     * Home is a bind mount from outside the rootfs, so no -m. An existing account is added to `sudo` and given a
     * named sudoers rule: skipping `useradd` used to leave a leftover user outside sudoers, and then the setup
     * password was rejected.
     */
    fun createUser(username: String, shell: LoginShell, homeRoot: String = "/home", sudoersDir: String = "/etc/sudoers.d"): String {
        require(Accounts.validateUsername(username) == null) { "invalid username" }
        requireSudoersDir(sudoersDir)
        return """
            set -eu
            IFS= read -r PW
            ${accountLocks()}
            if ! id -u $username >/dev/null 2>&1; then
              useradd -M -d $homeRoot/$username -s ${shell.guestPath} -G sudo $username
            fi
            usermod -aG sudo $username
            printf '%s:%s\n' ${q(username)} "${'$'}PW" | chpasswd
            unset PW
            ${sudoAccess(username, sudoersDir)}
            mkdir -p $homeRoot/$username
            if [ -z "${'$'}(ls -A $homeRoot/$username)" ]; then cp -rT /etc/skel $homeRoot/$username; fi
            chown -R $username:$username $homeRoot/$username
            """.trimIndent() + "\n"
    }

    /**
     * Restores sudo for an account that is already installed. Does not change the password or the home directory.
     * Used when a newer app opens an existing Debian install.
     */
    fun repairAccount(username: String, sudoersDir: String = "/etc/sudoers.d"): String {
        require(Accounts.validateUsername(username) == null) { "invalid username" }
        requireSudoersDir(sudoersDir)
        return """
            set -eu
            ${accountLocks()}
            id -u $username >/dev/null
            usermod -aG sudo $username
            ${sudoAccess(username, sudoersDir)}
            """.trimIndent() + "\n"
    }

    /** Clears leftover account locks and restores sudo's setuid bit after packages are installed. */
    fun prepareSudo(sudoersDir: String = "/etc/sudoers.d"): String {
        requireSudoersDir(sudoersDir)
        return """
        set -eu
        ${accountLocks()}
        ${sudoFiles(sudoersDir)}
        """.trimIndent() + "\n"
    }

    private fun requireSudoersDir(dir: String) {
        require(Regex("^/[A-Za-z0-9._/-]+$").matches(dir) && ".." !in dir) { "bad sudoers directory" }
    }

    /**
     * proot `--link2symlink` can leave the account lock files in /etc behind after `useradd` or `chpasswd`. The next account change then
     * fails with "cannot lock /etc/group". These files are only locks: removing a leftover does not change accounts.
     */
    private fun accountLocks(): String =
        "rm -f /etc/passwd.lock /etc/shadow.lock /etc/group.lock /etc/gshadow.lock /etc/subuid.lock /etc/subgid.lock"

    private fun sudoFiles(sudoersDir: String): String = """
        if [ -e /usr/bin/sudo ]; then
          chown 0:0 /usr/bin/sudo 2>/dev/null || true
          chmod 4755 /usr/bin/sudo
        fi
        if [ -e /usr/bin/sudoedit ]; then chmod 4755 /usr/bin/sudoedit 2>/dev/null || true; fi
        if [ -e /etc/sudoers ]; then
          chown 0:0 /etc/sudoers 2>/dev/null || true
          chmod 440 /etc/sudoers
        fi
        mkdir -p $sudoersDir
        chmod 755 $sudoersDir
        if [ -e /usr/sbin/unix_chkpwd ]; then
          chown 0:42 /usr/sbin/unix_chkpwd 2>/dev/null || chown 0:0 /usr/sbin/unix_chkpwd 2>/dev/null || true
          chmod 2755 /usr/sbin/unix_chkpwd 2>/dev/null || true
        fi
        """.trimIndent()

    /**
     * Named sudoers rule plus membership in group `sudo`. The named rule still matches when proot's group lookup
     * does not, which is the "not in the sudoers file" failure. `!use_pty` keeps sudo usable without a real pty.
     */
    private fun sudoAccess(username: String, sudoersDir: String): String = """
        ${sudoFiles(sudoersDir)}
        umask 077
        printf '%s\n' 'Defaults !use_pty' '$username ALL=(ALL:ALL) ALL' > $sudoersDir/androkern
        chown 0:0 $sudoersDir/androkern 2>/dev/null || true
        chmod 440 $sudoersDir/androkern
        visudo -cf $sudoersDir/androkern
        case " ${'$'}(id -nG $username) " in *" sudo "*) ;; *) echo '$username is not in the sudo group' >&2; exit 1 ;; esac
        """.trimIndent()

    /**
     * Installs Oh My Zsh, plugins and Powerlevel10k for the invoking user, pinned to catalog commits and verified
     * after fetching. User dotfiles are never overwritten unless [overwriteExisting] (then they are backed up first).
     * Marker `~/.androkern/shell-setup.done` makes a rerun a no-op.
     */
    fun zshSetup(profile: ShellProfile, overwriteExisting: Boolean = false): String {
        require(profile.theme == null || Regex("^[A-Za-z0-9/_-]+$").matches(profile.theme)) { "bad theme" }
        require(profile.plugins.all { Regex("^[A-Za-z0-9_-]+$").matches(it) }) { "bad plugin" }
        val sb = StringBuilder("set -eu\nmkdir -p \"\$HOME/.androkern\"\n")
        if (!overwriteExisting) sb.append("[ -f \"\$HOME/.androkern/shell-setup.done\" ] && exit 0\n")
        for (c in profile.components) {
            val dest = "\"\$HOME/${c.dest}\""
            sb.append("""
                if [ ! -e $dest/.git ]; then
                  rm -rf $dest.tmp; mkdir -p $dest.tmp
                  git -C $dest.tmp init -q
                  git -C $dest.tmp remote add origin ${q(c.url)}
                  git -C $dest.tmp fetch -q --depth 1 origin ${c.commit}
                  git -C $dest.tmp checkout -q FETCH_HEAD
                  mkdir -p "$(dirname $dest)"; rm -rf $dest; mv $dest.tmp $dest
                fi
                [ "$(git -C $dest rev-parse HEAD)" = ${q(c.commit)} ] || { echo ${q("commit mismatch for ${c.name}")} >&2; exit 1; }

            """.trimIndent()).append('\n')
        }
        val plugins = profile.plugins.joinToString(" ")
        val zshrc = buildString {
            append("export ZSH=\"\$HOME/.oh-my-zsh\"\n")
            if (profile.theme != null) append("ZSH_THEME=\"${profile.theme}\"\n")
            // Without this, Powerlevel10k starts its wizard in every new shell until ~/.p10k.zsh exists. Run `p10k configure` any time.
            if (profile.theme?.startsWith("powerlevel10k") == true) append("POWERLEVEL9K_DISABLE_CONFIGURATION_WIZARD=true\n")
            append("plugins=($plugins)\n")
            append("fpath+=\"\$ZSH/custom/plugins/zsh-completions/src\"\n")
            append("source \"\$ZSH/oh-my-zsh.sh\"\n")
            append("[[ -f \"\$HOME/.p10k.zsh\" ]] && source \"\$HOME/.p10k.zsh\"\n")
        }
        sb.append("""
            if [ -e "${'$'}HOME/.zshrc" ]; then
              ${if (overwriteExisting) "cp -p \"\$HOME/.zshrc\" \"\$HOME/.zshrc.androkern-backup-\$(date +%s)\"; WRITE=1" else "WRITE=0"}
            else WRITE=1; fi
            if [ "${'$'}WRITE" = 1 ]; then
            cat > "${'$'}HOME/.zshrc" <<'ANDROKERN_ZSHRC'
            """.trimIndent()).append('\n').append(zshrc).append("ANDROKERN_ZSHRC\nfi\n")
        sb.append("touch \"\$HOME/.androkern/shell-setup.done\"\n")
        return sb.toString()
    }

    /** Command a terminal runs once after zsh setup to offer the Powerlevel10k wizard (skippable, re-runnable). */
    const val P10K_WIZARD = "zsh -ic 'p10k configure'"

    fun baseConfigFiles(): Map<String, String> = mapOf(
        "etc/resolv.conf" to "nameserver 1.1.1.1\nnameserver 8.8.8.8\n",
        "etc/apt/apt.conf.d/01-androkern-nosandbox" to "APT::Sandbox::User \"root\";\n",
    )
}
