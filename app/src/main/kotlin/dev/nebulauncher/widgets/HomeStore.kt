package dev.nebulauncher.widgets

import android.content.Context
import androidx.annotation.MainThread
import androidx.core.content.edit
import dev.nebulauncher.storage.LauncherData
import dev.nebulauncher.Runtime
import dev.nebulauncher.widgets.lang.sha256Hex
import dev.nebulauncher.preset.Toml
import dev.nebulauncher.upgrade.SyncedFile
import dev.nebulauncher.upgrade.writeAtomically
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@MainThread
class HomeStore(
    context: Context,
    private val engine: WidgetEngine,
    private val runtime: Runtime,
) {
    private val dir = LauncherData.homeDir(context)
    private val layout get() = engine.layout
    private val shortcuts get() = engine.shortcuts

    private var table: Map<String, Any> = emptyMap()

    private val synced =
        SyncedFile(File(dir, FILE), File(dir, ERRORS), "home's layout") {
            table = HomeFile.encode(table, snapshot(Screen.MAIN), Screen.entries.filter { it != Screen.MAIN && layout.has(it) }.associateWith(::snapshot))
            Toml.write(table, HomeFile.HEADER)
        }

    val errors get() = synced.errors

    private val prefs = LauncherData.prefs(context)

    init {
        synced.onWritten = { text -> prefs.edit { putString(WRITTEN, hash(text)) } }
    }

    private var ready = false

    private var applying = false

    private val pending = HashMap<Screen, MutableMap<String, HomeFile.Pending>>()

    fun changed() {
        if (ready && !applying) synced.save()
    }

    suspend fun applyText(text: String) =
        withContext(Dispatchers.Main.immediate) {
            if (!ready) {
                prefs.edit { remove(WRITTEN) }
                withContext(Dispatchers.IO) {
                    synced.file.parentFile?.mkdirs()
                    writeAtomically(synced.file, text.toByteArray())
                }
                return@withContext
            }
            synced.replace(text)
            read(text, atStart = false)
        }

    suspend fun addNativeWidget(
        slot: String,
        provider: String,
        page: Int,
        screen: Screen,
    ): Boolean =
        withContext(Dispatchers.Main.immediate) {
            if (!ready) return@withContext false
            synced.flush()
            val text = runCatching { synced.file.readText() }.getOrNull() ?: return@withContext false
            val parsed = runCatching { Toml.parse(text) }.getOrNull() ?: return@withContext false
            if ("page" !in parsed) return@withContext false
            val decoded = HomeFile.decode(parsed, layout.columnsOf(Screen.MAIN), layout::columnsOf)
            if (decoded.screens.values.any { l -> l.pages.any { p -> p is TilePage && p.tiles.any { it is NativeWidgetTile && it.slot == slot } } }) return@withContext false
            val target = if (screen == Screen.MAIN) decoded.layout else decoded.screens[screen] ?: snapshot(screen)
            val pages = target.pages.toMutableList()
            val at = HomeFile.numbers(pages).indexOf(page)
            val tile = NativeWidgetTile(slot, provider)
            val entry = pages.getOrNull(at)
            if (entry is TilePage) pages[at] = entry.copy(tiles = entry.tiles + tile) else pages += TilePage(listOf(tile))
            val updated = target.copy(pages = pages)
            val screens = decoded.screens.toMutableMap()
            if (screen == Screen.MAIN) {
                applyText(Toml.write(HomeFile.encode(parsed, updated, screens), HomeFile.HEADER))
            } else {
                screens[screen] = updated
                applyText(Toml.write(HomeFile.encode(parsed, decoded.layout, screens), HomeFile.HEADER))
            }
            true
        }

    fun widgetsLoaded(names: Collection<String>) {
        if (pending.isEmpty()) return
        val placed = HashSet<String>()
        applying = true
        try {
            for ((screen, tiles) in pending) {
                for (name in names) {
                    val tile = tiles.remove(name) ?: continue
                    val spec = engine.specs.firstOrNull { it.file.name == name }?.takeIf { engine.onHome(it) && it.isFace == tile.face } ?: continue
                    engine.moveToPage(WidgetItem(spec), tile.page, screen)
                    placed += name
                    if (tile.face) continue
                    val cols = layout.columnsOf(screen)
                    val taken = engine.itemsByPageOn(screen)[tile.page].orEmpty().filter { it.key != name }.mapNotNull { other -> layout.cell(other.key, screen)?.let { if (other.resizable) it else it.copy(w = 1, h = 1) } }
                    val cell = HomeFile.pendingCell(tile, sizeOf(name, screen, mapOf(name to spec), cols), cols, taken)
                    if (cell == null) layout.clearCell(name, screen) else layout.set(name, cell, screen)
                }
            }
            pending.values.removeAll { it.isEmpty() }
            if (placed.isNotEmpty()) layout.save()
        } finally {
            applying = false
        }
        if (placed.isNotEmpty()) synced.drop { problem -> placed.any { problem.endsWith(": $it$MISSING") } }
    }

    suspend fun settle() = synced.settle()

    suspend fun flush() = withContext(Dispatchers.Main.immediate) { synced.flush() }

    fun loaded() {
        if (ready) return
        val text = synced.open()
        ready = true
        when {
            text == null -> synced.create()
            hash(text) == prefs.getString(WRITTEN, null) -> {
                table = runCatching { Toml.parse(text) }.getOrDefault(emptyMap())
                synced.setProblems(emptyList())
                if ("page" in table) {
                    val decoded = HomeFile.decode(table, layout.columnsOf(Screen.MAIN), layout::columnsOf)
                    engine.nativeWidgets.sync(engine.nativeWidgets.owner(), decoded.screens, prune = decoded.problems.isEmpty())
                }
                synced.save()
            }
            else -> read(text, atStart = true)
        }
        synced.start { read(it, atStart = false) }
    }

    private fun read(
        text: String,
        atStart: Boolean,
    ) {
        if (text.isBlank()) {
            synced.readable = true
            synced.setProblems(emptyList())
            table = emptyMap()
            synced.save()
            return
        }
        val parsed =
            try {
                Toml.parse(text)
            } catch (e: Toml.Error) {
                synced.readable = false
                synced.setProblems(listOf("$FILE ${e.message}; nothing in it was applied, and moving things on home won't save it until it's fixed"))
                return
            }
        synced.readable = true
        table = parsed
        if ("page" !in parsed) {
            synced.setProblems(listOf("$FILE: no [[page]]; home stays as it is"))
            return
        }
        val decoded = HomeFile.decode(parsed, layout.columnsOf(Screen.MAIN), layout::columnsOf)
        val problems = ArrayList(decoded.problems)
        engine.nativeWidgets.sync(engine.nativeWidgets.owner(), decoded.screens, prune = problems.isEmpty())
        val loaded = engine.specs.mapTo(HashSet()) { it.file.name }
        pending.clear()
        pending[Screen.MAIN] = HomeFile.unresolved(decoded.layout, loaded::contains).toMutableMap()
        for ((screen, section) in decoded.screens) if (screen != Screen.MAIN) pending[screen] = HomeFile.unresolved(section, loaded::contains).toMutableMap()
        val gone = apply(decoded.layout, problems)
        for (screen in Screen.entries) {
            if (screen == Screen.MAIN) continue
            val section = decoded.screens[screen]
            if (section != null) applyOn(screen, section, problems) else if (layout.has(screen)) layout.reset(screen)
        }
        if (atStart && gone) problems.removeAll { it.endsWith(MISSING) }
        synced.setProblems(problems)
        if ((atStart && gone) || decoded.screens.any { (screen, l) -> l.columns != layout.columnsOf(screen) }) synced.save()
    }

    private fun snapshot(screen: Screen): HomeLayout {
        val pages = ArrayList<PageEntry>()
        val byPage = engine.itemsByPageOn(screen)
        for (page in byPage.keys.sorted()) {
            val items = byPage.getValue(page)
            for (item in items) if (item is WidgetItem && item.isFace) pages += FacePage(item.key)
            val tiles =
                items
                    .filterNot { it.isFace }
                    .sortedWith(compareBy({ layout.cell(it.key, screen)?.y ?: Int.MAX_VALUE }, { layout.cell(it.key, screen)?.x ?: Int.MAX_VALUE }))
                    .map { item ->
                        val cell = layout.cell(item.key, screen)
                        when (item) {
                            is WidgetItem -> WidgetTile(item.key, cell)
                            is Shortcut -> AppTile(fileKey(item.key), cell)
                            is Folder -> FolderTile(item.name, item.apps.map { fileKey(it.key) }, cell)
                            is NativeWidgetItem -> NativeWidgetTile(item.slot, item.provider, cell)
                        }
                    }
            if (tiles.isNotEmpty()) pages += TilePage(tiles)
        }
        return HomeLayout(layout.columnsOf(screen), pages)
    }

    private fun applyOn(
        screen: Screen,
        section: HomeLayout,
        problems: MutableList<String>,
    ) {
        val numbers = HomeFile.numbers(section.pages)
        val cols = layout.columnsOf(screen)
        val onHome = engine.itemsByPageOn(Screen.MAIN).values.flatten().associateBy { it.key }
        val specs = engine.specs.filter(engine::onHome).associateBy { it.file.name }
        val placed = HashSet<String>()
        val moves = ArrayList<Pair<HomeItem, Int>>()
        val cells = HashMap<String, Cell?>()
        val prefix = "${screen.key}."

        fun item(
            tile: Tile,
            where: String,
        ): HomeItem? {
            val key =
                when (tile) {
                    is WidgetTile -> tile.file
                    is AppTile -> shortcutKey(tile.app)
                    is FolderTile -> tile.apps.firstNotNullOfOrNull(::shortcutKey)?.let { first -> shortcuts.items.firstOrNull { it.key == first }?.folder }
                    is NativeWidgetTile -> null
                }
            val item = key?.let(onHome::get)
            return when {
                item == null -> null.also { problems += "$where: ${(tile as? WidgetTile)?.file ?: (tile as? AppTile)?.app ?: "the folder"} isn't on home; the pages at the top put things on home" }
                !placed.add(item.key) -> null.also { problems += "$where: ${item.key} is on this screen already; left out here" }
                else -> item
            }
        }

        section.pages.forEachIndexed { i, entry ->
            val page = numbers[i]
            val where = "${prefix}page ${i + 1}"
            when (entry) {
                is FacePage -> {
                    val item = item(WidgetTile(entry.file), where) ?: return@forEachIndexed
                    if (!item.isFace) problems += "$where: ${entry.file} isn't a face; write it as a tile" else moves += item to page
                }
                is TilePage -> {
                    val taken = ArrayList<Cell>()
                    entry.tiles.forEachIndexed { j, tile ->
                        val at = "$where, tile ${j + 1}"
                        if (tile is NativeWidgetTile) {
                            val placement = engine.nativeWidgets.placements.firstOrNull { it.screen == screen && it.slot == tile.slot && it.provider == tile.provider }
                            if (placement == null) {
                                problems += "$at: ${tile.slot} isn't a native widget of this preset; left out here"
                                return@forEachIndexed
                            }
                            val item = engine.nativeItem(placement, page)
                            if (!placed.add(item.key)) {
                                problems += "$at: ${tile.slot} is on this screen already; left out here"
                                return@forEachIndexed
                            }
                            val size = item.size ?: (cols / 2 to 3)
                            val fitted =
                                tile.cell?.let { HomeFile.fitted(it, size, section.columns, cols, true) }?.let { clampCellSize(it, item.minSize, item.maxSize, cols) }
                            moves += item to page
                            cells[item.key] = cell(fitted, size, section.columns, cols, true, taken, at, problems)
                            return@forEachIndexed
                        }
                        val item = item(tile, at) ?: return@forEachIndexed
                        if (item.isFace) {
                            problems += "$at: ${item.key} is a face; write it as a page, face = \"${item.key}\""
                            return@forEachIndexed
                        }
                        moves += item to page
                        cells[item.key] = cell(tile.cell, sizeOf(item.key, screen, specs, cols), section.columns, cols, item.resizable, taken, at, problems)
                    }
                }
            }
        }

        applying = true
        try {
            for ((item, page) in moves) if (layout.page(item.key, screen) != page) engine.moveToPage(item, page, screen)
            for ((key, cell) in cells) if (cell == null) layout.clearCell(key, screen) else layout.set(key, cell, screen)
            layout.save()
        } finally {
            applying = false
        }
    }

    private fun apply(
        file: HomeLayout,
        problems: MutableList<String>,
    ): Boolean {
        val numbers = HomeFile.numbers(file.pages)
        val specs = engine.specs.filter(engine::onHome).associateBy { it.file.name }
        val cols = layout.columnsOf(Screen.MAIN)
        var gone = false
        val placed = HashSet<String>()
        val widgets = ArrayList<Pair<WidgetSpec, Int>>()
        val apps = ArrayList<Shortcut>()
        val folders = ArrayList<FolderEntry>()
        val natives = ArrayList<Pair<HomeItem, Int>>()
        val cells = HashMap<String, Cell?>()
        val known = shortcuts.items.associateBy { it.key }

        fun widget(
            name: String,
            page: Int,
            face: Boolean,
            where: String,
        ): Boolean {
            val spec = specs[name]
            when {
                spec == null -> {
                    gone = true
                    problems += "$where: $name$MISSING"
                }
                spec.isFace != face -> problems += if (face) "$where: $name isn't a face; write it as a tile" else "$where: $name is a face; write it as a page, face = \"$name\""
                !placed.add(name) -> problems += "$where: $name is on home already; left out here"
                else -> {
                    widgets += spec to page
                    return true
                }
            }
            return false
        }

        fun app(
            name: String,
            page: Int,
            folder: String?,
            where: String,
        ): Shortcut? {
            val key = shortcutKey(name)
            val app = key?.let { known[it] ?: newShortcut(it) }
            return when {
                app == null -> null.also { problems += "$where: $name isn't an app on this phone; see the drawer" }
                !placed.add(app.key) -> null.also { problems += "$where: $name is on home already; left out here" }
                else -> app.copy(page = page, folder = folder).also { apps += it }
            }
        }

        val claimedFolders = HashSet<String>()
        file.pages.forEachIndexed { i, entry ->
            val page = numbers[i]
            val where = "page ${i + 1}"
            when (entry) {
                is FacePage -> widget(entry.file, page, face = true, where)
                is TilePage -> {
                    val taken = ArrayList<Cell>()
                    entry.tiles.forEachIndexed { j, tile ->
                        val at = "$where, tile ${j + 1}"
                        val key: String
                        val size: Pair<Int, Int>
                        var sourceCell = tile.cell
                        when (tile) {
                            is WidgetTile -> {
                                if (!widget(tile.file, page, face = false, at)) return@forEachIndexed
                                key = tile.file
                                size = sizeOf(key, Screen.MAIN, specs, cols)
                            }
                            is NativeWidgetTile -> {
                                val placement = engine.nativeWidgets.placements.firstOrNull { it.screen == Screen.MAIN && it.slot == tile.slot && it.provider == tile.provider }
                                if (placement == null) {
                                    problems += "$at: ${tile.slot} isn't a native widget of this preset; left out here"
                                    return@forEachIndexed
                                }
                                val item = engine.nativeItem(placement, page)
                                if (!placed.add(item.key)) {
                                    problems += "$at: ${tile.slot} is on home already; left out here"
                                    return@forEachIndexed
                                }
                                natives += item to page
                                key = item.key
                                size = item.size ?: (cols / 2 to 3)
                                sourceCell =
                                    sourceCell?.let { HomeFile.fitted(it, size, file.columns, cols, true) }?.let { clampCellSize(it, item.minSize, item.maxSize, cols) }
                            }
                            is AppTile -> {
                                key = app(tile.app, page, null, at)?.key ?: return@forEachIndexed
                                size = 1 to 1
                            }
                            is FolderTile -> {
                                val first = tile.apps.firstNotNullOfOrNull(::shortcutKey)
                                val folder = claimFolder(first?.let { known[it] }?.folder, claimedFolders) { "folder:" + System.currentTimeMillis().toString(36) + "-$i-$j" }
                                val members = tile.apps.mapNotNull { app(it, page, folder, at) }
                                if (members.isEmpty()) return@forEachIndexed
                                folders += FolderEntry(folder, page, tile.name)
                                key = folder
                                size = 1 to 1
                            }
                        }
                        if (key in cells) return@forEachIndexed
                        cells[key] = cell(sourceCell, size, file.columns, cols, tile is WidgetTile || tile is NativeWidgetTile, taken, at, problems)
                    }
                }
            }
        }

        applying = true
        try {
            for ((spec, page) in widgets) if (layout.page(spec.file.name, Screen.MAIN) != page) engine.moveToPage(WidgetItem(spec), page, Screen.MAIN)
            for ((item, page) in natives) if (layout.page(item.key, Screen.MAIN) != page) engine.moveToPage(item, page, Screen.MAIN)
            shortcuts.replace(apps, folders)
            for ((key, cell) in cells) if (cell == null) layout.clearCell(key, Screen.MAIN) else layout.set(key, cell, Screen.MAIN)
            layout.save()
        } finally {
            applying = false
        }
        return gone
    }

    private fun sizeOf(
        key: String,
        screen: Screen,
        specs: Map<String, WidgetSpec>,
        cols: Int,
    ): Pair<Int, Int> = layout.cell(key, screen)?.let { it.w to it.h } ?: specs[key]?.size ?: (cols / 2 to 3)

    private fun cell(
        cell: Cell?,
        size: Pair<Int, Int>,
        from: Int,
        to: Int,
        resizable: Boolean,
        taken: MutableList<Cell>,
        at: String,
        problems: MutableList<String>,
    ): Cell? {
        val c = cell?.let { HomeFile.fitted(it, size, from, to, resizable) }
        return when {
            c == null -> null
            c.x + c.w > to -> null.also { problems += "$at: off the grid's $to columns; it took the first free spot" }
            taken.any { it.overlaps(c) } -> null.also { problems += "$at: overlaps a tile before it; it took the first free spot" }
            else -> c.also { taken += it }
        }
    }

    private fun fileKey(key: String): String {
        if (!key.startsWith(APP)) return key
        val app = key.removePrefix(APP)
        if ('@' in app) return app
        val pkg = app.substringBefore('/')
        val drawer = runtime.androidApps.apps.filter { it.profile == null && it.component.packageName == pkg }
        return if (drawer.size == 1 && drawer[0].key == app) pkg else app
    }

    private fun shortcutKey(name: String): String? {
        val n = name.trim()
        if (PREFIXES.any { n.startsWith(it) }) return n
        if ('/' in n) return APP + n
        runtime.androidApps.apps.firstOrNull { it.profile == null && it.component.packageName == n }?.let { return APP + it.key }
        return shortcuts.items.firstOrNull { it.key.startsWith(APP) && it.profile == null && it.component?.packageName == n }?.key
    }

    private fun newShortcut(key: String): Shortcut? =
        when {
            key.startsWith(APP) -> runtime.androidApps.apps.firstOrNull { APP + it.key == key }?.let { Shortcut(key, 1, it.label, component = it.component, profile = it.profile) }
            key.startsWith(LINUX) -> runtime.linuxApps.apps.firstOrNull { LINUX + it.id == key }?.let { Shortcut(key, 1, it.name, linux = it) }
            key.startsWith(OWL) -> engine.specs.app(key.removePrefix(OWL))?.let { Shortcut(key, 1, it.name, owl = it.file.name) }
            key.startsWith(SHORTCUT) ->
                runtime.androidApps.shortcuts.firstOrNull { SHORTCUT + it.key == key }?.let {
                    Shortcut(key, 1, it.label, profile = it.profile, androidShortcut = it.ref)
                }
            else -> null
        }

    companion object {
        internal fun claimFolder(
            current: String?,
            claimed: MutableSet<String>,
            fresh: () -> String,
        ): String = (current?.takeIf { it !in claimed } ?: fresh()).also { claimed += it }

        const val FILE = "layout.toml"
        const val ERRORS = "errors.txt"

        const val GUEST_DIR = ".config/nebulauncher/home"

        private const val WRITTEN = "home_layout_written"
        private const val MISSING = " isn't in widgets/; left out"
        private const val APP = "app:"
        private const val LINUX = "linux:"
        private const val OWL = "owl:"
        private const val SHORTCUT = "shortcut:"
        private val PREFIXES = listOf(APP, LINUX, OWL, SHORTCUT)
    }

    private fun hash(text: String) = sha256Hex(text.toByteArray())
}
