package dev.nebulauncher.preset

import android.content.Context
import androidx.annotation.MainThread
import dev.nebulauncher.storage.LauncherData
import dev.nebulauncher.ui.LauncherStyle
import dev.nebulauncher.upgrade.Managed
import dev.nebulauncher.upgrade.Policy
import dev.nebulauncher.upgrade.SyncedFile
import dev.nebulauncher.upgrade.readWithoutFollowing
import java.io.File

@MainThread
class StyleStore(
    private val context: Context,
) {
    private val dir = LauncherData.styleDir(context)

    private var table = LinkedHashMap<String, Any>()

    private val synced = SyncedFile(File(dir, FILE), File(dir, ERRORS), "the style") { Toml.write(table, StyleFile.HEADER) }

    var style: Style
        get() = LauncherStyle.style
        private set(value) {
            LauncherStyle.style = value
        }

    val errors get() = synced.errors

    var onExternalChange: (old: Style, new: Style) -> Unit = { _, _ -> }

    val readAtStart: Boolean

    init {
        val text = synced.open()
        readAtStart =
            if (text == null) {
                style = Style()
                table = StyleFile.encode(table, style)
                synced.create()
                false
            } else {
                read(text)
            }
        running = true
    }

    fun update(change: (Style) -> Style) {
        val next = change(style)
        if (next == style) return
        val changed = next.changed(style)
        synced.drop { problem -> changed.any { problem.startsWith("$it:") } }
        style = next
        table = StyleFile.encode(table, next)
        synced.save()
    }

    fun report(problem: String) = synced.report(problem)

    fun solved(problems: List<String>) = synced.drop { it in problems }

    fun managed(): List<Managed> = listOf(Managed.text(File(dir, DEFAULTS), Policy.Owned) { StyleFile.defaultsText() })

    fun start() {
        synced.start { text ->
            val old = style
            read(text)
            if (text.isEmpty() && !synced.exists) synced.save()
            if (style != old) onExternalChange(old, style)
        }
    }

    private fun read(text: String): Boolean {
        val parsed =
            try {
                Toml.parse(text)
            } catch (e: Toml.Error) {
                synced.readable = false
                synced.setProblems(listOf("style.toml ${e.message}; nothing in it was applied, and the Style menu won't save until it's fixed"))
                return false
            }
        synced.readable = true
        val old = StyleFile.versionOf(parsed)
        StyleFile.migrate(parsed)
        val decoded = StyleFile.decode(parsed, style)
        table = parsed
        style = decoded.style
        synced.setProblems(decoded.problems)
        if (old < StyleFile.VERSION) {
            table = StyleFile.encode(table, style)
            synced.save()
        }
        return true
    }

    companion object {
        const val FILE = "style.toml"
        const val DEFAULTS = "defaults.toml"
        const val ERRORS = "errors.txt"

        const val GUEST_DIR = ".config/nebulauncher/style"

        @Volatile private var running = false
        private const val MAX_BYTES = 1 shl 20

        fun read(context: Context): Style {
            if (running) return LauncherStyle.style
            val text = runCatching { readWithoutFollowing(File(LauncherData.styleDir(context), FILE), MAX_BYTES)?.let { String(it) } }.getOrNull() ?: return Style()
            return runCatching { StyleFile.decode(Toml.parse(text).also(StyleFile::migrate)).style }.getOrDefault(Style())
        }
    }
}
