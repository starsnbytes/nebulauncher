package dev.nebulauncher.preset

import androidx.annotation.WorkerThread
import dev.nebulauncher.upgrade.Versioned
import dev.nebulauncher.upgrade.copyWithoutLinks
import dev.nebulauncher.upgrade.folderWithoutLink
import dev.nebulauncher.upgrade.isLink
import dev.nebulauncher.upgrade.reachedWithoutLinks
import dev.nebulauncher.upgrade.readWithoutFollowing
import dev.nebulauncher.upgrade.strings
import dev.nebulauncher.upgrade.writeAtomically
import dev.nebulauncher.widgets.lang.OwlKind
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

class Setup(
    val style: Map<String, Any>?,
    val layout: String?,
    val widgets: Map<String, ByteArray>,
    val extras: Map<String, ByteArray> = emptyMap(),
    val stock: Set<String> = emptySet(),
)

object SetupFiles {
    const val STYLE = "style.toml"
    const val LAYOUT = "layout.toml"
    const val WIDGETS = "widgets"
    const val REFERENCES = ".setup.json"
    const val PARKED = "// Parked by `theme`"

    val EXTRAS: Map<String, String> =
        linkedMapOf(
            "starship.toml" to ".config/starship.toml",
            "fastfetch.jsonc" to ".config/fastfetch/config.jsonc",
            "about.txt" to ".config/omarchy/branding/about.txt",
        )

    val FILES: Set<String> = setOf(STYLE, LAYOUT, REFERENCES) + EXTRAS.keys

    private val ENTRIES = FILES + WIDGETS

    val ALWAYS = listOf("drawer.owl", "keybar.owl", "strip.owl")

    private val OWNED = setOf(OwlKind.Widget, OwlKind.Face, OwlKind.Panel, OwlKind.Strip, OwlKind.Keybar, OwlKind.Bar)

    private const val VERSION = 1
    private const val STOCK = "stock"

    fun isWidgetName(name: String) = name.endsWith(".owl") && !name.startsWith('.') && '/' !in name && '\\' !in name

    @WorkerThread
    fun entriesIn(dir: File): List<File> = ENTRIES.map { File(dir, it) }.filter { it.exists() && !it.isLink() }

    private fun present(file: File) = Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)

    @WorkerThread
    fun hasSetup(dir: File) = entriesIn(dir).isNotEmpty()

    @WorkerThread
    fun hasWidgets(dir: File) = File(dir, WIDGETS).exists() || File(dir, REFERENCES).exists()

    fun sameWidgets(
        a: Map<String, ByteArray>,
        b: Map<String, ByteArray>,
    ) = a.keys == b.keys && a.all { (name, bytes) -> b[name]?.contentEquals(bytes) == true }

    @WorkerThread
    fun hasOwnSetup(dir: File) = entriesIn(dir).any { it.name != STYLE || !picturesOnly(styleIn(dir)) }

    fun isPicture(
        key: String,
        value: Any?,
    ) = key == Style.BACKGROUND.key || key == Style.LOCK_WALLPAPER.key && (value as? String)?.endsWith(".owl") != true

    fun pictures(style: Map<String, Any>?): Map<String, Any> = style.orEmpty().filter { (key, value) -> isPicture(key, value) }

    fun withoutPictures(style: Map<String, Any>): Map<String, Any> = style.filterNot { (key, value) -> isPicture(key, value) }

    fun picturesOnly(style: Map<String, Any>?) = style != null && pictures(style).isNotEmpty() && style.all { (key, value) -> key == StyleFile.VERSION_KEY || isPicture(key, value) }

    @WorkerThread
    fun moveToOld(
        dir: File,
        stamp: String,
    ): File? {
        val entries = ENTRIES.map { File(dir, it) }.filter(::present)
        if (entries.isEmpty()) return null
        val oldRoot = folderWithoutLink(File(dir, PresetDirs.OLD))
        val old = generateSequence(0) { it + 1 }.map { File(oldRoot, if (it == 0) stamp else "$stamp-$it") }.first { !present(it) }
        old.mkdirs()
        for (entry in entries) Files.move(entry.toPath(), File(old, entry.name).toPath())
        return old
    }

    fun owned(
        name: String,
        bytes: ByteArray,
    ): Boolean {
        if (!isWidgetName(name)) return false
        val text = String(bytes)
        return !text.startsWith(PARKED) && OwlKind.of(text) in OWNED
    }

    @WorkerThread
    fun widgetsIn(dir: File): Map<String, ByteArray> =
        widgetFiles(dir)
            .mapNotNull { f -> f.bytesOrNull()?.takeIf { owned(f.name, it) }?.let { f.name to it } }
            .toMap()

    fun widgetFiles(dir: File): List<File> =
        if (dir.isLink()) {
            emptyList()
        } else {
            dir.listFiles { f -> f.isFile && !f.isLink() && isWidgetName(f.name) }.orEmpty().sortedBy { it.name }
        }

    @WorkerThread
    fun styleIn(dir: File): Map<String, Any>? {
        val text = File(dir, STYLE).textOrNull() ?: return null
        return runCatching { Toml.parse(text).also(StyleFile::migrate) }.getOrNull()
    }

    @WorkerThread
    fun references(dir: File): Set<String> =
        Versioned
            .readFile(File(dir, REFERENCES), VERSION)
            ?.optJSONArray(STOCK)
            ?.let { runCatching { it.strings() }.getOrNull() }
            ?.filter(::isWidgetName)
            ?.toSet()
            .orEmpty()

    @WorkerThread
    fun writeReferences(
        dir: File,
        names: Set<String>,
    ) {
        val file = File(dir, REFERENCES)
        val data = Versioned.readFile(file, VERSION) ?: JSONObject()
        Versioned.writeFile(file, VERSION, data.put(STOCK, JSONArray(names.sorted())))
    }

    fun sameStyle(
        a: Map<String, Any>,
        b: Map<String, Any>,
        ignoringPictures: Boolean = false,
    ) = if (ignoringPictures) {
        StyleFile.samePerPreset(StyleFile.perPreset(withoutPictures(a)), StyleFile.perPreset(withoutPictures(b)))
    } else {
        StyleFile.samePerPreset(StyleFile.perPreset(a), StyleFile.perPreset(b))
    }

    fun sameToml(
        a: String,
        b: String,
    ): Boolean {
        if (a == b) return true
        val parsed = runCatching { Toml.parse(a) to Toml.parse(b) }.getOrNull() ?: return a.trimEnd() == b.trimEnd()
        return parsed.first == parsed.second
    }

    fun sameExtra(
        name: String,
        a: ByteArray,
        b: ByteArray,
    ) = a.contentEquals(b) || name.endsWith(".toml") && sameToml(String(a), String(b))

    fun matches(
        live: Setup,
        saved: Setup,
        fallbackExtra: (String) -> ByteArray?,
        ignoringPictures: Boolean = false,
    ): Boolean =
        (saved.style == null || live.style != null && sameStyle(live.style, saved.style, ignoringPictures)) &&
            (saved.layout == null || live.layout != null && sameToml(live.layout, saved.layout)) &&
            sameWidgets(live.widgets, saved.widgets) &&
            live.extras.all { (name, bytes) -> (saved.extras[name] ?: fallbackExtra(name))?.let { sameExtra(name, bytes, it) } ?: true }
}

class SetupFolders(
    private val presets: File,
    private val stock: (String) -> ByteArray?,
) {
    fun own(preset: String) = File(presets, preset)

    private val default get() = own(PresetDirs.DEFAULT)

    private fun File.unlinked() = !isLink() && reachedWithoutLinks(presets.absoluteFile.parentFile)

    fun source(preset: String): File? = folders(preset).firstOrNull()

    fun hasOwn(preset: String) = preset != PresetDirs.DEFAULT && own(preset).let { it.unlinked() && SetupFiles.hasOwnSetup(it) }

    private fun folders(preset: String) =
        if (preset == PresetDirs.DEFAULT) {
            listOf(default).filter { it.unlinked() && SetupFiles.hasSetup(it) }
        } else {
            listOfNotNull(own(preset).takeIf { it.unlinked() && SetupFiles.hasOwnSetup(it) }, default.takeIf { it.unlinked() && SetupFiles.hasSetup(it) })
        }

    private fun styleOf(
        preset: String,
        folders: List<File>,
    ): Map<String, Any>? {
        val base = folders.firstNotNullOfOrNull(SetupFiles::styleIn)
        if (preset == PresetDirs.DEFAULT) return base
        val pictures = SetupFiles.pictures(own(preset).takeIf { it.unlinked() }?.let(SetupFiles::styleIn))
        if (base == null && pictures.isEmpty()) return null
        return (base?.let(SetupFiles::withoutPictures) ?: versionOnly()) + pictures
    }

    private fun versionOnly(): Map<String, Any> = linkedMapOf(StyleFile.VERSION_KEY to StyleFile.VERSION.toDouble())

    private fun writePictures(
        dir: File,
        pictures: Map<String, Any>,
    ): Boolean {
        check(dir.unlinked()) { "$dir is a link or behind one" }
        val file = File(dir, SetupFiles.STYLE)
        if (pictures.isEmpty()) return file.delete()
        val wanted = versionOnly() + pictures
        if (SetupFiles.styleIn(dir) == wanted) return false
        writeAtomically(file, Toml.write(wanted).toByteArray())
        return true
    }

    @WorkerThread
    fun load(preset: String): Setup? {
        val folders = folders(preset)
        if (folders.isEmpty()) return null
        val widgetSource = folders.firstOrNull(SetupFiles::hasWidgets)
        val widgets = LinkedHashMap<String, ByteArray>()
        val fromStock = HashSet<String>()
        fun stocked(name: String) =
            stock(name)?.let {
                widgets[name] = it
                fromStock += name
            }
        if (widgetSource != null) {
            SetupFiles.references(widgetSource).forEach(::stocked)
            for ((name, bytes) in SetupFiles.widgetsIn(File(widgetSource, SetupFiles.WIDGETS))) {
                widgets[name] = bytes
                fromStock -= name
            }
        }
        SetupFiles.ALWAYS.filter { it !in widgets }.forEach(::stocked)
        return Setup(
            styleOf(preset, folders),
            folders.firstNotNullOfOrNull { File(it, SetupFiles.LAYOUT).textOrNull() },
            widgets,
            SetupFiles.EXTRAS.keys.mapNotNull { name -> folders.firstNotNullOfOrNull { File(it, name).bytesOrNull() }?.let { name to it } }.toMap(),
            fromStock,
        )
    }

    @WorkerThread
    fun save(
        preset: String,
        live: Setup,
        defaults: (String) -> ByteArray?,
    ): Boolean {
        val saved = load(preset)
        val dir = own(preset)
        val fallback = default.takeIf { it != dir }
        val fallbackExtra = { name: String -> fallback?.let { File(it, name).bytesOrNull() } ?: defaults(name) }
        val followsDefault = preset != PresetDirs.DEFAULT && !SetupFiles.hasOwnSetup(dir)
        if (followsDefault && saved != null && SetupFiles.matches(live, saved, fallbackExtra, ignoringPictures = true)) {
            return writePictures(dir, SetupFiles.pictures(live.style))
        }
        if (!followsDefault && saved != null && SetupFiles.matches(live, saved, fallbackExtra)) return false
        return writeInto(dir, live, saved.takeIf { !followsDefault }, fallbackExtra)
    }

    @WorkerThread
    fun seed(
        live: Setup,
        defaults: (String) -> ByteArray?,
    ): Boolean = !SetupFiles.hasSetup(default) && writeInto(default, live, null, defaults)

    @WorkerThread
    fun reset(
        preset: String,
        live: Setup,
        defaults: (String) -> ByteArray?,
        stamp: String,
    ): File? {
        if (!hasOwn(preset)) return null
        save(preset, live, defaults)
        val dir = own(preset)
        val pictures = SetupFiles.pictures(SetupFiles.styleIn(dir))
        val old = SetupFiles.moveToOld(dir, stamp)
        writePictures(dir, pictures)
        return old
    }

    @WorkerThread
    fun makeDefault(
        preset: String,
        live: Setup,
        defaults: (String) -> ByteArray?,
        stamp: String,
    ): File? {
        if (!hasOwn(preset)) return null
        save(preset, live, defaults)
        val dir = own(preset)
        val ownPictures = SetupFiles.pictures(SetupFiles.styleIn(dir))
        val defaultPictures = SetupFiles.pictures(SetupFiles.styleIn(default))
        check(default.unlinked()) { "$default is a link or behind one" }
        val before = SetupFiles.moveToOld(default, stamp)
        default.mkdirs()
        for (entry in SetupFiles.entriesIn(dir)) copyWithoutLinks(entry, File(default, entry.name))
        if (before != null) {
            for (name in listOf(SetupFiles.STYLE, SetupFiles.LAYOUT) + SetupFiles.EXTRAS.keys) {
                val kept = File(before, name)
                if (!File(default, name).exists()) kept.bytesOrNull()?.let { writeAtomically(File(default, name), it) }
            }
        }
        SetupFiles.styleIn(default)?.let { style ->
            writeAtomically(File(default, SetupFiles.STYLE), Toml.write(SetupFiles.withoutPictures(style) + defaultPictures).toByteArray())
        }
        val old = SetupFiles.moveToOld(dir, stamp)
        writePictures(dir, ownPictures)
        return old
    }

    private fun writeInto(
        dir: File,
        live: Setup,
        saved: Setup?,
        fallbackExtra: (String) -> ByteArray?,
    ): Boolean {
        check(dir.unlinked()) { "$dir is a link or behind one" }
        var wrote = false
        fun put(
            file: File,
            bytes: ByteArray,
        ) {
            writeAtomically(file, bytes)
            wrote = true
        }
        live.style?.let { style ->
            val against = SetupFiles.styleIn(dir) ?: saved?.style
            if (against == null || !SetupFiles.sameStyle(style, against)) {
                put(File(dir, SetupFiles.STYLE), Toml.write(StyleFile.encodePerPreset(StyleFile.perPreset(style))).toByteArray())
            }
        }
        live.layout?.let { layout ->
            val against = File(dir, SetupFiles.LAYOUT).textOrNull() ?: saved?.layout
            if (against == null || !SetupFiles.sameToml(layout, against)) put(File(dir, SetupFiles.LAYOUT), layout.toByteArray())
        }
        for ((name, bytes) in live.extras) {
            val against = File(dir, name).bytesOrNull() ?: fallbackExtra(name)
            if (against == null || !SetupFiles.sameExtra(name, bytes, against)) put(File(dir, name), bytes)
        }
        if (saved != null && !SetupFiles.hasWidgets(dir) && SetupFiles.sameWidgets(live.widgets, saved.widgets)) return wrote
        val widgetDir = File(dir, SetupFiles.WIDGETS)
        if (widgetDir.isLink()) Files.delete(widgetDir.toPath())
        val stocked = live.widgets.filter { (name, bytes) -> stock(name)?.contentEquals(bytes) == true }.keys
        for ((name, bytes) in live.widgets) {
            val file = File(widgetDir, name)
            if (name in stocked) {
                if (file.delete()) wrote = true
            } else if (file.bytesOrNull()?.contentEquals(bytes) != true) {
                put(file, bytes)
            }
        }
        for (file in SetupFiles.widgetFiles(widgetDir)) {
            if (file.name in live.widgets) continue
            val bytes = file.bytesOrNull() ?: continue
            if (SetupFiles.owned(file.name, bytes) && file.delete()) wrote = true
        }
        if (SetupFiles.references(dir) != stocked) {
            dir.mkdirs()
            SetupFiles.writeReferences(dir, stocked)
            wrote = true
        }
        return wrote
    }

    @WorkerThread
    fun retained(): Set<String> =
        presets
            .listFiles { f -> f.isDirectory }
            .orEmpty()
            .flatMap { dir -> SetupFiles.widgetFiles(File(dir, SetupFiles.WIDGETS)).map { it.name } + SetupFiles.references(dir) }
            .toSet()
}

class SetupRecord(
    private val file: File,
) {
    @WorkerThread
    fun live(): String? = Versioned.readFile(file, VERSION)?.optString(LIVE)?.ifEmpty { null }

    @WorkerThread
    fun setLive(preset: String) {
        val data = Versioned.readFile(file, VERSION) ?: JSONObject()
        if (data.optString(LIVE) == preset) return
        Versioned.writeFile(file, VERSION, data.put(LIVE, preset))
    }

    companion object {
        const val FILE = "presets.json"
        private const val VERSION = 1
        private const val LIVE = "live"
    }
}

private val WALLPAPER_KEYS = listOf(Style.BACKGROUND, Style.LOCK_WALLPAPER)

fun Style.withPreset(
    name: String,
    setup: Map<String, Any>?,
): Style = if (setup == null) withPresetName(name) else withSetupLook(setup).withPresetName(name).withSetupWallpaper(setup)

fun Style.withSetupKeys(setup: Map<String, Any>): Style = withSetupLook(setup).withSetupWallpaper(setup)

private fun Style.withSetupLook(setup: Map<String, Any>): Style {
    val keys = StyleFile.perPreset(setup)
    return StyleFile.PER_PRESET.filter { it !in WALLPAPER_KEYS }.fold(this) { acc, s -> acc.withValue(s, keys[s]) }
}

private fun Style.withSetupWallpaper(setup: Map<String, Any>): Style {
    val keys = StyleFile.perPreset(setup)
    return WALLPAPER_KEYS.filter { it.key in setup }.fold(this) { acc, s -> acc.with(s, keys[s]) }
}

@Suppress("UNCHECKED_CAST")
private fun Style.withValue(
    setting: Setting<*>,
    value: Any?,
) = this.with(setting as Setting<Any?>, value)

@WorkerThread
internal fun File.bytesOrNull(): ByteArray? = runCatching { readWithoutFollowing(this, MAX_SETUP_FILE_BYTES) }.getOrNull()

private const val MAX_SETUP_FILE_BYTES = 1 shl 20

@WorkerThread
internal fun File.textOrNull(): String? = bytesOrNull()?.let { String(it) }
