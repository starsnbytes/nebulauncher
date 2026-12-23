package dev.nebulauncher.preset

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.edit
import dev.nebulauncher.linux.Proot
import dev.nebulauncher.storage.LauncherData
import dev.nebulauncher.system.assetText
import dev.nebulauncher.ui.Palette
import dev.nebulauncher.graphics.decodeForScreen
import dev.nebulauncher.upgrade.reachedWithoutLinks
import dev.nebulauncher.upgrade.writeAtomically
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.CopyOnWriteArraySet

private const val TAG = "presets"

class PresetStore(
    private val context: Context,
    proot: Proot,
    private val style: StyleStore,
    private val isLinux: () -> Boolean,
    private val onConfigChanged: () -> Unit,
) {
    private val release = OmarchyRelease(LauncherData.omarchyDir(context))
    private val dirs = PresetDirs(LauncherData.presetsDir(context))
    private val guest = GuestPresetConfig(proot, release.dir)
    private val prefs = prefs(context)

    var presets by mutableStateOf<List<Preset>>(emptyList())
        private set
    var current by mutableStateOf<Preset?>(null)
        private set
    var background by mutableStateOf<File?>(null)
        private set
    var wallpaper by mutableStateOf<ImageBitmap?>(null)
        private set

    val picked get() = style.style[Style.PRESET] ?: PresetDirs.DEFAULT

    private enum class SwitchFrom { Pick, StyleFile, NewFiles }

    private val switching = Mutex()
    private val requests = MutableStateFlow(0)

    lateinit var setups: PresetSetups

    var onPresetRenamed: (String, String) -> Unit = { _, _ -> }
    var onPresetRemoved: (String) -> Unit = {}
    var onPresetReset: (String) -> Unit = {}
    var onPresetMadeDefault: (String) -> Unit = {}
    var onPresetDuplicated: (String, String) -> Unit = { _, _ -> }

    fun switchTo(name: String): Deferred<String?> = request(name, SwitchFrom.Pick)

    fun followStyle(old: Style): Deferred<String?> {
        setups.noteLeft(old, old[Style.PRESET] ?: PresetDirs.DEFAULT, picked)
        return request(picked, SwitchFrom.StyleFile)
    }

    private fun request(
        name: String,
        from: SwitchFrom,
    ): Deferred<String?> {
        val reshow = from != SwitchFrom.Pick && name == current?.name && name == picked
        val id = if (reshow) requests.value else ++requests.value
        return scope.async {
            switching.withLock { if (id == requests.value && (!reshow || name == current?.name && name == picked)) switch(name, from) else null }
        }
    }

    private suspend fun switch(
        name: String,
        from: SwitchFrom,
    ): String? {
        if (from == SwitchFrom.Pick && name == current?.name && name == picked) return null
        if (from != SwitchFrom.Pick || presets.none { it.name == name }) rescan()
        if (from == SwitchFrom.Pick && presets.none { it.name == name }) return missing(name, from)
        val followsFile = from == SwitchFrom.StyleFile || from == SwitchFrom.NewFiles && name == picked
        val setup = setups.change(name) { n -> presets.any { it.name == n } }
        if (!followsFile) {
            style.update { it.withPreset(name, setup?.style) }
        } else {
            setup?.style?.let { keys -> style.update { it.withSetupKeys(keys) } }
        }
        val preset = presets.firstOrNull { it.name == name }
        if (preset == null) {
            setups.putUp(name, setup)
            return missing(name, from)
        }
        val bg = backgroundOf(preset, report = from == SwitchFrom.StyleFile)
        if (from != SwitchFrom.NewFiles && preset.name == current?.name && preset.colors == current?.colors) {
            if (bg != background) showBackground(bg)
            setups.putUp(name, setup)
            return null
        }
        showPalette(preset)
        showBackground(bg)
        setups.putUp(name, setup)
        render(preset)
        return null
    }

    fun resetPreset(): Job =
        scope.launch {
            switching.withLock {
                val name = picked
                if (setups.reset(name)) onPresetReset(name)
            }
        }

    fun makePresetDefault(): Job =
        scope.launch {
            switching.withLock {
                val name = picked
                if (setups.makeDefault(name)) onPresetMadeDefault(name)
            }
        }

    fun canCreate(name: String) = dirs.canCreate(name)

    fun duplicate(name: String): Job =
        scope.launch {
            val from = picked
            val copied =
                switching.withLock {
                    if (current?.name != from) return@withLock false
                    setups.saveShown(from)
                    withContext(Dispatchers.IO) { runCatching { dirs.duplicate(from, name) }.onFailure { Log.e(TAG, "$from wasn't copied to $name", it) }.isSuccess }
                        .also { if (it) rescan() }
                }
            if (copied) {
                onPresetDuplicated(from, name)
                request(name, SwitchFrom.Pick).await()
            }
        }

    fun rename(name: String): Job =
        scope.launch {
            switching.withLock {
                val from = current?.name?.takeIf { it == picked && it != PresetDirs.DEFAULT } ?: return@withLock
                val moved = withContext(Dispatchers.IO) { runCatching { dirs.rename(from, name) }.onFailure { Log.e(TAG, "$from wasn't renamed to $name", it) }.isSuccess }
                if (!moved) return@withLock
                onPresetRenamed(from, name)
                style.update { it.with(Style.PRESET, name) }
                setups.renamed(from, name)
                rescan()
                val preset = presets.firstOrNull { it.name == name } ?: return@withLock
                showPalette(preset)
                showBackground(backgroundOf(preset, report = false))
                render(preset)
            }
        }

    fun remove(): Job =
        scope.launch {
            val name = picked.takeIf { it != PresetDirs.DEFAULT } ?: return@launch
            request(PresetDirs.DEFAULT, SwitchFrom.Pick).await()
            switching.withLock {
                if (picked == name) return@withLock
                val removed = withContext(Dispatchers.IO) { runCatching { dirs.remove(name) }.onFailure { Log.e(TAG, "$name wasn't removed", it) }.isSuccess }
                rescan()
                if (removed) onPresetRemoved(name)
            }
        }

    private fun missing(
        name: String,
        from: SwitchFrom,
    ): String {
        if (from == SwitchFrom.StyleFile) style.report("preset: no preset named \"$name\" in ~/${GUEST_DIR}")
        return "no preset named \"$name\""
    }

    private suspend fun backgroundOf(
        preset: Preset,
        report: Boolean,
    ): File? {
        val name = style.style[Style.BACKGROUND]
        if (report && name != null && withContext(Dispatchers.IO) { preset.backgroundNamed(name) } == null) {
            style.report("background: \"$name\" isn't one of ${preset.name}'s backgrounds; showing its first")
        }
        return withContext(Dispatchers.IO) { preset.backgroundFor(name) }
    }

    private fun showPalette(preset: Preset) {
        current = preset
        Palette.apply(preset.colors)
    }

    fun loadPalette() {
        runCatching { checkNotNull(dirs.load(picked)).colors }
            .recoverCatching { PresetColors.resolve(PresetColors.parse(context.assetText("$DEFAULT_ASSETS/${PresetDirs.COLORS}"))) }
            .onSuccess { Palette.apply(it) }
    }

    var wallpaperShown by mutableStateOf(emptySet<WallpaperPlace>())
        private set

    val liveWallpaperActive get() = WallpaperPlace.Home in wallpaperShown

    suspend fun refreshLiveWallpaper() {
        wallpaperShown = withContext(Dispatchers.IO) { WallpaperPlace.shown(context) }
        if (!liveWallpaperActive && wallpaper == null) wallpaper = decodeWallpaper(background)
    }

    private suspend fun decodeWallpaper(file: File?) = file?.let { withContext(Dispatchers.IO) { decodeForScreen(it, context)?.asImageBitmap() } }

    /** Android doesn't let apps set a live wallpaper silently. */
    fun liveWallpaperIntent(place: WallpaperPlace): Intent {
        OmarchyWallpaperService.previewed = place
        return Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
            .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(context, OmarchyWallpaperService::class.java))
    }

    suspend fun setWallpaper(
        place: WallpaperPlace,
        pick: WallpaperPick,
    ) {
        if (pick is WallpaperPick.Animated) prefs.edit { putString(LAST_ANIMATED, pick.file) }
        style.update { it.withWallpaper(place, pick) }
        if (place == WallpaperPlace.Home && pick is WallpaperPick.Image) {
            pick.name?.let { name -> current?.let { withContext(Dispatchers.IO) { it.backgroundNamed(name) } } }?.let { showBackground(it) }
        }
    }

    fun lockLikeHome() = style.update { it.with(Style.LOCK_WALLPAPER, null) }

    val lastAnimated: String? get() = prefs.getString(LAST_ANIMATED, null)

    val backdrop: File? get() = background.takeUnless { liveWallpaperActive && style.style.wallpaperOn(WallpaperPlace.Home) is WallpaperPick.Animated }

    fun imageOn(place: WallpaperPlace): File? = (style.style.wallpaperOn(place) as? WallpaperPick.Image)?.name?.let { current?.backgroundNamed(it) } ?: background

    var loaded by mutableStateOf(false)
        private set

    suspend fun load() {
        try {
            withContext(Dispatchers.IO) { prepareFolders() }
            switching.withLock {
                setups.start(picked)
                restoreSaved()
            }
        } finally {
            loaded = true
        }
        scope.launch {
            setups.awaitLoaded()
            switching.withLock { setups.seed() }
            if (setups.shown != picked) request(picked, SwitchFrom.NewFiles).await()
        }
    }

    @WorkerThread
    private fun prepareFolders() {
        runCatching { dirs.ensureDefault(defaultFiles()) { context.assets.open("$DEFAULT_ASSETS/$it").use { s -> s.readBytes() } } }
            .onFailure { Log.e(TAG, "the default preset isn't complete", it) }
    }

    private fun defaultFiles(): List<String> =
        listOf(PresetDirs.COLORS) + context.assets.list("$DEFAULT_ASSETS/${PresetDirs.BACKGROUNDS}").orEmpty().map { "${PresetDirs.BACKGROUNDS}/$it" }

    private suspend fun restoreSaved() {
        presets = withContext(Dispatchers.IO) { scan() }
        val preset = presets.firstOrNull { it.name == picked } ?: return
        current = preset
        Palette.apply(preset.colors)
        val bg = backgroundOf(preset, report = false)
        val changed = bg != background
        background = bg
        refreshLiveWallpaper()
        if (changed && wallpaper != null && !liveWallpaperActive) wallpaper = decodeWallpaper(bg)
        if (changed) changeListeners.forEach { it() }
    }

    suspend fun rescan() {
        presets = withContext(Dispatchers.IO) { scan() }
    }

    @WorkerThread
    private fun scan(): List<Preset> = dirs.scan { name, e -> Log.w(TAG, "bad preset $name", e) }

    private val downloading = Mutex()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun ensureRelease(): Job =
        scope.launch {
            val swapped =
                downloading.withLock {
                    if (release.isCurrent()) return@launch
                    downloadRelease()
                }
            if (swapped) {
                request(picked, SwitchFrom.NewFiles).await()
                onGuest { onConfigChanged() }
            }
        }

    private suspend fun downloadRelease(): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val files = ReleaseFiles.parse(context.assetText(OmarchyRelease.RELEASE_FILES))
                check(files.ref == OmarchyRelease.RELEASE) { "${OmarchyRelease.RELEASE_FILES} is for ${files.ref}, rerun scripts/fetch-preset-colors.sh" }
                release.download(files) {}
            }.onFailure { Log.e(TAG, "Omarchy's files weren't downloaded", it) }.isSuccess
        }

    private val guestLock = Mutex()

    private suspend fun <T> onGuest(write: () -> T): T = guestLock.withLock { withContext(Dispatchers.IO) { write() } }

    private suspend fun render(preset: Preset) {
        if (!isLinux()) return
        val rendered =
            onGuest {
                runCatching {
                    guest.render(preset)
                    onConfigChanged()
                    guest.recolorTerminals(preset)
                }.onFailure { Log.e(TAG, "preset ${preset.name} not written to the guest", it) }
                    .isSuccess
            }
        if (rendered) hookRuns.trySend(preset)
    }

    private val hookRuns =
        Channel<Preset>(Channel.CONFLATED).also { runs ->
            scope.launch(Dispatchers.IO) {
                for (preset in runs) {
                    runCatching { guest.runHooks(preset) { Log.w(TAG, it) } }
                        .onFailure { Log.w(TAG, "theme-set hooks for ${preset.name} didn't run", it) }
                }
            }
        }

    suspend fun renderGuest() {
        switching.withLock { setups.linuxReady() }
        val preset = current ?: return
        onGuest {
            guest.render(preset)
            background?.let(guest::linkBackground)
        }
        hookRuns.trySend(preset)
    }

    private suspend fun showBackground(file: File?) {
        background = file
        val decoded = if (liveWallpaperActive) null else decodeWallpaper(file)
        if (background != file) return
        wallpaper = decoded
        if (file != null && isLinux()) {
            guestLock.withLock {
                if (background == file) withContext(Dispatchers.IO) { guest.linkBackground(file) }
            }
        }
        changeListeners.forEach { it() }
    }

    /** Linux can't read HEIC or GIF. */
    suspend fun addBackground(uri: Uri): File? {
        val preset = current ?: return null
        return withContext(Dispatchers.IO) {
            val dir = File(preset.dir, PresetDirs.BACKGROUNDS)
            val type = context.contentResolver.getType(uri)
            val ext =
                when (type) {
                    "image/png" -> "png"
                    "image/webp" -> "webp"
                    else -> "jpg"
                }
            val out = File(dir, "image-${System.currentTimeMillis()}.$ext")
            runCatching {
                check(out.reachedWithoutLinks(context.filesDir)) { "a folder on the way to $out is a link" }
                val input = context.contentResolver.openInputStream(uri) ?: throw FileNotFoundException(uri.toString())
                if (type in listOf("image/png", "image/webp", "image/jpeg")) {
                    input.use { i -> writeAtomically(out) { i.copyTo(it) } }
                } else {
                    val bmp = input.use(BitmapFactory::decodeStream) ?: error("can't decode $type")
                    writeAtomically(out) { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                }
                out
            }.onFailure {
                out.delete()
                Log.e(TAG, "background not added", it)
            }.getOrNull()
        }
    }

    suspend fun removeBackground(file: File) {
        val preset = current ?: return
        if (!preset.isOwnBackground(file)) return
        withContext(Dispatchers.IO) { file.delete() }
        if (style.style[Style.LOCK_WALLPAPER] == file.name) setWallpaper(WallpaperPlace.Lock, WallpaperPick.Image())
        if (file != background) return
        style.update { it.with(Style.BACKGROUND, null) }
        showBackground(withContext(Dispatchers.IO) { preset.backgrounds().firstOrNull() })
    }

    fun managed() = guest.managed(current ?: savedPreset())

    private fun savedPreset(): Preset? = runCatching { dirs.load(picked) }.getOrNull()

    companion object {
        const val GUEST_DIR = ".config/nebulauncher/presets"

        private const val DEFAULT_ASSETS = "presets/default"
        private const val LAST_ANIMATED = "last_animated"

        val changeListeners = CopyOnWriteArraySet<() -> Unit>()

        fun prefs(context: Context) = context.getSharedPreferences("themes", Context.MODE_PRIVATE)

        class SavedWallpaper(
            val colors: Map<String, String>,
            val sources: Map<WallpaperPlace, WallpaperSource>,
        )

        /** Android can run the wallpaper service without the launcher (e.g. after a reboot). */
        @WorkerThread
        fun savedWallpaper(
            context: Context,
            places: Set<WallpaperPlace>,
        ): SavedWallpaper {
            val saved = StyleStore.read(context)
            val preset = runCatching { PresetDirs(LauncherData.presetsDir(context)).load(saved[Style.PRESET] ?: PresetDirs.DEFAULT) }.getOrNull()
            val bg = preset?.backgroundFor(saved[Style.BACKGROUND])
            return SavedWallpaper(
                preset?.colors.orEmpty(),
                places.associateWith { place ->
                    when (val pick = saved.wallpaperOn(place)) {
                        is WallpaperPick.Animated -> WallpaperSource(bg, pick.file)
                        is WallpaperPick.Image -> WallpaperSource(pick.name?.let { preset?.backgroundNamed(it) } ?: bg, null)
                    }
                },
            )
        }
    }
}
