package dev.nebulauncher.widgets

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.util.SizeF
import android.util.SparseIntArray
import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import dev.nebulauncher.Runtime
import java.io.File
import java.util.UUID

data class NativeWidgetPlacement(
    val screen: Screen,
    val slot: String,
    val provider: String,
)

class NativeWidgets(
    context: Context,
    private val runtime: Runtime,
) {
    private val appContext = context.applicationContext
    private val host =
        object : AppWidgetHost(appContext, HOST_ID) {
            fun clearAll() = clearViews()
        }
    val manager: AppWidgetManager = AppWidgetManager.getInstance(appContext)
    private val store = NativeWidgetStore(File(appContext.noBackupFilesDir, FILE))
    val bindings = mutableStateListOf<NativeWidgetBinding>().apply { addAll(store.read()) }
    val placements = mutableStateListOf<NativeWidgetPlacement>()
    private var listening = false
    private var viewOwner: Activity? = null
    private var providers: List<AppWidgetProviderInfo>? = null
    private val sizes = mutableMapOf<Int, Pair<Int, Int>>()

    fun owner(): String = runtime.presets.picked

    fun binding(
        owner: String,
        slot: String,
    ): NativeWidgetBinding? = bindings.firstOrNull { it.owner == owner && it.slot == slot }

    fun binding(slot: String): NativeWidgetBinding? = binding(owner(), slot)

    fun installedProviders(refresh: Boolean = false): List<AppWidgetProviderInfo> {
        val cached = providers
        if (cached != null && !refresh) return cached
        val list =
            runCatching { manager.getInstalledProvidersForProfile(Process.myUserHandle()) }
                .onFailure { Log.w("native-widgets", "can't list installed widget providers", it) }
                .getOrDefault(emptyList())
        providers = list
        return list
    }

    fun providerInfo(provider: String): AppWidgetProviderInfo? =
        installedProviders().firstOrNull { it.provider.flattenToString() == provider }
            ?: installedProviders(refresh = true).firstOrNull { it.provider.flattenToString() == provider }

    fun component(provider: String): ComponentName? = ComponentName.unflattenFromString(provider)

    fun newSlot(owner: String): String {
        while (true) {
            val slot = "nw-" + UUID.randomUUID().toString().replace("-", "").take(12)
            if (bindings.none { it.owner == owner && it.slot == slot }) return slot
        }
    }

    fun allocate(): Int = host.allocateAppWidgetId()

    fun bind(
        hostId: Int,
        provider: ComponentName,
    ): Boolean = runCatching { manager.bindAppWidgetIdIfAllowed(hostId, provider) }.getOrDefault(false)

    fun info(hostId: Int): AppWidgetProviderInfo? = runCatching { manager.getAppWidgetInfo(hostId) }.getOrNull()

    fun startConfigure(
        activity: Activity,
        hostId: Int,
        requestCode: Int,
    ) {
        host.startAppWidgetConfigureActivityForResult(activity, hostId, 0, requestCode, null)
    }

    fun delete(hostId: Int) {
        sizes.remove(hostId)
        runCatching { host.deleteAppWidgetId(hostId) }
            .onFailure { Log.w("native-widgets", "can't delete app widget $hostId", it) }
    }

    fun startListening() {
        if (listening) return
        listening = true
        host.startListening()
    }

    fun stopListening() {
        if (!listening) return
        listening = false
        host.stopListening()
    }

    fun clearHostViews() {
        host.clearAll()
        viewOwner = null
    }

    fun clearViews(activity: Activity) {
        if (viewOwner !== activity) return
        host.clearAll()
        viewOwner = null
    }

    fun view(
        activity: Activity,
        binding: NativeWidgetBinding,
    ): AppWidgetHostView? {
        val info = info(binding.hostId) ?: return null
        if (info.provider.flattenToString() != binding.provider) return null
        if (viewOwner !== activity) {
            host.clearAll()
            viewOwner = activity
        }
        return runCatching { host.createView(activity, binding.hostId, info) }
            .onFailure { Log.w("native-widgets", "can't draw app widget ${binding.hostId}", it) }
            .getOrNull()
            ?.also { it.setPadding(0, 0, 0, 0) }
    }

    fun updateColors(
        context: Context,
        view: AppWidgetHostView,
        colors: Map<String, Int>,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val resources = context.resources
        val overrides = SparseIntArray()
        colors.forEach { (name, color) ->
            val id = resources.getIdentifier(name, "color", "android")
            if (id != 0) overrides.put(id, color)
        }
        if (overrides.size() > 0) view.setColorResources(overrides)
    }

    fun clearColors(view: AppWidgetHostView) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        view.resetColorResources()
    }

    fun updateSize(
        hostId: Int,
        widthDp: Int,
        heightDp: Int,
    ) {
        if (bindings.none { it.hostId == hostId } || widthDp <= 0 || heightDp <= 0) return
        val size = widthDp to heightDp
        if (sizes[hostId] == size) return
        sizes[hostId] = size
        val options =
            Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, widthDp)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, widthDp)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, heightDp)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, heightDp)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(SizeF(widthDp.toFloat(), heightDp.toFloat())))
                }
            }
        manager.updateAppWidgetOptions(hostId, options)
    }

    fun upsert(binding: NativeWidgetBinding) {
        val index = bindings.indexOfFirst { it.owner == binding.owner && it.slot == binding.slot }
        val previous = bindings.getOrNull(index)
        if (previous != null) {
            if (previous.hostId != binding.hostId) delete(previous.hostId)
            bindings[index] = binding
        } else {
            bindings += binding
        }
        save()
    }

    fun release(
        owner: String,
        slot: String,
    ) {
        val index = bindings.indexOfFirst { it.owner == owner && it.slot == slot }
        if (index < 0) return
        delete(bindings.removeAt(index).hostId)
        save()
    }

    fun releaseOwner(owner: String) {
        val removed = bindings.filter { it.owner == owner }
        if (removed.isEmpty()) return
        bindings.removeAll { it.owner == owner }
        removed.forEach { delete(it.hostId) }
        save()
    }

    fun cleanupOrphans(keep: Set<Int>) {
        val known = bindings.mapTo(HashSet()) { it.hostId } + keep
        for (id in host.appWidgetIds) if (id !in known) delete(id)
    }

    fun onPackageRemoved(
        packageName: String,
        replacing: Boolean,
    ) {
        if (replacing) return
        pruneMissingPackages()
    }

    fun pruneMissingPackages() {
        val missing =
            bindings.filter { binding ->
                val packageName = binding.provider.substringBefore('/')
                runCatching { appContext.packageManager.getPackageInfo(packageName, 0) }.isFailure
            }
        if (missing.isEmpty()) return
        val gone = missing.mapTo(HashSet()) { it.owner to it.slot }
        bindings.removeAll { (it.owner to it.slot) in gone }
        missing.forEach { delete(it.hostId) }
        save()
    }

    fun remove(slot: String) {
        placements.removeAll { it.slot == slot }
        release(owner(), slot)
    }

    fun renameOwner(
        from: String,
        to: String,
    ) {
        if (from == to) return
        var changed = false
        for (i in bindings.indices) {
            if (bindings[i].owner != from) continue
            bindings[i] = bindings[i].copy(owner = to)
            changed = true
        }
        if (changed) save()
    }

    fun sync(
        owner: String,
        screens: Map<Screen, HomeLayout>,
        prune: Boolean = true,
    ) {
        val desired = LinkedHashMap<String, NativeWidgetPlacement>()
        for ((screen, layout) in screens) {
            for (entry in layout.pages) {
                if (entry !is TilePage) continue
                for (tile in entry.tiles) {
                    if (tile !is NativeWidgetTile) continue
                    val placement = NativeWidgetPlacement(screen, tile.slot, tile.provider)
                    val previous = desired.putIfAbsent(tile.slot, placement)
                    if (previous != null) {
                        Log.w("native-widgets", "slot ${tile.slot} appears more than once in $owner; using its first tile")
                    }
                }
            }
        }
        if (prune) {
            val validHosts = host.appWidgetIds.toSet()
            val reconciled =
                reconcileNativeWidgetBindings(
                    bindings.toList(),
                    owner,
                    desired.mapValues { it.value.provider },
                    validHosts,
                ) { id -> manager.getAppWidgetInfo(id)?.provider?.flattenToString() }
            if (reconciled.removed.isNotEmpty()) {
                bindings.clear()
                bindings += reconciled.kept
                reconciled.removed.forEach { delete(it.hostId) }
                save()
            }
        }
        val next = desired.values.toList()
        if (placements != next) {
            placements.clear()
            placements += next
        }
    }

    private fun save() {
        runCatching { store.write(bindings.toList()) }
            .onFailure { Log.w("native-widgets", "can't save native widget bindings", it) }
    }

    private companion object {
        const val HOST_ID = 0x4e42
        const val FILE = "native-widgets.json"
    }
}
