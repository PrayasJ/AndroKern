package dev.androkern.installer.guest

import dev.androkern.installer.catalog.LookCatalog
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Runs `runtime/session/androkern-look` with bash on the host against a fake guest (ANDROKERN_ROOT): the real option data synced from the catalog,
 * stub `sassc`, `gsettings`, `xfconf-query` and `xfce4-panel` that log what they are asked. It proves the contract (idempotence, marker blocks, user
 * edits, preview/commit, refusal of bad input, what is live); that the real tools behave the same on a device is in docs/LOOK-STUDIO-SPEC.md 10.5.
 */
class LookScriptTest {
    private val script = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "runtime/session/androkern-look") }.first { it.isFile }
    private val catalogDir = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "catalog") }.first { it.isDirectory }
    private val cat = LookCatalog.parse { File(catalogDir, it).readText() }

    private inner class G {
        val dir: File = Files.createTempDirectory(File("build/tmp").absoluteFile.also { it.mkdirs() }.toPath(), "look").toFile()
        val root = File(dir, "root").also { it.mkdirs() }
        val home = File(dir, "home").also { it.mkdirs() }
        val bin = File(dir, "bin").also { it.mkdirs() }
        val rt = File(dir, "rt").also { it.mkdirs() }
        val log = File(dir, "calls.log")
        val gs = File(dir, "gs").also { it.mkdirs() }
        val xf = File(dir, "xf").also { it.mkdirs() }
        var bus = false

        init {
            for ((dest, content) in cat.dataFiles()) File(root, dest.removePrefix("/")).also { it.parentFile.mkdirs() }.writeText(content)
            exe("sassc", "#!/bin/bash\necho sassc >> '${log.path}'\nprintf '/* stub sassc, input follows */\\n'; sed -n '1,80p' | sed 's/^/\\/\\/ /'\nexit 0\n")
            exe("gsettings", """#!/bin/bash
                echo "gsettings ${'$'}*" >> '${log.path}'
                case "${'$'}1" in
                  list-schemas) printf 'org.gnome.desktop.interface\norg.gnome.desktop.wm.preferences\n' ;;
                  get) f='${gs.path}/'"${'$'}2.${'$'}3"; if [ -f "${'$'}f" ]; then cat "${'$'}f"; else echo "''"; fi ;;
                  set) printf '%s\n' "${'$'}4" > '${gs.path}/'"${'$'}2.${'$'}3" ;;
                esac
                """.trimIndent() + "\n")
            exe("xfconf-query", """#!/bin/bash
                echo "xfconf-query ${'$'}*" >> '${log.path}'
                ch=''; prop=''; set=0; list=0; reset=0; val=''
                while [ ${'$'}# -gt 0 ]; do case "${'$'}1" in -c) ch="${'$'}2"; shift 2 ;; -p) prop="${'$'}2"; shift 2 ;; -s) val="${'$'}2"; set=1; shift 2 ;; -t) shift 2 ;; -n|-a) shift ;; -l) list=1; shift ;; -r) reset=1; shift ;; -R) shift ;; *) shift ;; esac; done
                key='${xf.path}/'"${'$'}ch"'_'"${'$'}(printf %s "${'$'}prop" | tr / _)"
                if [ ${'$'}list = 1 ]; then ls '${xf.path}' | sed -n "s#^${'$'}{ch}_##p" | tr _ / ; exit 0; fi
                if [ ${'$'}reset = 1 ]; then rm -f "${'$'}key"*; exit 0; fi
                if [ ${'$'}set = 1 ]; then printf '%s' "${'$'}val" > "${'$'}key"; exit 0; fi
                [ -f "${'$'}key" ] && cat "${'$'}key" && exit 0
                exit 1
                """.trimIndent() + "\n")
            exe("xfce4-panel", "#!/bin/bash\necho \"xfce4-panel \$*\" >> '${log.path}'\nexit 0\n")
            for (p in listOf("/usr/share/themes/Orchis-Dark/index.theme", "/usr/share/themes/Orchis-Light/index.theme", "/usr/share/icons/Papirus/index.theme", "/usr/share/icons/DMZ-White/index.theme"))
                File(root, p.removePrefix("/")).also { it.parentFile.mkdirs() }.writeText("[Desktop Entry]\n")
            File(root, "usr/share/fonts/opentype/inter").mkdirs(); File(root, "usr/share/fonts/truetype/jetbrains-mono").mkdirs()
        }

        fun exe(name: String, body: String) = File(bin, name).also { it.writeText(body); it.setExecutable(true) }
        fun home(p: String) = File(home, p)
        fun calls() = if (log.exists()) log.readLines() else emptyList()

        fun run(vararg args: String, env: Map<String, String> = emptyMap()): Pair<Int, List<String>> {
            val pb = ProcessBuilder(listOf("bash", script.path) + args)
            pb.environment().apply {
                clear(); put("PATH", bin.path + ":" + (System.getenv("PATH") ?: "/usr/bin:/bin")); put("HOME", home.path); put("ANDROKERN_ROOT", root.path)
                put("XDG_RUNTIME_DIR", rt.path); put("LANG", "C.UTF-8")
                if (bus) put("DBUS_SESSION_BUS_ADDRESS", "unix:path=/fake")
                putAll(env)
            }
            val p = pb.start()
            val out = p.inputStream.bufferedReader().readText(); val err = p.errorStream.bufferedReader().readText()
            assertTrue(p.waitFor(60, TimeUnit.SECONDS)); assertEquals(0, p.exitValue(), "exit code: $err")
            return p.exitValue() to (out.lines() + err.lines().map { "stderr: $it" })
        }
        fun gsGet(schema: String, key: String) = File(gs, "$schema.$key").takeIf { it.exists() }?.readText()?.trim()
        fun xfGet(ch: String, prop: String) = File(xf, ch + "_" + prop.replace('/', '_')).takeIf { it.exists() }?.readText()
        val themes get() = File(home, ".local/share/themes").list()?.filter { it.startsWith("AndroKern-") }.orEmpty()
    }

    private fun settingsIni(g: G, v: String = "3.0") = g.home(".config/gtk-$v/settings.ini").readText()

    // --- no look, nothing happens ----------------------------------------------------------------------------------------------

    @Test fun withoutALookConfNothingIsAppliedAndNothingIsTouched() {
        val g = G()
        val (_, out) = g.run("session")
        assertTrue("look.result=none" in out, out.toString())
        assertFalse(g.home(".config/gtk-3.0").exists()); assertTrue(g.themes.isEmpty()); assertTrue(g.calls().isEmpty())
        val (_, env) = g.run("env"); assertTrue(env.none { it.startsWith("export") })
    }

    // --- applying the default look without a desktop session -------------------------------------------------------------------

    @Test fun theDefaultLookWritesATunedThemeBlocksAndTheCommittedFile() {
        val g = G()
        val (_, out) = g.run("apply", "appearance=dark", "gtk=androkern", "icons=adwaita", "cursor=adwaita", "font=inter", "mono=jetbrains-mono", "panel=bottom-bar", "wallpaper=androkern", "terminal=androkern", "touch=M")
        assertTrue("look.result=ok" in out && "look.session=none" in out, out.toString())
        val theme = g.themes.single(); assertTrue(theme.startsWith("AndroKern-androkern-"), theme)
        val css = File(g.home, ".local/share/themes/$theme/gtk-3.0/gtk.css").readText()
        assertTrue("\$selected_bg_color: #3DDC97;" in css && "\$variant: 'dark';" in css, "palette and accent reach the sass input")
        assertTrue("androkern-touch-begin size=M" in css && "#whiskermenu-window" in css && ".xfce4-panel.background" in css && "XfdesktopIconView" in css)
        assertTrue(File(g.home, ".local/share/themes/$theme/index.theme").readText().contains("Name=$theme"))
        for (v in listOf("3.0", "4.0")) {
            val ini = settingsIni(g, v)
            assertTrue(ini.startsWith("[Settings]") && "# androkern-begin" in ini && "gtk-theme-name=$theme" in ini && "gtk-font-name=Inter 11" in ini && "gtk-icon-theme-name=Adwaita" in ini && "gtk-application-prefer-dark-theme=1" in ini && "gtk-decoration-layout=:minimize,maximize,close" in ini, ini)
        }
        val adw = g.home(".config/gtk-4.0/gtk.css").readText()
        assertTrue("@define-color accent_bg_color #3DDC97;" in adw && "@define-color window_bg_color #151A21;" in adw && "androkern-look-end" in adw)
        assertTrue("gtk3-css" !in out.joinToString(), "generated theme carries the touch css itself")
        val conf = g.home(".config/androkern/look.conf").readText()
        assertTrue("gtk=androkern" in conf && "scheme=dark" in conf && "touch=M" in conf, conf)
        assertEquals("[Icon Theme]", g.home(".icons/default/index.theme").readLines()[0])
    }

    @Test fun applyingTheSameLookAgainChangesNothingAndDoesNotCompileAgain() {
        val g = G()
        val args = arrayOf("apply", "gtk=androkern", "appearance=light")
        g.run(*args)
        val css = g.themes.single().let { File(g.home, ".local/share/themes/$it/gtk-3.0/gtk.css") }
        val before = css.readText(); val t0 = css.lastModified()
        val ini = settingsIni(g)
        g.run(*args)
        assertEquals(1, g.calls().count { it == "sassc" }, "the theme is compiled once")
        assertEquals(before, css.readText()); assertEquals(t0, css.lastModified()); assertEquals(ini, settingsIni(g))
        assertEquals(1, g.themes.size)
    }

    @Test fun theAccentAndTheSchemeChangeTheThemeNotJustTheName() {
        val g = G()
        g.run("apply", "gtk=androkern", "appearance=dark")
        g.run("apply", "accent=#FF8800")
        val newest = g.themes.map { File(g.home, ".local/share/themes/$it/gtk-3.0/gtk.css").readText() }.first { "#FF8800" in it }
        assertTrue("\$selected_bg_color: #FF8800;" in newest && "\$selected_fg_color: #000000;" in newest, "a light accent gets dark text")
        assertTrue("@define-color accent_bg_color #FF8800;" in g.home(".config/gtk-4.0/gtk.css").readText())
        g.run("apply", "appearance=light")
        assertTrue("gtk-application-prefer-dark-theme=0" in settingsIni(g))
        assertTrue(g.themes.size <= 2, "old generated themes are pruned: ${g.themes}")
    }

    // --- the user's files ----------------------------------------------------------------------------------------------------------

    @Test fun userEditsOutsideTheMarkersSurviveEveryApply() {
        val g = G()
        g.home(".config/gtk-3.0/settings.ini").also { it.parentFile.mkdirs() }.writeText("[Settings]\ngtk-enable-animations=false\n")
        g.home(".config/gtk-4.0/gtk.css").also { it.parentFile.mkdirs() }.writeText("/* mine */\nbutton { color: red; }\n")
        g.run("apply", "gtk=androkern"); g.run("apply", "gtk=nord"); g.run("apply", "gtk=androkern", "accent=#112233")
        val ini = settingsIni(g)
        assertTrue("gtk-enable-animations=false" in ini, ini)
        assertEquals(1, ini.lines().count { it == "# androkern-end" }, "one managed block, never a pile of them")
        val css = g.home(".config/gtk-4.0/gtk.css").readText()
        assertTrue("/* mine */" in css && "button { color: red; }" in css, css)
        assertEquals(1, Regex("androkern-look-begin").findAll(css).count())
    }

    @Test fun aSymlinkedFileIsTheUsersAndIsLeftAlone() {
        val g = G()
        val target = File(g.dir, "dotfiles/gtk.css").also { it.parentFile.mkdirs(); it.writeText("/* dotfiles */\n") }
        g.home(".config/gtk-4.0").mkdirs()
        Files.createSymbolicLink(g.home(".config/gtk-4.0/gtk.css").toPath(), target.toPath())
        g.run("apply", "gtk=androkern")
        assertEquals("/* dotfiles */\n", target.readText())
        assertTrue(Files.isSymbolicLink(g.home(".config/gtk-4.0/gtk.css").toPath()))
    }

    @Test fun theOldOneLineIconFileTheSessionWroteIsReplacedNotDuplicated() {
        val g = G()
        g.home(".config/gtk-3.0/settings.ini").also { it.parentFile.mkdirs() }.writeText("[Settings]\ngtk-icon-theme-name=Tango\n")
        g.run("apply", "icons=adwaita")
        val ini = settingsIni(g)
        assertFalse("Tango" in ini, ini); assertEquals(1, ini.lines().count { it == "[Settings]" })
    }

    @Test fun installedSkinsGetTheTouchSizesInAManagedUserBlock() {
        val g = G()
        g.run("apply", "gtk=orchis", "appearance=dark", "touch=L")
        val css = g.home(".config/gtk-3.0/gtk.css").readText()
        assertTrue("androkern-touch-begin size=L" in css && "min-height: 52px" in css, css)
        assertTrue("gtk-theme-name=Orchis-Dark" in settingsIni(g)); assertTrue(g.themes.isEmpty(), "a packaged theme is not regenerated")
        g.run("apply", "gtk=androkern")      // back to the generated theme: the block goes
        assertFalse(g.home(".config/gtk-3.0/gtk.css").exists(), "our block was the only content")
    }

    @Test fun aMissingThemeKeepsThePreviousOneAndSaysSo() {
        val g = G()
        g.run("apply", "gtk=orchis", "appearance=dark")
        val (_, out) = g.run("apply", "gtk=arc")          // arc is not installed in the fake guest
        assertTrue(out.any { it.startsWith("look.warn=gtk theme 'Arc-Dark' is not installed") }, out.toString())
        assertTrue("gtk-theme-name=Orchis-Dark" in settingsIni(g))
        val (_, out2) = g.run("apply", "icons=breeze")
        assertTrue(out2.any { it.startsWith("look.warn=icon theme") }, out2.toString())
    }

    // --- live: GSettings, xfconf, the panel -------------------------------------------------------------------------------------------

    private fun live(g: G) {
        g.bus = true
        File(g.rt, "androkern-session.env").writeText("export DBUS_SESSION_BUS_ADDRESS='unix:path=/fake'\nexport DISPLAY=':0'\nexport EVIL=1\n")
    }

    @Test fun aLiveApplyWritesGSettingsAndXsettingsAndTheColourScheme() {
        val g = G(); live(g)
        val (_, out) = g.run("apply", "--live", "appearance=light", "gtk=androkern", "icons=adwaita", "cursor=dmz-white", "font=inter", "mono=jetbrains-mono", "decoration=left", "accent=#9141AC")
        assertTrue("look.session=live" in out, out.toString())
        val theme = g.themes.single()
        assertEquals("'$theme'", g.gsGet("org.gnome.desktop.interface", "gtk-theme"))
        assertEquals("'prefer-light'", g.gsGet("org.gnome.desktop.interface", "color-scheme"))
        assertEquals("'purple'", g.gsGet("org.gnome.desktop.interface", "accent-color"))
        assertEquals("'DMZ-White'", g.gsGet("org.gnome.desktop.interface", "cursor-theme"))
        assertEquals("'Inter 11'", g.gsGet("org.gnome.desktop.interface", "font-name"))
        assertEquals("'close,minimize,maximize:'", g.gsGet("org.gnome.desktop.wm.preferences", "button-layout"))
        assertEquals(theme, g.xfGet("xsettings", "/Net/ThemeName"))
        assertEquals("DMZ-White", g.xfGet("xsettings", "/Gtk/CursorThemeName")); assertEquals("JetBrains Mono 11", g.xfGet("xsettings", "/Gtk/MonospaceFontName"))
        assertEquals("close,minimize,maximize:", g.xfGet("xsettings", "/Gtk/DecorationLayout"))
        assertTrue("libadwaita" in out.first { it.startsWith("look.restart=") }, "a changed accent block needs libadwaita apps restarted")
    }

    @Test fun theSessionEnvFileCannotInjectArbitraryVariables() {
        val g = G(); live(g)
        g.run("apply", "--live", "appearance=dark")
        assertTrue(g.calls().none { it.contains("EVIL") })
    }

    @Test fun aUserChangedXfconfValueIsKeptAndReported() {
        val g = G(); live(g)
        g.run("apply", "--live", "font=inter")
        assertEquals("Inter 11", g.xfGet("xsettings", "/Gtk/FontName"))
        File(g.xf, "xsettings__Gtk_FontName").writeText("Comic Sans 14")        // the user changed it in Settings
        val (_, out) = g.run("apply", "--live", "font=noto-sans")
        assertEquals("Comic Sans 14", g.xfGet("xsettings", "/Gtk/FontName"))
        assertTrue("look.user-override=xsettings/Gtk/FontName" in out, out.toString())
        assertEquals("'Noto Sans 11'", g.gsGet("org.gnome.desktop.interface", "font-name"), "GSettings is ours and follows the look")
    }

    @Test fun theLayoutIsWrittenIntoXfconfAfterTheRunningPanelIsAskedToQuitAndStartedAgain() {
        val g = G(); live(g)
        g.run("apply", "--live", "panel=top-bar-dock", "touch=L", "appearance=dark", env = mapOf("ANDROKERN_ASSUME_RUNNING" to "xfce4-panel"))
        val calls = g.calls()
        val quit = calls.indexOf("xfce4-panel -q"); val reset = calls.indexOfFirst { it.startsWith("xfconf-query -c xfce4-panel -r -R -p /panels") }
        val write = calls.indexOfFirst { it.contains("-c xfce4-panel -p /panels/panel-2/size") }
        assertTrue(quit in 0 until reset && reset < write, "quit, reset, write in that order: $calls")
        var started = -1
        for (i in 0 until 40) { started = g.calls().indexOfFirst { it.trim() == "xfce4-panel" }; if (started >= 0) break; Thread.sleep(50) }   // started in the background
        assertTrue(started > write, "the panel is started again after the layout is written: ${g.calls()}")
        assertEquals("64", g.xfGet("xfce4-panel", "/panels/panel-2/size")); assertEquals("48", g.xfGet("xfce4-panel", "/panels/panel-2/icon-size"))
        assertEquals("32", g.xfGet("xfce4-panel", "/panels/panel-1/size"), "the slim top bar does not follow the touch size")
        assertEquals("p=6;x=0;y=0", g.xfGet("xfce4-panel", "/panels/panel-1/position")); assertEquals("true", g.xfGet("xfce4-panel", "/panels/dark-mode"))
        assertTrue(calls.any { it.startsWith("xfconf-query -c xfce4-panel -p /panels/panel-2/plugin-ids -n -a -t int -s 11 -t int -s 12") }, calls.filter { "plugin-ids" in it }.toString())
        assertTrue(calls.any { it.startsWith("xfconf-query -c xfce4-panel -p /plugins/plugin-12/items -n -a -t string -s thunar.desktop") })
        // same layout again: the panel is left alone (the user may have tuned it)
        val n = g.calls().size; g.run("apply", "--live", "panel=top-bar-dock", "touch=L", "appearance=dark", env = mapOf("ANDROKERN_ASSUME_RUNNING" to "xfce4-panel"))
        assertTrue(g.calls().drop(n).none { it.contains("-c xfce4-panel") || it == "xfce4-panel -q" })
    }

    @Test fun withoutAPanelLayoutRequestNoPanelIsStartedAtSessionStart() {
        val g = G(); g.bus = true
        g.run("apply", "--preview", "panel=classic-top")      // not live: files only
        g.run("session")
        assertTrue(g.calls().none { it == "xfce4-panel" }, "the session script starts the panel itself")
    }

    @Test fun theWallpaperIsAGeneratedSvgPerSchemeAndLateRetriesWhenXfdesktopIsSlow() {
        val g = G(); live(g)
        g.run("apply", "--live", "wallpaper=dusk", "appearance=dark")
        val svgs = File(g.home, ".local/share/androkern/looks").listFiles { f -> f.name.endsWith(".svg") }!!
        assertEquals(1, svgs.size); val svg = svgs[0].readText()
        assertTrue("#1A1423" in svg && svg.startsWith("<svg") && "linearGradient" in svg, svg)
        assertTrue(File(g.home, ".androkern/look/want-late").exists(), "no xfdesktop keys yet: seeded and retried later")
        File(g.xf, "xfce4-desktop__backdrop_screen0_monitorWL-1_workspace0_last-image").writeText("old")
        g.run("late")
        assertEquals(svgs[0].path, g.xfGet("xfce4-desktop", "/backdrop/screen0/monitorWL-1/workspace0/last-image"))
        assertFalse(File(g.home, ".androkern/look/want-late").exists())
        g.run("apply", "--live", "appearance=light")
        assertTrue(File(g.home, ".local/share/androkern/looks").listFiles { f -> f.name.endsWith(".svg") }!!.any { "#FFF1E6" in it.readText() })
    }

    @Test fun terminalColoursGoThroughXfconfAndFollowTheScheme() {
        val g = G(); live(g)
        g.run("apply", "--live", "terminal=androkern", "appearance=dark", "accent=#112233")
        assertEquals("#0E1116", g.xfGet("xfce4-terminal", "/color-background")); assertEquals("#112233", g.xfGet("xfce4-terminal", "/color-cursor"), "the accent is the cursor")
        assertEquals(16, g.xfGet("xfce4-terminal", "/color-palette")!!.split(';').size)
        g.run("apply", "--live", "appearance=light")
        assertEquals("#FFFFFF", g.xfGet("xfce4-terminal", "/color-background"))
        g.run("apply", "--live", "terminal=nord")
        assertEquals("#2E3440", g.xfGet("xfce4-terminal", "/color-background"))
        assertEquals("JetBrains Mono 11", g.xfGet("xfce4-terminal", "/font-name"))
    }

    @Test fun powerlevel10kUsersKeepMesloInTheTerminal() {
        val g = G(); live(g)
        g.home(".p10k.zsh").writeText("# p10k\n")
        g.exe("fc-list", "#!/bin/bash\necho '/x/MesloLGS NF Regular.ttf: MesloLGS NF:style=Regular'\n")
        g.run("apply", "--live", "mono=jetbrains-mono", "terminal=nord")
        assertEquals("MesloLGS NF 11", g.xfGet("xfce4-terminal", "/font-name"))
        assertEquals("'JetBrains Mono 11'", g.gsGet("org.gnome.desktop.interface", "monospace-font-name"))
    }

    // --- preview, commit, revert, strip -------------------------------------------------------------------------------------------------

    @Test fun aPreviewIsNotPersistedUntilCommitAndRevertGoesBack() {
        val g = G()
        g.run("apply", "gtk=androkern", "appearance=dark")
        val committed = g.home(".config/androkern/look.conf").readText()
        g.run("apply", "--preview", "gtk=nord", "appearance=light")
        assertEquals(committed, g.home(".config/androkern/look.conf").readText(), "preview must not persist")
        assertTrue("prefer-dark-theme=0" in settingsIni(g))
        val (_, st) = g.run("status"); assertTrue("applied.gtk=nord" in st && "committed.gtk=androkern" in st, st.toString())
        g.run("revert")
        assertTrue("prefer-dark-theme=1" in settingsIni(g)); assertTrue("applied.gtk=androkern" in g.run("status").second)
        g.run("apply", "--preview", "gtk=nord"); g.run("commit")
        assertTrue("gtk=nord" in g.home(".config/androkern/look.conf").readText())
    }

    @Test fun aSessionStartAlwaysAppliesTheCommittedLookSoAnInterruptedPreviewHeals() {
        val g = G()
        g.run("apply", "gtk=androkern", "accent=#445566")
        g.run("apply", "--preview", "gtk=nord", "accent=#778899")
        g.run("session")
        assertTrue("applied.accent=#445566" in g.run("status").second)
        assertTrue("@define-color accent_bg_color #445566;" in g.home(".config/gtk-4.0/gtk.css").readText())
    }

    @Test fun aThemeWithOneVariantDecidesLightOrDark() {
        val g = G()
        val (_, out) = g.run("apply", "gtk=dracula", "appearance=light")
        assertTrue("look.scheme=dark" in out, out.toString()); assertTrue("prefer-dark-theme=1" in settingsIni(g))
    }

    @Test fun autoFollowsTheSchemeTheAppSends() {
        val g = G()
        assertTrue("look.scheme=light" in g.run("apply", "appearance=auto", "scheme=light").second)
        assertTrue("look.scheme=dark" in g.run("apply", "appearance=auto", "scheme=dark").second)
        g.run("apply", "appearance=auto", "scheme=light")
        assertTrue("look.scheme=dark" in g.run("session", env = mapOf("ANDROKERN_SCHEME" to "dark")).second, "the session environment tells the first start")
    }

    @Test fun stripRemovesOurBlocksAndFilesAndNothingOfTheUsers() {
        val g = G()
        g.home(".config/gtk-4.0/gtk.css").also { it.parentFile.mkdirs() }.writeText("/* mine */\n")
        g.home(".config/gtk-3.0/settings.ini").also { it.parentFile.mkdirs() }.writeText("[Settings]\ngtk-enable-animations=false\n")
        g.run("apply", "gtk=androkern")
        g.run("strip")
        assertEquals("/* mine */\n", g.home(".config/gtk-4.0/gtk.css").readText())
        assertEquals("[Settings]\ngtk-enable-animations=false\n", g.home(".config/gtk-3.0/settings.ini").readText())
        assertFalse(g.home(".config/gtk-4.0/settings.ini").exists()); assertTrue(g.themes.isEmpty()); assertFalse(g.home(".config/androkern/look.conf").exists())
        assertFalse(g.home(".androkern/look").exists()); assertFalse(g.home(".icons/default/index.theme").exists())
    }

    @Test fun theCursorEnvIsOnlyPrintedForAnInstalledTheme() {
        val g = G()
        g.run("apply", "cursor=dmz-white", "cursor.size=48")
        assertEquals(listOf("export XCURSOR_THEME='DMZ-White' XCURSOR_SIZE='48'"), g.run("env").second.filter { it.startsWith("export") })
        File(g.root, "usr/share/icons/DMZ-White").deleteRecursively()
        assertTrue(g.run("env").second.none { it.startsWith("export") })
    }

    // --- input is never trusted --------------------------------------------------------------------------------------------------------------

    @Test fun badArgumentsAreRefusedWithStatusTwoAndNothingIsRun() {
        val g = G()
        for (bad in listOf("gtk=a\$(id)", "gtk=a'b", "gtk=a`id`", "gtk=../../etc", "Gtk=x", "--evil")) {
            val pb = ProcessBuilder("bash", script.path, "apply", bad).also { it.environment().apply { clear(); put("PATH", g.bin.path + ":/usr/bin:/bin"); put("HOME", g.home.path); put("ANDROKERN_ROOT", g.root.path) } }
            val p = pb.start(); p.inputStream.readBytes(); p.errorStream.readBytes(); assertTrue(p.waitFor(30, TimeUnit.SECONDS))
            assertEquals(2, p.exitValue(), bad)
        }
        assertFalse(g.home(".config/androkern/look.conf").exists())
    }

    @Test fun anUnknownOrWeirdIdFallsBackToTheDefaultInsteadOfTouchingPaths() {
        val g = G()
        val (_, out) = g.run("apply", "gtk=Nonexistent", "icons=a;b", "panel=x y")
        assertTrue(out.any { it.startsWith("look.warn=") } || g.themes.isNotEmpty(), out.toString())
        assertTrue(g.themes.single().startsWith("AndroKern-androkern-"))
    }

    @Test fun theScriptHasNoEvalOrBacktickExpansionOfInput() {
        val text = script.readText()
        assertFalse(Regex("(^|[^a-zA-Z_])eval ").containsMatchIn(text), "androkern-look must not eval anything")
        assertTrue(text.contains("export GSETTINGS_BACKEND=keyfile"))
    }
}
