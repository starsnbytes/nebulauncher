package dev.nebulauncher.widgets

import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import dev.nebulauncher.widgets.lang.sha256Hex
import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.FileObserver
import android.util.Log
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.nebulauncher.system.FolderWatches
import dev.nebulauncher.system.AppLanguage
import dev.nebulauncher.storage.LauncherData
import dev.nebulauncher.Runtime
import dev.nebulauncher.linux.Agent
import dev.nebulauncher.linux.Proot
import dev.nebulauncher.linux.pacmanInstall
import dev.nebulauncher.linux.runJob
import dev.nebulauncher.ui.Palette
import dev.nebulauncher.preset.PresetStore
import dev.nebulauncher.preset.Style
import dev.nebulauncher.preset.StyleStore
import dev.nebulauncher.preset.WallpaperPlace
import dev.nebulauncher.preset.wallpaperState
import dev.nebulauncher.ui.LauncherStyle
import dev.nebulauncher.upgrade.Managed
import dev.nebulauncher.upgrade.Policy
import dev.nebulauncher.upgrade.folderWithoutLink
import dev.nebulauncher.upgrade.isLink
import dev.nebulauncher.upgrade.readWithoutFollowing
import dev.nebulauncher.upgrade.writeAtomically
import dev.nebulauncher.widgets.lang.CompileError
import dev.nebulauncher.widgets.lang.Compiler
import dev.nebulauncher.widgets.lang.Json
import dev.nebulauncher.widgets.lang.OwlKind
import dev.nebulauncher.widgets.lang.Program
import dev.nebulauncher.widgets.lang.Source
import dev.nebulauncher.widgets.lang.textsLanguage
import dev.nebulauncher.widgets.sharing.Shared
import dev.nebulauncher.widgets.runtime.WidgetInstance
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.File
import dev.nebulauncher.widgets.render.Previews

class WidgetSpec(
    val file: File,
    val name: String,
    val page: Int,
    val order: Int,
    val program: Program?,
    val error: String? = null,
    val size: Pair<Int, Int>? = null,
    val minSize: Pair<Int, Int> = 1 to 1,
    val stamp: Long = 0,
    val kind: OwlKind = OwlKind.Widget,
) {
    val isFace get() = kind == OwlKind.Face

    fun onPage(page: Int) = WidgetSpec(file, name, page, order, program, error, size, minSize, stamp, kind)
}

fun List<WidgetSpec>.app(file: String) = firstOrNull { it.file.name == file && it.kind == OwlKind.App }

enum class BarFile { BuiltIn, Shown, Missing, NotABar, Broken, NeedsLinux }

fun List<WidgetSpec>.barFile(
    file: String?,
    linux: Boolean,
): Pair<BarFile, WidgetSpec?> {
    if (file == null) return BarFile.BuiltIn to null
    val spec = firstOrNull { it.file.name == file } ?: return BarFile.Missing to null
    return when {
        spec.kind != OwlKind.Bar -> BarFile.NotABar
        spec.program == null -> BarFile.Broken
        !linux && spec.program.needsLinux -> BarFile.NeedsLinux
        else -> BarFile.Shown
    } to spec
}

class WidgetEngine(
    private val context: Context,
    private val proot: Proot,
    private val runtime: Runtime,
) {
    val dir = LauncherData.widgetsDir(context)
    private val errorDir get() = File(dir, ".errors")

    private val checkDir get() = File(dir, ".check")

    private val inboxDir get() = File(dir, ".inbox")

    private val previewDir get() = File(dir, ".preview")

    private val hashes = java.util.concurrent.ConcurrentHashMap<String, String>()

    private val stateDir = File(context.filesDir, "widget-state")
    private val pickedDir = File(context.filesDir, "widget-picked")
    private val retired = RetiredWidgets(File(context.filesDir, RetiredWidgets.FILE))
    private val stateIo = Dispatchers.IO.limitedParallelism(1)

    var retainedNames: () -> Set<String> = { emptySet() }
    private val limits by lazy { BuildLimits.of(context) }
    val specs = mutableStateListOf<WidgetSpec>()
    private val instances = mutableStateMapOf<String, WidgetInstance>()
    val layout = WidgetLayout(context)
    val shortcuts = Shortcuts(context, layout)
    val nativeWidgets = NativeWidgets(context, runtime)

    var gridGeometry by mutableStateOf<Triple<Float, Float, Int>?>(null)
        private set

    fun gridMeasured(
        cellWidth: Float,
        cellHeight: Float,
        gap: Int,
    ) {
        val next = Triple(cellWidth, cellHeight, gap)
        if (gridGeometry != next) gridGeometry = next
    }

    val home =
        HomeStore(context, this, runtime).also { home ->
            layout.onSave = home::changed
            shortcuts.onSave = home::changed
        }
    internal val scope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main + CoroutineExceptionHandler { _, e -> Log.e("widgets", "a widget's job failed", e) })
    private val services = WidgetServices(context, proot, runtime, scope)
    private val stateFiles = WidgetStateFiles(stateDir, pickedDir, scope)

    var launcherAction by services::launcherAction

    internal var appHandlers by services::appHandlers

    var view by services::view

    val airpods get() = services.airpods
    val surroundings get() = services.surroundings

    val volume get() = services.volume

    val modes get() = services.modes

    val calls get() = services.calls

    val sms get() = services.sms

    val media get() = services.media

    private val autoInstall = HashSet<String>()

    val missing = mutableStateMapOf<String, List<String>>()

    val installs = mutableStateMapOf<String, Install>()

    sealed interface Install {
        data object Running : Install

        data class Failed(
            val log: String,
        ) : Install
    }

    /** Android replacing the home activity can deliver the old one's onStop after the new one's onStart: a count, not a flag. */
    private var started by mutableIntStateOf(0)

    val visible get() = started > 0

    fun homeStarted() {
        started++
        if (loaded) scope.launch { loadMissedEdits() }
    }

    private suspend fun loadMissedEdits() {
        val known = specs.associate { it.file.name to it.stamp }
        val onDisk = withContext(Dispatchers.IO) { widgetFiles().associate { it.name to it.lastModified() } }
        if (onDisk == known) return
        watch?.close()
        watch = watchWidgets()
        changes.trySend(true)
    }

    private fun watchWidgets() =
        FolderWatches.ofApp.watch(dir) { event, name ->
            if (event != FileObserver.MODIFY && name != null && name.endsWith(".owl")) changes.trySend(true)
        }

    fun homeStopped() {
        started = (started - 1).coerceAtLeast(0)
    }

    var linux by mutableStateOf(false)
        private set

    fun linuxChanged(on: Boolean) {
        if (linux == on) return
        linux = on
        if (!on) {
            missing.clear()
            installs.clear()
        }
        changes.trySend(false)
    }

    fun waitsForLinux(spec: WidgetSpec) = !linux && spec.program?.needsLinux == true

    var openScreen by mutableStateOf<String?>(null)

    /** Where [name]'s `persist` values are kept: `{"v":1,"savedAt":…,"values":{…}}` (PersistedValues). */
    fun persistedFile(name: String) = stateFiles.saved(name)

    private fun secretFile(name: String) = File(stateDir, "$name.secret")

    fun isApp(name: String) = instances[name]?.program?.kind == OwlKind.App

    fun appInstance(name: String): Pair<WidgetSpec, WidgetInstance>? {
        val spec = specs.app(name) ?: return null
        return instances[name]?.takeIf { it.program.kind == OwlKind.App }?.let { spec to it }
    }

    private val shownApps = mutableStateMapOf<String, Int>()

    fun appStarted(name: String) {
        shownApps[name] = (shownApps[name] ?: 0) + 1
    }

    fun appStopped(name: String) {
        val n = (shownApps[name] ?: 0) - 1
        if (n > 0) shownApps[name] = n else shownApps.remove(name)
    }

    val appCloses = MutableSharedFlow<String>(extraBufferCapacity = 4)

    fun apps(): List<WidgetSpec> = specs.filter { it.kind == OwlKind.App && it.program != null && !waitsForLinux(it) }

    fun panels(): List<WidgetSpec> = specs.filter { it.kind == OwlKind.Panel && it.file.name != STOCK_DRAWER }

    fun drawerPanel(): String? = listOf(LauncherStyle.style[Style.SWIPE_UP], DRAWER, STOCK_DRAWER).firstOrNull { panelInstance(it) != null }

    fun panelInstance(name: String): Pair<WidgetSpec, WidgetInstance>? {
        val spec = specs.firstOrNull { it.file.name == name && it.kind == OwlKind.Panel } ?: return null
        if (waitsForLinux(spec)) return null
        return instances[name]?.takeIf { it.program.kind == OwlKind.Panel }?.let { spec to it }
    }

    var shownPanels by mutableStateOf(emptySet<String>())

    val panelCloses = MutableSharedFlow<String>(extraBufferCapacity = 4)

    private fun gesturePanels() = setOfNotNull(drawerPanel(), LauncherStyle.style[Style.SWIPE_DOWN])

    fun keybarInstance(): WidgetInstance? =
        listOf(LauncherStyle.style[Style.KEYBAR_FILE], KEYBAR, STOCK_KEYBAR).distinct().firstNotNullOfOrNull { name -> specs.firstOrNull { it.file.name == name && it.kind == OwlKind.Keybar }?.let(::instance) }

    private var keybarShown by mutableIntStateOf(0)

    fun keybarShown(shown: Boolean) {
        keybarShown += if (shown) 1 else -1
    }

    private var barShown by mutableIntStateOf(0)

    fun barShown(shown: Boolean) {
        barShown += if (shown) 1 else -1
    }

    fun stripSpec(): WidgetSpec? =
        listOf(LauncherStyle.style[Style.STRIP_FILE], STRIP, STOCK_STRIP).distinct().firstNotNullOfOrNull { name -> specs.firstOrNull { it.file.name == name && it.kind == OwlKind.Strip && it.program != null } }

    fun stripInstance(): WidgetInstance? = stripSpec()?.let(::instance)

    fun barFile(): Pair<BarFile, WidgetSpec?> = specs.barFile(LauncherStyle.style[Style.BAR_FILE], linux)

    fun barSpec(): WidgetSpec? = barFile().takeIf { it.first == BarFile.Shown }?.second

    fun barInstance(): WidgetInstance? = barSpec()?.let(::instance)

    var stripVertical by mutableStateOf(false)

    private val stripPrefs = LauncherData.prefs(context)

    var stripHeightPx by mutableIntStateOf(stripPrefs.getInt(STRIP_HEIGHT, -1))
        private set
    var stripWidthPx by mutableIntStateOf(stripPrefs.getInt(STRIP_WIDTH, -1))
        private set

    fun stripMeasured(
        vertical: Boolean,
        px: Int,
    ) {
        if (px == if (vertical) stripWidthPx else stripHeightPx) return
        if (vertical) stripWidthPx = px else stripHeightPx = px
        stripPrefs.edit { putInt(if (vertical) STRIP_WIDTH else STRIP_HEIGHT, px) }
    }

    fun onHome(spec: WidgetSpec) = spec.kind == OwlKind.Widget || spec.kind == OwlKind.Face

    fun screenInstance(): Pair<WidgetSpec, WidgetInstance>? {
        val name = openScreen ?: return null
        val spec = specs.firstOrNull { it.file.name == name } ?: return null
        return instance(spec)?.takeIf { it.program.screen != null }?.let { spec to it }
    }

    var activePage by mutableIntStateOf(1)

    fun setPage(
        fileName: String,
        page: Int,
    ) = layout.setPage(fileName, page)

    fun show(screen: Screen) {
        val seeding = screen == Screen.UNFOLDED && loaded && !layout.has(screen)
        if (seeding) seedUnfoldedScreen()
        if (layout.screen == screen) {
            if (seeding) repage()
            return
        }
        layout.show(screen)
        repage()
    }

    private fun seedUnfoldedScreen() {
        val main = itemsByPageOn(Screen.MAIN).values.flatten()
        val minWidth = main.associate { it.key to it.minSize.first }
        val seed =
            seedUnfolded(
                main.map { Triple(it.key, it.page, layout.cell(it.key, Screen.MAIN)) },
                layout.columnsOf(Screen.MAIN),
                layout.columnsOf(Screen.UNFOLDED),
            ) { minWidth[it] ?: 1 }
        layout.seed(Screen.UNFOLDED, seed)
    }

    private fun repage() {
        for (i in specs.indices) {
            val spec = specs[i]
            val page = layout.pageOn(spec.file.name, spec.program?.page ?: if (spec.isFace) FACE_PAGE else 1)
            if (spec.page != page) specs[i] = spec.onPage(page)
        }
    }

    fun placedOnPhone(item: HomeItem) = item !is WidgetItem || layout.page(item.key) != null

    fun moveToFreePage(item: HomeItem): Int {
        val page =
            if (item.isFace && item.page <= FACE_PAGE) {
                newFacePage()
            } else {
                pages.firstOrNull { it > item.page && layout.claim(item, itemsOn(it)) } ?: ((pages.maxOrNull() ?: 1) + 1)
            }
        moveToPage(item, page)
        return page
    }

    fun newFacePage() = minOf(pages.minOrNull() ?: 1, FACE_PAGE + 1) - 1

    fun arrangePages(order: List<Int>) {
        if (!loaded || order.sorted() != pages) return
        val first = order.indexOfFirst { p -> itemsOn(p).any { !it.isFace } }.let { if (it < 0) order.size else it }
        val moves = order.mapIndexed { i, p -> itemsOn(p) to i - first + 1 }
        for ((items, to) in moves) for (item in items) if (item.page != to) moveToPage(item, to)
    }

    fun removePage(page: Int) {
        if (!loaded) return
        for (item in itemsOn(page)) {
            when (item) {
                is WidgetItem -> removeWidget(item.spec)
                is Shortcut, is Folder -> shortcuts.remove(item.key)
                is NativeWidgetItem -> nativeWidgets.remove(item.slot)
            }
            layout.remove(item.key)
        }
        arrangePages(pages)
    }

    fun moveToPage(
        item: HomeItem,
        page: Int,
        screen: Screen = layout.screen,
    ) {
        when (item) {
            is WidgetItem -> if (screen == layout.screen) placeOnPage(item.key, page) else layout.setPage(item.key, page, screen)
            is Shortcut, is Folder -> shortcuts.move(item.key, page, screen)
            is NativeWidgetItem -> layout.setPage(item.key, page, screen)
        }
    }

    fun placeOnPage(
        fileName: String,
        page: Int,
    ) {
        setPage(fileName, page)
        val i = specs.indexOfFirst { it.file.name == fileName }
        if (i >= 0) specs[i] = specs[i].onPage(page)
    }

    private fun agentWidgetFile(agent: Agent) = "$AGENT_PREFIX${agent.bin}.owl"

    fun isAgentWidget(spec: WidgetSpec) = spec.file.name.startsWith(AGENT_PREFIX)

    private val bundledFiles by lazy {
        listOf("widgets", "widgets/examples").flatMap { context.assets.list(it).orEmpty().filter { n -> n.endsWith(".owl") } }.toSet()
    }

    fun isOwnWidget(spec: WidgetSpec): Boolean {
        val name = spec.file.name
        return name !in bundledFiles && !isAgentWidget(spec) && !name.startsWith(TERMINAL_PREFIX) && !name.startsWith(Shared.FILE_PREFIX)
    }

    @WorkerThread
    fun write(
        name: String,
        bytes: ByteArray,
    ) {
        writeWidget(dir, name, bytes)
        changes.trySend(true)
    }

    fun hasAgentWidget(agent: Agent) = specs.any { it.file.name == agentWidgetFile(agent) }

    suspend fun addAgentWidget(
        agent: Agent,
        page: Int,
    ) = withContext(Dispatchers.IO) {
        val name = agentWidgetFile(agent)
        setPage(name, page)
        write(name, agentWidget(agent).toByteArray())
    }

    suspend fun addTerminalWidget(page: Int) =
        withContext(Dispatchers.IO) {
            val name = TERMINAL_PREFIX + System.currentTimeMillis().toString(36) + ".owl"
            setPage(name, page)
            write(name, context.assets.open("widgets/$TERMINAL_ASSET").use { it.readBytes() })
        }

    fun sharedWidgetIsSame(shared: Shared): Boolean? =
        runCatching { readWithoutFollowing(File(dir, shared.fileName), MAX_OWL_BYTES)?.let { String(it) == shared.text } }.getOrDefault(false)

    suspend fun addSharedWidget(
        shared: Shared,
        page: Int,
    ) = withContext(Dispatchers.IO) {
        val name = shared.fileName
        if (!File(dir, name).exists()) setPage(name, if (OwlKind.of(shared.text) == OwlKind.Face) newFacePage() else page)
        installDependenciesWhenLoaded(name)
        write(name, shared.text.toByteArray())
    }

    suspend fun saveForReview(shared: Shared): String =
        withContext(Dispatchers.IO) {
            writeAtomically(File(folderWithoutLink(File(dir, ".review")), shared.fileName), shared.forReview.toByteArray())
            ".review/${shared.fileName}"
        }

    fun installDependenciesWhenLoaded(fileName: String) {
        autoInstall += fileName
    }

    fun removeWidget(spec: WidgetSpec) {
        runCatching { spec.file.renameTo(File(folderWithoutLink(File(dir, ".removed")), spec.file.name)) }
            .onFailure { Log.w("widgets", "can't move ${spec.file.name} to .removed", it) }
        instances.remove(spec.file.name)?.let(stateFiles::stop)
        if (spec.kind == OwlKind.App) dropAppTasks(setOf(spec.file.name))
        if (openScreen == spec.file.name) openScreen = null
        shortcuts.removeOwl(spec)
        specs.remove(spec)
        forget(spec.file.name)
    }

    /** Android keeps the Recents card of an app in the background until it's opened again. */
    private fun dropAppTasks(names: Set<String>) {
        val hidden = names.filter { (shownApps[it] ?: 0) == 0 }
        if (hidden.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            runCatching {
                for (task in context.getSystemService(android.app.ActivityManager::class.java).appTasks) {
                    val data = runCatching { task.taskInfo?.baseIntent?.data }.getOrNull() ?: continue
                    if (data.scheme == "owl" && data.schemeSpecificPart in hidden) runCatching { task.finishAndRemoveTask() }
                }
            }
        }
    }

    private fun forget(fileName: String) {
        layout.remove(fileName)
        if (retired.take(fileName) != null) saveRetired()
        stateFiles.forget(fileName)
        dropOutputs(fileName)
    }

    private fun retire(names: Collection<String>) {
        if (names.isEmpty()) return
        val now = System.currentTimeMillis()
        for (name in names) {
            val places =
                Screen.entries.mapNotNull { screen ->
                    val page = layout.page(name, screen)
                    val cell = layout.cell(name, screen)
                    if (page == null && cell == null) null else screen to RetiredWidgets.Place(page, cell, layout.columnsOf(screen))
                }.toMap()
            retired.retire(name, now, places)
            dropOutputs(name)
        }
        layout.remove(names)
        saveRetired()
    }

    private fun restoreRetired(returning: Map<String, RetiredWidgets.Entry>) {
        if (returning.isEmpty()) return
        repage()
        for ((name, entry) in returning) {
            for ((screen, place) in entry.places) {
                val items = itemsByPageOn(screen).values.flatten()
                val item = items.firstOrNull { it.key == name } ?: continue
                if (item.isFace) continue
                val taken =
                    items.filter { it.page == item.page && it.key != name }
                        .mapNotNull { other -> layout.cell(other.key, screen)?.let { if (other.resizable) it else it.copy(w = 1, h = 1) } }
                RetiredWidgets.cellOn(place, layout.columnsOf(screen), item.minSize.first, taken)?.let { layout.set(name, it, screen) }
            }
        }
        layout.save()
    }

    private fun dropExpiredRetired() {
        scope.launch {
            val kept = withContext(Dispatchers.IO) { retainedNames() }
            val gone = retired.expire(System.currentTimeMillis() - RetiredWidgets.KEPT_MS) { it in kept }
            if (gone.isEmpty()) return@launch
            saveRetired()
            gone.forEach(stateFiles::forget)
        }
    }

    private fun saveRetired() {
        val text = retired.text()
        scope.launch(stateIo) { runCatching { retired.write(text) }.onFailure { Log.w("widgets", "can't save the retired widgets", it) } }
    }

    private fun dropOutputs(name: String) {
        hashes.remove(name)
        writeError(File(dir, name), null)
        scope.launch(errorWriter) {
            runCatching {
                File(folderWithoutLink(checkDir), "$name.txt").delete()
                File(folderWithoutLink(previewDir), "$name.png").delete()
                File(previewDir, "$name.screen.png").delete()
            }
        }
    }

    fun itemsOn(page: Int): List<HomeItem> = itemsByPage[page].orEmpty()

    fun itemsByPageOn(screen: Screen): Map<Int, List<HomeItem>> {
        if (screen == layout.screen) return itemsByPage
        val widgets = specs.filter(::onHome).map { spec -> WidgetItem(spec.onPage(layout.pageOn(spec.file.name, spec.program?.page ?: if (spec.isFace) FACE_PAGE else 1, screen))) }
        return (widgets + shortcuts.onGrid(screen) + nativeItemsOn(screen)).groupBy { it.page }
    }

    private val itemsByPage by derivedStateOf {
        (specs.filter(::onHome).map(::WidgetItem) + shortcuts.onGrid() + nativeItemsOn(layout.screen)).groupBy { it.page }
    }

    private val pageList by derivedStateOf {
        (specs.filter(::onHome).map { it.page } + shortcuts.onGrid().map { it.page } + nativeItemsOn(layout.screen).map { it.page }).distinct().sorted().ifEmpty { listOf(1) }
    }

    private fun nativeItemsOn(screen: Screen): List<NativeWidgetItem> =
        nativeWidgets.placements
            .filter { it.screen == screen }
            .map { placement ->
                nativeItem(placement, layout.pageOn("native-widget:${placement.slot}", 1, screen))
            }

    fun nativeItem(
        placement: NativeWidgetPlacement,
        page: Int,
    ): NativeWidgetItem {
        val info = nativeWidgets.providerInfo(placement.provider)
        val geometry = gridGeometry?.takeIf { placement.screen == layout.screen }
        val sizes =
            nativeWidgetCellSize(
                columns = layout.columnsOf(placement.screen),
                cellWidthPx = geometry?.first,
                cellHeightPx = geometry?.second,
                gapPx = geometry?.third?.toFloat(),
                minWidthPx = info?.minWidth ?: 0,
                minHeightPx = info?.minHeight ?: 0,
                minResizeWidthPx = info?.minResizeWidth ?: 0,
                minResizeHeightPx = info?.minResizeHeight ?: 0,
                maxResizeWidthPx = if (Build.VERSION.SDK_INT >= 31) info?.maxResizeWidth ?: 0 else 0,
                maxResizeHeightPx = if (Build.VERSION.SDK_INT >= 31) info?.maxResizeHeight ?: 0 else 0,
                targetCellWidth = if (Build.VERSION.SDK_INT >= 31) info?.targetCellWidth?.takeIf { it > 0 } else null,
                targetCellHeight = if (Build.VERSION.SDK_INT >= 31) info?.targetCellHeight?.takeIf { it > 0 } else null,
                resizeMode = info?.resizeMode ?: 3,
            )
        return NativeWidgetItem(
            slot = placement.slot,
            provider = placement.provider,
            page = page,
            size = sizes.target,
            minSize = sizes.minimum,
            maxSize = sizes.maximum,
            resizeMode = sizes.resizeMode,
        )
    }

    val pages: List<Int> get() = pageList

    fun instance(spec: WidgetSpec): WidgetInstance? = instances[spec.file.name]?.takeIf { it.program === spec.program }

    fun wallpapers(): List<WidgetSpec> = specs.filter { it.kind == OwlKind.Wallpaper && it.program != null }

    class Wallpaper(
        val file: String,
        val stamp: Long,
        val instance: WidgetInstance,
    )

    fun wallpaperEdits(): Flow<Any> = snapshotFlow { specs.filter { it.kind == OwlKind.Wallpaper }.map { it.file.name to it.stamp } }

    @MainThread
    suspend fun wallpaperStill(spec: WidgetSpec): File? = drawingStill.withLock { drawStill(spec) }

    private val drawingStill = Mutex()

    private suspend fun drawStill(spec: WidgetSpec): File? {
        val inst = instance(spec) ?: return null
        val name = spec.file.name
        val dm = context.resources.displayMetrics
        val stills = File(context.cacheDir, "wallpapers")
        val colors = Palette.current.named.hashCode()
        val out = File(stills, "$name.${listOf(spec.stamp, colors, dm.widthPixels, dm.heightPixels).joinToString("-")}.png")
        if (withContext(Dispatchers.IO) { out.isFile }) return out
        previewing += name
        val ok =
            try {
                previews.renderScreen(spec, inst, dm.widthPixels, dm.heightPixels, listOf(Previews.Shot(out, STILL_AFTER_MS, shrink = 3)), loadedOf(inst))
            } finally {
                previewing.remove(name)
            }
        withContext(Dispatchers.IO) { stills.listFiles { f -> f.name.startsWith("$name.") && f != out }?.forEach { it.delete() } }
        return out.takeIf { ok }
    }

    @MainThread
    suspend fun newWallpaper(
        name: String,
        current: Wallpaper?,
        shown: () -> Boolean,
    ): Wallpaper? {
        val file = File(dir, name)
        val stamp = withContext(Dispatchers.IO) { file.lastModified() }
        if (current != null && current.file == file.name && current.stamp == stamp) return null
        val program =
            withContext(Dispatchers.IO) { runCatching { Compiler.compile(String(readWithoutFollowing(file, MAX_OWL_BYTES) ?: error("${file.name} isn't a file"))) } }
                .onFailure { Log.w("widgets", "can't show the wallpaper ${file.name}", it) }
                .getOrNull()
        if (program?.kind != OwlKind.Wallpaper) return null
        val inst = WidgetInstance(program, services, { writeError(file, it, append = true) }, linux = { linux })
        inst.start(scope, shown)
        return Wallpaper(file.name, stamp, inst)
    }

    fun tap(spec: WidgetSpec) {
        val inst = instance(spec) ?: return
        spec.program?.onTap?.run(inst.root, emptyList())
    }

    private val changes = Channel<Boolean>(Channel.CONFLATED)

    private var language = textsLanguage()

    private var watch: FolderWatches.Watch? = null

    @Suppress("unused")
    private var checkObserver: FileObserver? = null

    @Suppress("unused")
    private var inboxObserver: FileObserver? = null

    fun start() {
        scope.launch {
            withContext(Dispatchers.IO) {
                dir.mkdirs()
                folderWithoutLink(checkDir)
                runCatching { LauncherData.deleteTree(inboxDir) }
                inboxDir.mkdirs()
                retired.load()
            }
            checkObserver =
                object : FileObserver(checkDir, CLOSE_WRITE or MOVED_TO) {
                    override fun onEvent(
                        event: Int,
                        path: String?,
                    ) {
                        if (path == null || !path.endsWith(".want")) return
                        val want = File(checkDir, path)
                        val hash = runCatching { readWithoutFollowing(File(folderWithoutLink(checkDir), path), MAX_WANT_BYTES)?.let { String(it).trim() } }.getOrNull()
                        val name = path.removeSuffix(".want")
                        scope.launch {
                            home.settle()
                            if (hash != null && hashes[name] == hash) renewPreview(name, hash)
                            withContext(Dispatchers.IO) { want.delete() }
                        }
                    }
                }.also { it.startWatching() }
            launch { for (name in previewQueue) preview(name) }
            inboxObserver =
                object : FileObserver(inboxDir, CLOSE_WRITE or MOVED_TO) {
                    override fun onEvent(
                        event: Int,
                        path: String?,
                    ) {
                        if (path != null && path.endsWith(".req")) scope.launch { receive(path.removeSuffix(".req")) }
                    }
                }.also { it.startWatching() }
            watch = watchWidgets()
            launch {
                snapshotFlow { loaded }.first { it }
                snapshotFlow { runtime.style.style[Style.COLUMNS] }.collect { layout.regrid(it, itemsByPageOn(Screen.MAIN).values.toList()) }
            }
            launch {
                snapshotFlow { loaded }.first { it }
                snapshotFlow { runtime.style.style[Style.UNFOLDED_COLUMNS] }.collect { layout.regrid(it, itemsByPageOn(Screen.UNFOLDED).values.toList(), Screen.UNFOLDED) }
            }
            launch { AppLanguage.language.drop(1).collect { changes.trySend(false) } }
            context.registerComponentCallbacks(
                object : ComponentCallbacks {
                    override fun onConfigurationChanged(newConfig: Configuration) {
                        if (textsLanguage() != language) changes.trySend(false)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onLowMemory() = Unit
                },
            )
            changes.trySend(false)
            for (written in changes) {
                if (written) delay(200)
                changes.tryReceive()
                reloading.withLock { loadFolder() }
            }
        }
    }

    private val reloading = Mutex()

    suspend fun swap(change: suspend (dir: File) -> Unit) =
        withContext(Dispatchers.Main.immediate) {
            reloading.withLock {
                try {
                    withContext(Dispatchers.IO) { change(dir) }
                } finally {
                    changes.tryReceive()
                    withContext(NonCancellable) { loadFolder() }
                }
            }
        }

    private suspend fun loadFolder() {
        val files = withContext(Dispatchers.IO) { widgetFiles() }
        if (!loaded) reload(withContext(Dispatchers.IO) { files.filter { !isApp(it) } }, complete = false)
        reload(files)
    }

    private fun widgetFiles() =
        dir.listFiles { f -> (!f.name.startsWith(".") || f.name == STOCK_DRAWER || f.name == STOCK_KEYBAR || f.name == STOCK_STRIP) && f.extension == "owl" && !f.isLink() }.orEmpty().sortedBy { it.name }

    @WorkerThread
    private fun isApp(file: File) = runCatching { readWithoutFollowing(file, MAX_OWL_BYTES)?.let { OwlKind.of(String(it)) == OwlKind.App } }.getOrNull() ?: false

    private val unsized = HashSet<String>()

    private suspend fun reload(
        files: List<File>,
        complete: Boolean = true,
    ) {
        val relanguaged = textsLanguage() != language
        language = textsLanguage()
        val old = specs.associateBy { it.file.name }
        val running = instances.mapValues { it.value.program }
        val linuxNow = linux
        val compiled =
            withContext(Dispatchers.IO) {
                stateFiles.settled()
                files
                    .map { f ->
                        async {
                            val spec = old[f.name]?.takeIf { !relanguaged && it.stamp == f.lastModified() } ?: compile(f, old[f.name])
                            val starts = spec.program?.takeIf { running[f.name] !== it && (linuxNow || !it.needsLinux) }
                            spec to starts?.let { stateFiles.kept(it, services, f.name) }
                        }
                    }.awaitAll()
            }
        val parsed = compiled.map { it.first }
        val kept = compiled.mapNotNull { (spec, k) -> k?.let { spec.file.name to it } }.toMap()
        unsized.retainAll(parsed.mapTo(HashSet()) { it.file.name })
        val returning = parsed.filter { old[it.file.name] == null && it.file.name in retired }.associate { it.file.name to retired.take(it.file.name)!! }
        if (returning.isNotEmpty()) saveRetired()
        for ((name, entry) in returning) for ((screen, place) in entry.places) place.page?.let { layout.putPage(name, it, screen) }
        for (spec in parsed) {
            val name = spec.file.name
            if (spec.program == null) {
                if (old[name] == null && name !in returning && Screen.entries.none { layout.cell(name, it) != null }) unsized += name
            } else if (unsized.remove(name) && spec.size != null) {
                for (screen in Screen.entries) layout.clearCell(name, screen)
            }
        }
        val changed = parsed.filter { old[it.file.name] !== it }.map { it.file.name }
        specs.clear()
        specs += parsed.sortedWith(compareBy({ it.page }, { it.order }, { it.file.name }))
        restoreRetired(returning)
        home.widgetsLoaded(parsed.mapNotNull { spec -> spec.file.name.takeIf { old[it] == null } })
        val previous = HashMap(instances)
        instances.clear()
        for (spec in parsed) {
            val program = spec.program ?: continue
            if (program.needsLinux && !linux) continue
            val prev = previous.remove(spec.file.name)
            if (prev?.program === program) {
                instances[spec.file.name] = prev
                continue
            }
            prev?.let(stateFiles::stop)
            val name = spec.file.name
            val inst =
                WidgetInstance(
                    program,
                    services,
                    { message -> writeError(spec.file, message, append = true) },
                    stateFiles.saved(name),
                    stateFiles.sealed(name),
                    onScreen = { open ->
                        when {
                            program.kind == OwlKind.App -> if (!open) appCloses.tryEmit(name)
                            program.kind == OwlKind.Panel -> if (!open) panelCloses.tryEmit(name)
                            open -> openScreen = name
                            openScreen == name -> openScreen = null
                        }
                    },
                    linux = { linux },
                    foreground = { (shownApps[name] ?: 0) > 0 || openScreen == name || name in shownPanels },
                    onRetract = { message -> retractError(spec.file, message) },
                    pickedDir = stateFiles.picked(name),
                    kept = kept[name],
                    writer = stateFiles.writer,
                )
            previous[name]?.let(inst::adopt)
            instances[name] = inst
            inst.start(scope) { isLive(specs.firstOrNull { it.file.name == name } ?: spec) }
        }
        if (openScreen?.let { instances[it]?.program?.screen } == null) openScreen = null
        previous.values.forEach(stateFiles::stop)
        dropAppTasks(previous.filterValues { it.program.kind == OwlKind.App }.keys.toSet())
        if (old.isNotEmpty() && files.isNotEmpty()) retire(old.keys - parsed.map { it.file.name }.toSet())
        if (allLoaded) changed.forEach(::requestPreview)
        if (!loaded) {
            loaded = true
            val first = pages.firstOrNull { p -> itemsOn(p).any { !it.isFace } }
            if (first != null && first != 1) arrangePages(pages)
        }
        if (!complete) return
        if (!allLoaded) {
            runtime.drawOwlIcons(parsed.filter { it.kind == OwlKind.App })
            allLoaded = true
            home.loaded()
            dropExpiredRetired()
        }
        checkDependencies(parsed)
    }

    private suspend fun receive(id: String) {
        val text =
            withContext(Dispatchers.IO) {
                runCatching {
                    val request = File(folderWithoutLink(inboxDir), "$id.req")
                    try {
                        readWithoutFollowing(request, MAX_OWL_BYTES)?.let { String(it) }
                    } finally {
                        request.delete()
                    }
                }.getOrNull()
            } ?: return
        val parts = text.split("\n", limit = 4)
        val name = parts[0]
        val spec = specs.firstOrNull { it.file.name == name }
        val inst = spec?.let(::instance)
        val reply =
            when {
                spec == null -> "error: the launcher hasn't loaded it"
                spec.program == null -> "error: it doesn't compile; run owl-check $name"
                inst == null -> "error: it isn't running" + if (waitsForLinux(spec)) ", because it needs Linux" else ""
                parts.getOrNull(1) == "refresh" -> "ok".also { inst.refreshNow() }
                parts.getOrNull(1) == "set" -> inst.setState(parts.getOrNull(2).orEmpty(), Json.parseOrText(parts.getOrNull(3).orEmpty()))?.let { "error: $it" } ?: "ok"
                else -> "error: unknown command '${parts.getOrNull(1).orEmpty()}'"
            }
        withContext(Dispatchers.IO) {
            runCatching { writeAtomically(File(inboxDir, "$id.done"), (reply + "\n").toByteArray()) }
        }
    }

    var loaded by mutableStateOf(false)
        private set

    var allLoaded by mutableStateOf(false)
        private set

    private val previews = Previews(context)
    private val previewQueue = Channel<String>(Channel.UNLIMITED)
    private val queued = HashSet<String>()

    private val previewing = mutableStateListOf<String>()

    @MainThread
    private fun requestPreview(name: String) {
        if (queued.add(name)) previewQueue.trySend(name)
    }

    @MainThread
    private suspend fun renewPreview(
        name: String,
        hash: String,
    ) {
        val spec = specs.firstOrNull { it.file.name == name && it.program != null } ?: return
        requestPreview(name)
        writeCheck(spec.file, hash, "ok").join()
    }

    private suspend fun preview(name: String) {
        queued.remove(name)
        val spec = specs.firstOrNull { it.file.name == name } ?: return
        val program = spec.program ?: return
        val hash = hashes[name] ?: return
        val skip =
            when {
                program.terminal -> "Terminal tiles aren't previewed"
                program.browser -> "Browser tiles aren't previewed"
                waitsForLinux(spec) -> "it needs Linux, which isn't installed"
                !missing[name].isNullOrEmpty() -> "it needs ${missing[name]!!.joinToString(" ")}; install with pacman -S --needed"
                instance(spec) == null -> "it isn't running"
                else -> null
            }
        if (skip != null) {
            writeCheck(spec.file, hash, "ok", "preview-skipped $hash $skip")
            return
        }
        val inst = instance(spec)!!
        if (!onHome(spec)) return previewView(spec, inst, hash)
        val cells = tileCells(spec)
        val (w, h) = if (spec.isFace) layout.pagePx(context.resources.displayMetrics) else layout.tilePx(cells, context.resources.displayMetrics)
        previewing += name
        val loaded = loadedOf(inst)
        var screen: String? = null
        val ok =
            try {
                previews.render(spec, inst, shownCells(cells), w, h, File(previewDir, "$name.png"), loaded).also {
                    if (it && program.screen != null) {
                        val dm = context.resources.displayMetrics
                        if (previews.renderScreen(spec, inst, dm.widthPixels, dm.heightPixels, File(previewDir, "$name.screen.png"), loaded)) {
                            screen = "screen $hash ${dm.widthPixels}x${dm.heightPixels}"
                        }
                    }
                }
            } finally {
                previewing.remove(name)
            }
        if (hashes[name] != hash || name in queued) return
        val line = if (ok) shownCells(cells).let { (c, r) -> "preview $hash ${c}x$r ${w}x$h" } else "preview-skipped $hash rendering failed"
        val home = if (spec.isFace) null else layout.cell(name)?.let { listOfNotNull("home $hash ${it.x} ${it.y} ${it.w} ${it.h}", layout.grid?.let { (cols, rows) -> "$cols $rows" }).joinToString(" ") }
        writeCheck(spec.file, hash, "ok", listOfNotNull(line, screen, home).joinToString("\n"))
    }

    private fun tileCells(spec: WidgetSpec) = (if (spec.isFace) layout.grid ?: (layout.columns to 12) else null) ?: layout.cell(spec.file.name)?.let { it.w to it.h } ?: spec.size?.let { (w, h) -> w.coerceIn(1, layout.columns) to h.coerceAtLeast(1) } ?: (3 to 3)

    private fun shownCells(cells: Pair<Int, Int>) = if (layout.turned) cells.second to cells.first else cells

    private fun loadedOf(inst: WidgetInstance): suspend () -> Unit = { snapshotFlow { inst.loaded() }.first { it } }

    private suspend fun previewView(
        spec: WidgetSpec,
        inst: WidgetInstance,
        hash: String,
    ) {
        val name = spec.file.name
        val dm = context.resources.displayMetrics
        val wallpaper = spec.kind == OwlKind.Wallpaper
        val screen = File(previewDir, "$name.screen.png")
        val shots = if (wallpaper) listOf(Previews.Shot(screen, 2_000), Previews.Shot(File(previewDir, "$name.later.png"), 3_000)) else listOf(Previews.Shot(screen))
        previewing += name
        val ok =
            try {
                previews.renderScreen(spec, inst, dm.widthPixels, dm.heightPixels, shots, loadedOf(inst))
            } finally {
                previewing.remove(name)
            }
        if (hashes[name] != hash || name in queued) return
        val tile =
            "preview-skipped $hash " +
                when (spec.kind) {
                    OwlKind.Panel -> "a panel has no tile"
                    OwlKind.Keybar -> "the terminal key bar has no tile"
                    OwlKind.Strip -> "the strip has no tile"
                    OwlKind.Bar -> "the prompt bar has no tile"
                    OwlKind.Wallpaper -> "a wallpaper has no tile"
                    else -> "an app has no tile"
                }
        val lines = mutableListOf(if (ok) "$tile\nscreen $hash ${dm.widthPixels}x${dm.heightPixels}" else "$tile; rendering its screen failed")
        if (wallpaper) {
            if (ok) lines += "later $hash"
            lines += "wallpaper $hash ${wallpaperState(LauncherStyle.style, name, withContext(Dispatchers.IO) { WallpaperPlace.shown(context) })}"
        }
        writeCheck(spec.file, hash, "ok", lines.joinToString("\n"))
    }

    private fun isLive(spec: WidgetSpec): Boolean {
        if (!missing[spec.file.name].isNullOrEmpty()) return false
        if (spec.file.name in previewing) return true
        if ((shownApps[spec.file.name] ?: 0) > 0) return true
        if (spec.kind == OwlKind.Keybar) return keybarShown > 0
        if (!visible) return false
        if (spec.kind == OwlKind.Strip) return LauncherStyle.recentApps && stripSpec()?.file?.name == spec.file.name
        if (spec.kind == OwlKind.Bar) return barShown > 0 && barSpec()?.file?.name == spec.file.name
        if (spec.file.name == openScreen) return true
        if (spec.kind == OwlKind.Panel) return spec.file.name in shownPanels || spec.file.name in gesturePanels()
        if (!onHome(spec)) return false
        val pages = pages
        val here = pages.indexOf(activePage)
        val there = pages.indexOf(spec.page)
        return here < 0 || there < 0 || kotlin.math.abs(here - there) <= 1
    }

    private fun compile(
        file: File,
        previous: WidgetSpec?,
    ): WidgetSpec {
        val stamp = file.lastModified()
        val bytes =
            runCatching { readWithoutFollowing(file, MAX_OWL_BYTES) ?: error("it's a link or a folder, not a file") }
                .getOrElse { return broken(file, previous, stamp, it.message ?: "can't read", "") }
        val text = String(bytes)
        val hash = sha256Hex(bytes)
        hashes[file.name] = hash
        return try {
            val p = Compiler.compile(text)
            writeError(file, null)
            for (w in p.warnings) writeError(file, "warning: $w", append = true)
            writeCheck(file, hash, "ok")
            WidgetSpec(file, p.name, layout.pageOn(file.name, p.page), p.order, p, null, p.size, p.minSize, stamp, p.kind)
        } catch (e: CompileError) {
            broken(file, previous, stamp, Source(text).format(e), hash, OwlKind.of(text))
        } catch (e: RuntimeException) {
            broken(file, previous, stamp, e.toString(), hash, OwlKind.of(text))
        }
    }

    private fun broken(
        file: File,
        previous: WidgetSpec?,
        stamp: Long,
        error: String,
        hash: String,
        kind: OwlKind = previous?.kind ?: OwlKind.Widget,
    ): WidgetSpec {
        writeError(file, error)
        writeCheck(file, hash, "error")
        return WidgetSpec(file, file.nameWithoutExtension, previous?.page ?: layout.pageOn(file.name, if (kind == OwlKind.Face) FACE_PAGE else 1), previous?.order ?: 999, null, error, previous?.size, previous?.minSize ?: (1 to 1), stamp, kind)
    }

    private val errorWriter = Dispatchers.IO.limitedParallelism(1)

    private fun writeError(
        file: File,
        error: String?,
        append: Boolean = false,
    ) {
        scope.launch(errorWriter) {
            runCatching {
                val target = File(folderWithoutLink(errorDir), file.name + ".txt")
                when {
                    error == null -> target.delete()
                    append -> {
                        val old = readWithoutFollowing(target, MAX_ERRORS_BYTES) ?: ByteArray(0)
                        val line = "runtime: $error"
                        if (line !in String(old).reader().readLines()) writeAtomically(target, old + "$line\n".toByteArray())
                    }
                    else -> writeAtomically(target, (error + "\n").toByteArray())
                }
            }
        }
    }

    private fun retractError(
        file: File,
        error: String,
    ) {
        scope.launch(errorWriter) {
            runCatching {
                val target = File(folderWithoutLink(errorDir), file.name + ".txt")
                val lines = String(readWithoutFollowing(target, MAX_ERRORS_BYTES) ?: return@runCatching).reader().readLines()
                val kept = lines - "runtime: $error"
                when {
                    kept.size == lines.size -> Unit
                    kept.isEmpty() -> target.delete()
                    else -> writeAtomically(target, kept.joinToString("\n", postfix = "\n").toByteArray())
                }
            }
        }
    }

    private fun writeCheck(
        file: File,
        hash: String,
        result: String,
        preview: String? = null,
    ): Job {
        val text = "sha256 $hash\nresult $result\n" + (preview?.let { "$it\n" } ?: "")
        return scope.launch(errorWriter) {
            runCatching { writeAtomically(File(folderWithoutLink(checkDir), "${file.name}.txt"), text.toByteArray()) }
        }
    }

    fun recheckDependencies() {
        scope.launch { checkDependencies(specs.toList()) }
    }

    private suspend fun checkDependencies(specs: List<WidgetSpec>) {
        if (!linux) return
        val programs = specs.mapNotNull { it.program }
        val packages = programs.flatMap { it.requires["pacman"].orEmpty() }.distinct()
        val bins = programs.flatMap { it.programs }.distinct()
        if (packages.isEmpty() && bins.isEmpty()) {
            missing.clear()
            return
        }
        val out = runCatching { services.shells.run(DependencyCheck.script(packages, bins), 20).out }.getOrElse { return }
        val found = DependencyCheck.parse(out)
        val missingPkgs = found.packages
        val missingBins = found.programs
        for (spec in specs) {
            val p = spec.program ?: continue
            val need = p.requires["pacman"].orEmpty().filter { it in missingPkgs }
            if (need.isEmpty()) missing.remove(spec.file.name) else missing[spec.file.name] = need
            if (need.isNotEmpty() && autoInstall.remove(spec.file.name)) installDependencies(spec)
            val undeclared = if (need.isEmpty()) p.programs.filter { it in missingBins } else emptyList()
            for (bin in undeclared) {
                if (warned.add("${spec.file.name}:${spec.stamp}:$bin")) {
                    writeError(spec.file, "warning: runs `$bin`, which isn't installed; add its package to requires { pacman: [...] }", append = true)
                }
            }
        }
    }

    private val warned = HashSet<String>()

    fun installDependencies(spec: WidgetSpec) {
        val name = spec.file.name
        val packages = missing[name].orEmpty()
        if (packages.isEmpty() || installs[name] == Install.Running) return
        installs[name] = Install.Running
        scope.launch {
            val (ok, tail) = runtime.pacman.lock.withLock { withContext(Dispatchers.IO) { proot.runJob(pacmanInstall(packages)) } }
            if (ok) installs.remove(name) else installs[name] = Install.Failed(tail.toString())
            checkDependencies(specs.toList())
        }
    }

    fun managed(): List<Managed> {
        fun asset(
            path: String,
            target: File,
            policy: Policy,
        ) = Managed.asset(context, path, target, policy)

        val assets = context.assets
        return buildList {
            add(asset("widgets/README.md", File(dir, "README.md"), Policy.Owned))
            for (name in assets.list("widgets/docs").orEmpty()) add(asset("widgets/docs/$name", File(dir, "docs/$name"), Policy.Owned))
            for (name in assets.list("widgets/examples").orEmpty()) add(asset("widgets/examples/$name", File(dir, "examples/$name"), Policy.Seeded))
            for (name in assets.list("widgets").orEmpty().filter { it.endsWith(".owl") }) add(asset("widgets/$name", File(dir, name), Policy.Seeded))
            add(asset("widgets/$DRAWER", File(dir, STOCK_DRAWER), Policy.Owned))
            add(asset("widgets/$KEYBAR", File(dir, STOCK_KEYBAR), Policy.Owned))
            add(asset("widgets/$STRIP", File(dir, STOCK_STRIP), Policy.Owned))
        }
    }

    fun guestManaged(): List<Managed> =
        listOf(Managed.text(File(proot.home, GUEST_GUIDE), Policy.Owned) { agentGuide(limits) }) +
            listOf("AGENTS.md", "CLAUDE.md").map { Managed.text(File(proot.home, it), Policy.Seeded) { agentGuideCopy(limits) } } +
            AGENT_GLOBAL_FILES.map { Managed.text(File(proot.home, it), Policy.Seeded) { agentPointer(limits) } } +
            listOf("owl-check", "owl-send").map { bin ->
                Managed.asset(context, "$bin.sh", File(proot.rootfs, "usr/local/bin/$bin"), Policy.Owned, executable = true)
            }

    companion object {
        private const val STILL_AFTER_MS = 1_000L

        private const val TERMINAL_ASSET = "45-terminal.owl"
        const val MAX_OWL_BYTES = 1 shl 20
        private const val MAX_ERRORS_BYTES = 64 shl 10
        private const val MAX_WANT_BYTES = 256

        const val DRAWER = "drawer.owl"

        const val STOCK_DRAWER = ".stock-drawer.owl"

        const val KEYBAR = "keybar.owl"

        const val STOCK_KEYBAR = ".stock-keybar.owl"

        const val STRIP = "strip.owl"

        const val STOCK_STRIP = ".stock-strip.owl"
        private const val STRIP_HEIGHT = "strip_height_px"
        private const val STRIP_WIDTH = "strip_width_px"
        private const val TERMINAL_PREFIX = "terminal-"
        private const val AGENT_PREFIX = "agent-"

        const val GUEST_DIR = ".config/nebulauncher/widgets"

        const val GUEST_GUIDE = ".config/nebulauncher/AGENTS.md"

        private val AGENT_GLOBAL_FILES = listOf(".claude/CLAUDE.md", ".codex/AGENTS.md", ".config/opencode/AGENTS.md", ".qwen/QWEN.md")

        private val AGENT_GLOBAL_POINTER =
            """
            # nebulauncher

            This Linux runs inside an Android launcher, nebulauncher, as Arch Linux ARM under proot. Before working on
            the phone, its home screen, widgets or apps (`.owl` files), or on why something doesn't work in this Linux
            (there is no systemd), read ~/$GUEST_GUIDE: the launcher keeps it up to date.
            """.trimIndent() + "\n"

        private const val LINUX_SECTION = "\n\n## This Linux"

        private val AGENT_GUIDE =
            """
            # nebulauncher

            This Arch system runs inside an Android launcher, Nebulauncher, a fork of Omalauncher. Its source is at
            https://github.com/starsnbytes/nebulauncher, should you need to understand how the launcher works.

            ## This Linux

            It's Arch Linux ARM under proot, not a booted system: you are root already (no sudo needed), and there is no
            systemd (systemctl, services and timers don't work), no cron, no Docker and no kernel modules. A server, bot or
            gateway keeps running in the background, but only as long as the terminal or window it was started in stays
            open, and nothing starts it again: run it in the foreground there. An agent's own scheduler is such a program:
            Hermes's cron jobs and messaging bots only run while a window with Hermes is open.

            Install packages with pacman or yay, command-line tools with mise. A Chromium that a tool downloads
            (Playwright, an agent's browser) needs --no-sandbox, as you are root, and its libraries from pacman: nss
            at-spi2-core libcups libxcomposite libxdamage libxrandr mesa cairo pango.

            ## Files and apps

            /sdcard is the phone's own storage, but it shows only the files Linux put there itself: save files for the
            user's other apps in /sdcard/Download or /sdcard/Documents (pictures in /sdcard/Pictures). The user's other
            files are in the phone folders they let Linux reach, which have no path: `nebulauncher folders` lists them,
            `nebulauncher ls`, `get` and `put` list and copy files in and out, and `nebulauncher pick` lets the user choose
            any file on the phone. What the user shares to Linux from another app's share sheet is saved in ~/Downloads,
            text and links as a shared-<date>-<time>.txt file.

            xdg-open opens http(s) links in Android's browser; `omarchy-edit <file>` opens a file in the launcher's
            editor and `omarchy-files [folder]` its file manager; GUI apps (Wayland) open as windows on the launcher.

            ## Widgets, apps and panels

            Home-screen widgets are `.owl` files in ~/$GUEST_DIR, written in a small declarative language documented in
            README.md there (and docs/ next to it); so are apps for the app drawer (`app "name" { }`) and panels that
            swiping up or down or a double tap on home opens (`panel "name" { }`, picked with gestures.swipe-up, gestures.swipe-down and gestures.double-tap in
            ~/${StyleStore.GUEST_DIR}/${StyleStore.FILE}). When the user asks for an app, a game or a tool for the phone,
            write it as an owl app unless they ask for something else, such as a web page or a Linux program; README.md
            lists games and other examples to start from.

            The app drawer is the panel drawer.owl there: to change the drawer, edit it; .stock-drawer.owl is the drawer
            as this launcher ships it. Likewise keybar.owl (`keybar "name" { }`) is the terminal key bar over the soft
            keyboard while typing in a terminal, and .stock-keybar.owl the bar as shipped; strip.owl (`strip "name" { }`)
            is the strip of recent apps above home's prompt bar, and .stock-strip.owl the strip as shipped. home.strip and
            keybar.file in ~/${StyleStore.GUEST_DIR}/${StyleStore.FILE} name other files to show as the strip and the key bar;
            one that's gone falls back to strip.owl or keybar.owl, then to the stock one. What home's prompt bar holds can be
            a `bar "name" { }` file too (docs/bar.md), once bar.file there names it; unset, or while that file is broken,
            the launcher's own field, agent and microphone show. examples/bar.owl is the launcher's own bar written in owl.

            An animated wallpaper for the lock screen or home is a `wallpaper "name" { }` file there (docs/wallpapers.md),
            picked in ${StyleStore.FILE} with wallpaper for home and lock-wallpaper for the lock screen. When the user asks for a
            live wallpaper or an animated lock screen, write one. Only the user can make the launcher Android's wallpaper, once,
            in settings › style › wallpaper; owl-check says whether they have.

            Saved files show up on the phone within a second. After saving, run `owl-check <file>`: it prints the errors
            and the path of a PNG of the tile or view, drawn with live data; look at it to check the layout. examples/
            holds more widgets to learn from or move up to use. Scripts and hooks can set a running widget's state or
            refresh it with `owl-send <file> set <state> <value>` and `owl-send <file> refresh`.

            ## The launcher's look and home

            The launcher's look (preset, the wallpapers of home and the lock screen, an image or an animated one each, tile
            spacing and borders, corners, the system bars' colors, the terminals' font) is ~/${StyleStore.GUEST_DIR}/${StyleStore.FILE}; ${StyleStore.DEFAULTS} next to it lists
            every setting with its default and range. Changes show within a second; ${StyleStore.ERRORS} there says what
            was ignored and why.

            Where everything on home is (pages in order, faces, widgets, pinned apps and folders, each tile's cell) is
            ~/${HomeStore.GUEST_DIR}/${HomeStore.FILE}; edit it to move, resize or pin things or reorder pages;
            ${HomeStore.ERRORS} next to it says what was left out and why. docs/home.md in the widgets folder explains it.

            Installed apps' own Android widgets are tiles too, `{ androidWidget = "nw-…", provider = "package/.Widget" }`.
            The slot name belongs to the preset that shows it; the user adds one from home's menu, and only
            personal-profile widgets are offered. Each preset has its own bindings, so a layout copied to another
            preset shows those tiles as `set up` until the user binds them there. Move, resize or remove them in
            layout.toml like other tiles; the app owns what they show, so owl can't draw them or change their contents,
            and a script can't bind them. widgets.android-frame and widgets.android-colors in style.toml choose the
            launcher's frame and Material color overrides for them.

            ## Presets

            A preset is the launcher's whole look in one folder, ~/${PresetStore.GUEST_DIR}/<name>/: colors.toml (the
            palette, Omarchy's format), backgrounds/ (its pictures), optional Omarchy theme files for Linux apps
            (btop.theme and the like) and preview.png, and its setup: style.toml (every setting in ${StyleStore.FILE} but
            preset and this device's terminal, keyboard, foldable and app-animation ones), layout.toml (home's layout),
            widgets/ (its widgets, faces, panels, strip, key bar and prompt bar; home.strip, keybar.file and bar.file in
            style.toml pick them) and Linux's starship.toml, fastfetch.jsonc and about.txt. `default` ships with the launcher
            and can't be renamed or removed; whatever another preset lacks comes from it, file by file, but backgrounds/
            and widgets/ whole. Owl apps, animated wallpapers and the values widgets remember are shared by all presets.

            Picking a preset saves what changed on the phone into the one it leaves (one showing default's setup gets
            setup files of its own once it differs), then puts up the picked one. So for the preset that's on, edit the
            live files (${StyleStore.FILE}, home's layout, the widgets folder); for another, edit its folder. A widget file
            a preset drops isn't lost: its values come back with it. Settings › style duplicates, renames and removes
            presets. "reset to default" moves a preset's setup files into its .old/<date-time>/ and puts up default's;
            "make default" makes its setup the default (default's old one goes to default/.old/<date-time>/) and the
            preset follows it from then on. Both leave each preset's pictures with it: background, and lock-wallpaper
            when it names a picture, belong to the preset, and a style.toml holding only those still counts as default's. A new preset can also be a folder made here with a colors.toml (an Omarchy
            theme folder works as it is).

            Linux follows the preset as it followed an Omarchy theme: ~/.local/state/omarchy/current/theme/ holds its
            colors and Omarchy files, theme.name its name, background links its picture. Then the launcher runs Omarchy's
            theme hooks as `omarchy-hook theme-set <preset>` would: ~/.config/omarchy/hooks/theme-set if it exists, then
            each file in ~/.config/omarchy/hooks/theme-set.d/ in name order (*.sample skipped), with bash, the preset's
            name as $1, no input and 30 seconds each. Their output is discarded and failures only reach the launcher's
            log. Use them rather than polling for preset changes from a widget.

            ## The phone

            The phone's approximate location, its calendar, the AirPods connected to it, its battery, what its
            air pressure, light, temperature and humidity sensors read and the steps walked today are
            `nebulauncher location`, `nebulauncher calendar [days]`, `nebulauncher airpods`, `nebulauncher battery`,
            `nebulauncher environment` and `nebulauncher steps`
            (JSON; `nebulauncher --help` says more), where the launcher was allowed them.
            `nebulauncher notify <title> [text]` puts a notification on the phone, to tell the user something they should
            know while away, such as a long task being done; `nebulauncher share <file>...` opens Android's share sheet for files, to send them on
            with an app the user picks. `nebulauncher version` prints the launcher's version and the commands it has.
            """.trimIndent() + "\n"

        internal fun agentPointer(limits: BuildLimits) = AGENT_GLOBAL_POINTER + "\n" + limits.abilities

        internal fun agentGuide(limits: BuildLimits) = AGENT_GUIDE.replaceFirst(LINUX_SECTION, "\n\n" + limits.abilities + LINUX_SECTION.drop(1)) + limits.guide

        private fun agentGuideCopy(limits: BuildLimits) =
            agentGuide(limits).replaceFirst(
                "\n\n## What you can do here",
                "\n\nThe launcher keeps this file up to date until it's edited; ~/$GUEST_GUIDE always matches the installed " +
                    "launcher, so where the two differ, that one is right.\n\n## What you can do here",
            )
    }
}
