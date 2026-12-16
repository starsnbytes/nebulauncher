package dev.nebulauncher.preset

import androidx.annotation.WorkerThread
import dev.nebulauncher.storage.LauncherData
import android.system.Os
import dev.nebulauncher.linux.Proot
import dev.nebulauncher.linux.TerminalFont
import dev.nebulauncher.linux.run
import dev.nebulauncher.linux.shellQuote
import dev.nebulauncher.upgrade.Managed
import dev.nebulauncher.upgrade.Policy
import dev.nebulauncher.upgrade.writeAtomically
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/** What omarchy-theme-set would write inside the guest, plus configs for Omarchy's terminal apps. */
class GuestPresetConfig(
    private val proot: Proot,
    private val omarchyDir: File,
) {
    private val home = proot.home
    private val templatesDir = File(omarchyDir, "default/themed")
    private val currentDir = File(home, ".local/state/omarchy/current")

    /** foot, btop and the rest include current/theme. A file the preset has wins over the template's. */
    fun render(preset: Preset) {
        val themeDir = File(currentDir, "theme")
        val next = File(currentDir, "next-theme")
        val previous = File(currentDir, "previous-theme")
        LauncherData.deleteTree(next)
        next.mkdirs()
        preset.guestFiles().forEach { (name, file) -> file.copyTo(File(next, name)) }
        templatesDir.listFiles { f -> f.extension == "tpl" }.orEmpty().forEach { tpl ->
            val out = File(next, tpl.nameWithoutExtension)
            val colors = if (tpl.name == "foot.ini.tpl") footColors(preset.colors) else preset.colors
            if (!out.exists()) out.writeText(Templates.render(tpl.readText(), colors))
        }
        // In the guest's home, where Omarchy's own scripts make current/theme a link to a theme: emptied through
        // the link, that theme would be lost.
        LauncherData.deleteTree(previous)
        if (Files.exists(themeDir.toPath(), LinkOption.NOFOLLOW_LINKS)) Files.move(themeDir.toPath(), previous.toPath())
        Files.move(next.toPath(), themeDir.toPath())
        LauncherData.deleteTree(previous)
        writeAtomically(File(currentDir, "theme.name"), (preset.name + "\n").toByteArray())
        symlink("${Proot.GUEST_HOME}/.local/state/omarchy/current/theme/btop.theme", File(home, ".config/btop/themes/current.theme"))
        // Like omarchy-theme-set-claude and -pi; both agents reload the file, so running sessions recolor too.
        // Claude Code's is there to pick in /theme once it has been run.
        if (File(home, ".claude").isDirectory) copyTheme(File(themeDir, "claude.json"), ".claude/themes/omarchy.json")
        copyTheme(File(themeDir, "pi.json"), ".pi/agent/themes/omarchy-system.json")
    }

    @WorkerThread
    fun runHooks(
        preset: Preset,
        onLine: (String) -> Unit,
    ) = proot.run(themeSetHooks(preset.name), onLine = onLine)

    private fun copyTheme(
        src: File,
        to: String,
    ) {
        if (src.isFile) writeAtomically(File(home, to), src.readBytes())
    }

    /** Mirrors Omarchy's ~/.local/state/omarchy/current/background symlink. */
    fun linkBackground(file: File) {
        proot.guestPath(file)?.let { symlink(it, File(currentDir, "background")) }
    }

    private fun symlink(
        target: String,
        link: File,
    ) {
        link.parentFile?.mkdirs()
        link.delete()
        runCatching { Os.symlink(target, link.path) }
    }

    fun managed(preset: Preset?): List<Managed> {
        val files = ArrayList<Managed>()
        fun seed(
            path: String,
            content: () -> String,
        ) = files.add(Managed.text(File(home, path), Policy.Seeded, content = content))

        /** Omarchy's own config for an app, as its installer seeds it. */
        fun copy(
            from: String,
            to: String,
        ) {
            val src = File(omarchyDir, from)
            if (src.isFile) files.add(Managed(File(home, to), Policy.Seeded) { src.readBytes() })
        }

        seed(".config/foot/foot.ini") { FOOT_INI }
        // Omarchy's bash setup (aliases, starship, zoxide, fzf) reads everything from $OMARCHY_PATH.
        seed(".bashrc") { BASHRC }
        File(omarchyDir, "etc/fastfetch/config.jsonc").takeIf { it.isFile }?.let { src ->
            seed(".config/fastfetch/config.jsonc") { guestFastfetch(src.readText()) }
        }
        // btop rewrites its config on exit; from then on it's the user's.
        copy("config/btop/btop.conf", ".config/btop/btop.conf")
        files.add(Managed.text(File(proot.rootfs, "usr/local/bin/btop"), Policy.Owned, executable = true) { BTOP })
        copy("icon.txt", ".config/omarchy/branding/about.txt")
        copy("config/starship.toml", ".config/starship.toml")
        copy("config/tmux/tmux.conf", ".config/tmux/tmux.conf")
        // Pi in the theme render() copies, as Omarchy's install runs omarchy-theme-set-pi --activate, and OpenCode
        // in its system theme, which takes the terminal's colors; OpenCode 2 reads it from tui.json, not opencode.json.
        seed(".pi/agent/settings.json") { "{\n  \"theme\": \"omarchy-system\"\n}\n" }
        seed(".config/opencode/opencode.json") { OPENCODE_JSON }
        seed(".config/opencode/tui.json") { "{\n  \"theme\": \"system\"\n}\n" }
        if (preset != null) {
            val dark = !preset.isLight
            val accent = preset.colors["accent"] ?: preset.colors["blue"]
            for (gtk in listOf("gtk-3.0", "gtk-4.0")) {
                seed(".config/$gtk/settings.ini") {
                    "[Settings]\ngtk-application-prefer-dark-theme=${if (dark) 1 else 0}\ngtk-theme-name=Adwaita${if (dark) "-dark" else ""}\n"
                }
                seed(".config/$gtk/gtk.css") {
                    "@define-color accent_color $accent;\n@define-color accent_bg_color $accent;\n@define-color theme_selected_bg_color $accent;\n"
                }
            }
        }
        return files
    }

    /** Live-recolors running foot terminals with OSC sequences, like omarchy-theme-set-foot. */
    @WorkerThread
    fun recolorTerminals(preset: Preset) {
        val c = footColors(preset.colors)
        val osc =
            buildString {
                fun emit(
                    code: String,
                    key: String,
                ) = c[key]?.let { append("\u001b]$code;$it\u0007") }
                emit("10", "foreground")
                emit("11", "background")
                emit("12", "cursor")
                emit("17", "selection_background")
                emit("19", "selection_foreground")
                for (i in 0..15) c["color$i"]?.let { append("\u001b]4;$i;$it\u0007") }
            }
        proot.guestFs.write("/tmp/omarchy-osc", osc.toByteArray())
        val script =
            "for p in \$(pgrep -x foot); do for c in \$(pgrep -P \$p); do " +
                "t=\$(readlink /proc/\$c/fd/1); case \$t in /dev/pts/*) cat /tmp/omarchy-osc > \$t;; esac; done; done; " +
                // Like omarchy-restart-btop: btop reloads its theme on SIGUSR2.
                "pkill -SIGUSR2 btop; true"
        runCatching { proot.run(script) }
    }

    private companion object {
        /** Omarchy themes pick a selection a shade off the background, which is barely visible on a phone. */
        fun footColors(c: Map<String, String>): Map<String, String> {
            val accent = c["accent"] ?: c["blue"] ?: return c
            val background = c["background"] ?: return c
            return c + mapOf("selection_background" to accent, "selection_foreground" to background)
        }

        /** Omarchy's foot.ini. Nerd glyphs come via fontconfig fallback. */
        val FOOT_INI =
            """
            [main]
            include=~/.local/state/omarchy/current/theme/foot.ini
            term=xterm-256color
            include=${TerminalFont.PATH}
            pad=8x8
            workers=0
            # Copy on select: on a phone a selection is a deliberate long press, and Android shows what was copied.
            selection-target=both

            [scrollback]
            lines=10000
            multiplier=7.0

            [cursor]
            style=block
            blink=no

            [key-bindings]
            clipboard-copy=Control+Insert Control+Shift+c XF86Copy
            primary-paste=none
            clipboard-paste=Shift+Insert Control+Shift+v XF86Paste
            """.trimIndent() + "\n"

        /**
         * btop's full layout needs 80 columns, more than a terminal on a phone in
         * portrait has at a readable size, and btop then draws nothing: it opens
         * with less instead. Its first preset, cpu and processes, needs 60; under
         * that only the process list fits (44), from a copy of the config.
         * /usr/local/bin precedes /usr/bin.
         */
        val BTOP =
            """
            #!/bin/sh
            # nebulauncher: btop with fewer boxes in a narrow terminal (see GuestPresetConfig.kt)
            [ ${'$'}# -eq 0 ] || exec /usr/bin/btop "${'$'}@"
            cols=${'$'}(stty size 2>/dev/null | cut -d' ' -f2)
            cols=${'$'}{cols:-80}
            [ "${'$'}cols" -ge 80 ] && exec /usr/bin/btop
            [ "${'$'}cols" -ge 60 ] && exec /usr/bin/btop -p 1
            conf=${'$'}{XDG_CONFIG_HOME:-${'$'}HOME/.config}/btop/btop.conf
            narrow=/tmp/nebulauncher-btop-narrow.conf
            { grep -v -e '^shown_boxes' -e '^presets' "${'$'}conf" 2>/dev/null; echo 'shown_boxes = "proc"'; echo 'presets = "proc:0:default"'; } > "${'$'}narrow"
            exec /usr/bin/btop -c "${'$'}narrow"
            """.trimIndent() + "\n"

        /** OpenCode's updates come through mise with the other agents, as on Omarchy. */
        val OPENCODE_JSON =
            """
            {
              "${'$'}schema": "https://opencode.ai/config.json",
              "theme": "system",
              "autoupdate": false
            }
            """.trimIndent() + "\n"

        val BASHRC =
            """
            export OMARCHY_PATH=/root/.local/share/omarchy
            export EDITOR=omarchy-edit VISUAL=omarchy-edit
            [[ $- != *i* ]] && return
            [[ -f ${'$'}OMARCHY_PATH/default/bash/rc ]] && source "${'$'}OMARCHY_PATH/default/bash/rc"
            """.trimIndent() + "\n"
    }
}

private const val HOOK_SECONDS = 30

internal fun themeSetHooks(preset: String) =
    "set -- ${shellQuote(preset)}\n" +
        "h=\"\$HOME/.config/omarchy/hooks/theme-set\"\n" +
        "for f in \"\$h\" \"\$h.d\"/*; do\n" +
        "  [ -f \"\$f\" ] || continue\n" +
        "  case \"\$f\" in *.sample) continue ;; esac\n" +
        "  timeout -k 5 $HOOK_SECONDS bash \"\$f\" \"\$@\" </dev/null >/dev/null 2>&1 || echo \"hook failed: \$f (\$?)\"\n" +
        "done\n"

/** Omarchy 4.5's OS Age line, which words its count with omarchy-i18n. */
private const val OS_AGE_I18N = "omarchy-i18n --count \\\"\$days\\\" about.days \\\"\$days\\\""

/** Omarchy 4.5's Uptime line: a command reading /proc/uptime, which Android denies apps, worded with omarchy-i18n. */
private val UPTIME_COMMAND = Regex(""""type": "command",(\s*"key": "[^"]*Uptime",\s*"keyColor": "[^"]*"),\s*"text": "[^\n]*omarchy-i18n[^\n]*""")

/** The Software box's first line, which says "Omarchy" and its version: only when omarchy-version is there. */
private val OS_COMMAND = Regex(""""type": "command",(\s*"key": "[^"]*OS",\s*"keyColor": "[^"]*"),\s*"text": "[^\n]*omarchy-version\)[^\n]*""")

/** The lines for Omarchy's branch, its channel, its last update and the CPU's second line (4.6): commands the guest doesn't have. */
private val OMARCHY_LINES =
    Regex("""\{\s*"type": "command",(\s*"\w+": "[^\n]*",)*\s*"text": "[^\n]*omarchy-(version-(branch|channel|pkgs)|branding-about-cpu details)[^\n]*\s*\},?\s*""")

private val CPU_COMMAND = Regex(""""type": "command",(\s*"key": "[^"]*",\s*"keyColor": "[^"]*"),\s*"text": "omarchy-branding-about-cpu name"""")

/** /var/log's birth time, which proot reports as 0: OS Age said 20785 days. */
private const val INSTALLED_BIRTH = "\$(stat -c %W /var/log)"

/** The time of pacman's first log line instead, which setup writes: `[2026-11-28T13:00:47+0100] [PACMAN] ...`. */
private const val INSTALLED_PACMAN = "\$(date -d \\\"\$(head -n1 /var/log/pacman.log | cut -c2-25)\\\" +%s)"

/**
 * Omarchy's fastfetch config for the guest. In portrait the side-by-side logo
 * leaves ~20 columns for the info. omarchy-i18n isn't in the guest, nor are
 * Omarchy's other commands, where they printed "command not found".
 */
internal fun guestFastfetch(config: String): String =
    config
        .replaceFirst("\"type\": \"file\",", "\"type\": \"file\",\n    \"position\": \"top\",")
        .replace(OS_AGE_I18N, "echo \\\"\$days days\\\"")
        .replace(UPTIME_COMMAND, "\"type\": \"uptime\",$1")
        .replace(OS_COMMAND, "\"type\": \"os\",$1")
        .replace(OMARCHY_LINES, "")
        .replace(CPU_COMMAND, "\"type\": \"cpu\",$1")
        .replace("\$(omarchy-theme-current)", "\$(cat ~/.local/state/omarchy/current/theme.name)")
        .replace(INSTALLED_BIRTH, INSTALLED_PACMAN)
