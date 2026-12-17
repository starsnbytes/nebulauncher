package dev.nebulauncher.preset

import android.util.Log
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.nebulauncher.upgrade.Managed
import dev.nebulauncher.upgrade.reachedWithoutLinks
import dev.nebulauncher.upgrade.writeAtomically
import dev.nebulauncher.widgets.WidgetEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "presets"

class PresetStatus(
    val preset: String,
    val own: Boolean,
)

class PresetChange(
    val setup: Setup?,
) {
    val style get() = setup?.style
}

interface SetupLook {
    val style: Style
    val styleReadAtStart: Boolean
    val widgetDir: File

    fun updateStyle(change: (Style) -> Style)

    suspend fun awaitWidgets()

    suspend fun flushHome()

    suspend fun applyLayout(text: String)

    suspend fun swapWidgets(change: suspend (File) -> Unit)
}

private class LauncherLook(
    private val store: StyleStore,
    private val widgets: WidgetEngine,
) : SetupLook {
    override val style get() = store.style
    override val styleReadAtStart get() = store.readAtStart
    override val widgetDir get() = widgets.dir

    override fun updateStyle(change: (Style) -> Style) = store.update(change)

    override suspend fun awaitWidgets() {
        snapshotFlow { widgets.allLoaded }.first { it }
    }

    override suspend fun flushHome() = widgets.home.flush()

    override suspend fun applyLayout(text: String) {
        widgets.home.applyText(text)
    }

    override suspend fun swapWidgets(change: suspend (File) -> Unit) = widgets.swap(change)
}

class PresetSetups(
    private val look: SetupLook,
    presetsDir: File,
    private val layoutFile: File,
    private val guestHome: File,
    private val linuxInstalled: () -> Boolean,
    stock: (String) -> ByteArray?,
    private val guestDefaults: () -> List<Managed>,
    private val recordStock: (File, ByteArray) -> Unit,
    private val recordGuest: (File, ByteArray) -> Unit,
    recordFile: File,
) {
    constructor(
        style: StyleStore,
        presetsDir: File,
        widgets: WidgetEngine,
        layoutFile: File,
        guestHome: File,
        linuxInstalled: () -> Boolean,
        stock: (String) -> ByteArray?,
        guestDefaults: () -> List<Managed>,
        recordStock: (File, ByteArray) -> Unit,
        recordGuest: (File, ByteArray) -> Unit,
        recordFile: File,
    ) : this(LauncherLook(style, widgets), presetsDir, layoutFile, guestHome, linuxInstalled, stock, guestDefaults, recordStock, recordGuest, recordFile)

    private val folders = SetupFolders(presetsDir, stock)
    private val record = SetupRecord(recordFile)

    var shown: String? = null
        private set

    var status by mutableStateOf<PresetStatus?>(null)
        private set

    private var leftStyle: Style? = null

    @WorkerThread
    fun retained(): Set<String> = runCatching { folders.retained() }.onFailure { Log.e(TAG, "the presets' widgets can't be listed", it) }.getOrDefault(emptySet())

    suspend fun start(picked: String) {
        val live = withContext(Dispatchers.IO) { runCatching { record.live() }.getOrNull() ?: picked }
        if (!look.styleReadAtStart) {
            val keys = load(live).getOrNull()?.style
            if (keys != null || live != picked) look.updateStyle { it.withPreset(live, keys) }
        }
        shown = live
        status = statusOf(live)
    }

    suspend fun awaitLoaded() = look.awaitWidgets()

    suspend fun seed() {
        look.flushHome()
        withContext(Dispatchers.IO) {
            runCatching { folders.seed(live(look.style), defaults()) }.onFailure { Log.e(TAG, "the setup wasn't saved into ${PresetDirs.DEFAULT}", it) }
        }
    }

    suspend fun linuxReady() {
        val preset = shown ?: return
        val setup = load(preset).getOrNull() ?: return
        withContext(Dispatchers.IO) {
            runCatching { putMissingExtras(setup) }.onFailure { Log.e(TAG, "the Linux files of $preset weren't all written", it) }
        }
    }

    fun noteLeft(
        old: Style,
        oldPreset: String,
        picked: String,
    ) {
        if (leftStyle == null && oldPreset == shown && picked != shown) leftStyle = old
    }

    suspend fun change(
        name: String,
        known: (String) -> Boolean,
    ): PresetChange? {
        val leaving = shown ?: return null
        val outgoing = leftStyle ?: look.style
        leftStyle = null
        if (name == leaving || !known(name)) return null
        if (known(leaving) && !leave(leaving, outgoing)) return null
        val loaded = load(name)
        return if (loaded.isSuccess) PresetChange(loaded.getOrNull()) else null
    }

    suspend fun putUp(
        name: String,
        change: PresetChange?,
    ) {
        if (change == null) return
        shown = name
        withContext(Dispatchers.IO) { runCatching { record.setLive(name) }.onFailure { Log.e(TAG, "which preset is up wasn't saved", it) } }
        status = statusOf(name)
        change.setup?.let { apply(name, it) }
    }

    suspend fun reset(picked: String): Boolean =
        changeShown(picked) { preset ->
            if (moveAside(preset, "reset", folders::reset)) {
                reshow(preset)
                true
            } else {
                false
            }
        }

    suspend fun makeDefault(picked: String): Boolean = changeShown(picked) { preset -> moveAside(preset, "made the default", folders::makeDefault) }

    suspend fun saveShown(picked: String): Boolean {
        val preset = shown ?: return false
        return preset == picked && leave(preset, look.style)
    }

    suspend fun renamed(
        from: String,
        to: String,
    ) {
        if (shown != from) return
        shown = to
        withContext(Dispatchers.IO) { runCatching { record.setLive(to) }.onFailure { Log.e(TAG, "which preset is up wasn't saved", it) } }
        status = statusOf(to)
    }

    private suspend fun changeShown(
        picked: String,
        change: suspend (String) -> Boolean,
    ): Boolean {
        val preset = shown ?: return false
        val changed = if (preset == picked) change(preset) else false
        status = statusOf(preset)
        return changed
    }

    private suspend fun reshow(preset: String) {
        val setup = load(preset).getOrNull() ?: return
        setup.style?.let { keys -> look.updateStyle { it.withSetupKeys(keys) } }
        apply(preset, setup)
    }

    private suspend fun statusOf(preset: String): PresetStatus = PresetStatus(preset, withContext(Dispatchers.IO) { runCatching { folders.hasOwn(preset) }.getOrDefault(false) })

    private suspend fun leave(
        preset: String,
        style: Style,
    ): Boolean {
        look.flushHome()
        return withContext(Dispatchers.IO) {
            runCatching { folders.save(preset, live(style), defaults()) }.onFailure { Log.e(TAG, "the setup of $preset wasn't saved", it) }.isSuccess
        }
    }

    private suspend fun load(preset: String): Result<Setup?> =
        withContext(Dispatchers.IO) { runCatching { folders.load(preset) }.onFailure { Log.e(TAG, "the setup of $preset can't be read", it) } }

    private suspend fun moveAside(
        preset: String,
        what: String,
        move: (String, Setup, (String) -> ByteArray?, String) -> File?,
    ): Boolean {
        look.flushHome()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
        return withContext(Dispatchers.IO) {
            runCatching { move(preset, live(look.style), defaults(), stamp) }.onFailure { Log.e(TAG, "the setup of $preset wasn't $what", it) }.getOrNull() != null
        }
    }

    private suspend fun apply(
        preset: String,
        setup: Setup,
    ) {
        runCatching { look.swapWidgets { dir -> putWidgets(dir, setup) } }.onFailure { Log.e(TAG, "the widgets of $preset weren't all put up", it) }
        setup.layout?.let { look.applyLayout(it) }
        withContext(Dispatchers.IO) {
            runCatching { if (linuxInstalled()) putExtras(setup) }.onFailure { Log.e(TAG, "the Linux files of $preset weren't all written", it) }
        }
    }

    @WorkerThread
    private fun putWidgets(
        dir: File,
        setup: Setup,
    ) {
        val live = SetupFiles.widgetsIn(dir)
        for (name in live.keys - setup.widgets.keys) File(dir, name).delete()
        for ((name, bytes) in setup.widgets) {
            val file = File(dir, name)
            if (file.bytesOrNull()?.contentEquals(bytes) != true) writeAtomically(file, bytes)
            if (name in setup.stock) recordStock(file, bytes)
        }
    }

    @WorkerThread
    private fun putExtras(setup: Setup) {
        val defaults = defaults()
        for ((name, path) in SetupFiles.EXTRAS) {
            val own = setup.extras[name]
            val bytes = own ?: defaults(name) ?: continue
            val file = guestExtra(path) ?: continue
            if (file.bytesOrNull()?.contentEquals(bytes) != true) writeAtomically(file, bytes)
            if (own == null) recordGuest(file, bytes)
        }
    }

    @WorkerThread
    private fun putMissingExtras(setup: Setup) {
        for ((name, path) in SetupFiles.EXTRAS) {
            val bytes = setup.extras[name] ?: continue
            val file = guestExtra(path) ?: continue
            if (!file.exists()) writeAtomically(file, bytes)
        }
    }

    private fun guestExtra(path: String) = File(guestHome, path).takeIf { it.reachedWithoutLinks(guestHome.absoluteFile.parentFile) }

    @WorkerThread
    private fun live(style: Style) =
        Setup(
            StyleFile.encodePerPreset(style),
            layoutFile.textOrNull(),
            SetupFiles.widgetsIn(look.widgetDir),
            if (linuxInstalled()) SetupFiles.EXTRAS.mapNotNull { (name, path) -> guestExtra(path)?.bytesOrNull()?.let { name to it } }.toMap() else emptyMap(),
        )

    @WorkerThread
    private fun defaults(): (String) -> ByteArray? {
        val managed = guestDefaults().associateBy { it.file }
        return { name -> SetupFiles.EXTRAS[name]?.let { managed[File(guestHome, it)] }?.let { runCatching { it.content() }.getOrNull() } }
    }
}
