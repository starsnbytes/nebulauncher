package dev.nebulauncher.widgets.sharing

import dev.nebulauncher.widgets.lang.Compiler

object Review {
    const val MAX_BYTES = 1536 * 1024

    fun risks(commands: List<String>): List<String> =
        commands.flatMap { cmd -> RISKS.filter { (pattern, _) -> pattern.containsMatchIn(cmd) }.map { (_, why) -> "command $why: ${cmd.lines().first().take(80)}" } }

    private const val INTERPRETERS = "(ba|z|da|fi)?sh|python3?|node|perl|ruby|php|lua|bun|deno|tclsh|awk -f"

    private val UNQUOTED = Regex("""(\(…\)|^Terminal command) built from widget values$""")

    private val IF_LINUX = Regex.escape(Compiler.IF_LINUX)

    private val RISKS =
        listOf(
            Regex("""(curl|wget)[^|\n]*\|\s*($INTERPRETERS)\b(?!\s+-c\b)""") to "pipes a download into a shell or interpreter",
            Regex("""\b($INTERPRETERS|source)\s+<\(\s*(curl|wget)\b|-c\s+["']?\$\(\s*(curl|wget)\b""") to "runs a download as code",
            Regex("""(?s)\b(curl|wget)\b.*(^|[\s;&|(])($INTERPRETERS|source)\s+[^-\s<]""", RegexOption.MULTILINE) to "downloads something and runs a file",
            Regex("""(?s)\b(curl|wget)\b.*\bchmod\s+(-\S+\s+)*([ugoa]*\+[rws]*x|[0-7]*[1357][0-7]{2}\b)""") to "downloads something and makes a file executable",
            Regex("""\brm\s+-[a-zA-Z]*r[a-zA-Z]*f|\brm\s+-[a-zA-Z]*f[a-zA-Z]*r""") to "deletes recursively",
            Regex("""\bsudo\b|\bsu\s""") to "asks for root",
            Regex("""\bbase64\s+(-d|--decode)""") to "decodes base64 (hidden code?)",
            Regex("""\beval\b""") to "uses eval",
            Regex("""\b(dd|mkfs|shred)\b""") to "writes raw disks or destroys data",
            Regex("""chmod\s+(-R\s+)?[0-7]*7[0-7]{2}\b|chmod\s+\+s""") to "loosens permissions",
            Regex(""">\s*~?/?\.(bashrc|profile|zshrc|ssh)""") to "writes shell or ssh config",
            Regex("""\b(nc|ncat|socat)\b.*-e\b""") to "may open a remote shell",
            Regex("""^($IF_LINUX)?read file .*(/\.ssh|/\.gnupg|/\.aws|\.netrc|/\.config/gh|token|secret|passw)""", RegexOption.IGNORE_CASE) to "reads a private file",
            UNQUOTED to "is put together while the widget runs, so what it runs can't be shown here",
            Regex("""\bask the agent something built from widget values$""") to "gives the agent text made while the widget runs, which could come from the web",
            Regex("""(^|[;&|(`\n]|\$\()\s*${Compiler.VALUE}""") to "runs a program a widget value names",
            Regex("""\b(eval|source|$INTERPRETERS)\s+(-\S+\s+)*${Compiler.VALUE}""") to "runs a widget value as code",
            Regex("""^http GET \(a URL built from widget values\)$""") to "fetches a URL put together while the widget runs, which can send its data anywhere",
            Regex("""^http (POST|PUT|PATCH|DELETE) \(a URL built from widget values\)$""") to "sends to a URL put together while the widget runs, which can send its data anywhere",
            Regex("""^(image|sound|font) GET https://[^/\s]*…$""") to "loads a file from a server put together while the widget runs, which can send its data anywhere",
            Regex("""^($IF_LINUX)?read file \(a path built from widget values\)$""") to "reads a file whose path is put together while the widget runs",
            // Linux sees the phone's storage there (PhoneStorage).
            Regex("""(^|[\s"'=:(])(/sdcard|/storage/emulated)(/|\b)""") to "reaches the phone's own files (photos, downloads); check nothing sends them elsewhere",
            Regex("""^read the phone's approximate location""") to "knows roughly where the phone is; check where it sends that",
            Regex("""^read how many steps you walked""") to "knows how much you walk each day; check where it sends that",
            Regex("""^read events in the phone's calendars""") to "sees calendar event titles, times and locations; check nothing sends them elsewhere",
            Regex("""^read the phone's calls and contacts""") to "sees who you called and were called by, and your contacts; check nothing sends them elsewhere",
            Regex("""^place phone calls""") to "places phone calls as you; check which numbers it calls and when",
            Regex("""^delete calls from the call log""") to "deletes calls from the phone's call log; check it deletes only the one you swiped or tapped",
            Regex("""^read your text messages""") to "sees your text messages, login codes too; check nothing sends them elsewhere",
            Regex("""^send text messages""") to "sends text messages as you, which can cost money; check which numbers it texts and what it says",
            Regex("""^read the clipboard""") to "reads what you copied (passwords, codes) when you tap; check nothing sends it elsewhere",
            Regex("""^read and change the AirPods""") to "reads and changes the AirPods connected to the phone; check where it sends what it reads",
            Regex("""^read Android notifications""") to "sees every notification on the phone; check nothing sends them anywhere",
            Regex("""^reply to notifications as you""") to "sends messages as you through other apps; check when it replies and what it says",
            Regex("""^press the buttons on notifications""") to "presses buttons on other apps' notifications (delete, archive, call back); check which and when",
        )
}
