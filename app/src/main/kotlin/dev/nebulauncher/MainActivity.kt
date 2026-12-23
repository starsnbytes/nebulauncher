package dev.nebulauncher

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.Context
import android.content.IntentFilter
import android.os.Bundle
import android.os.Process
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.derivedStateOf
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.content.edit
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import dev.nebulauncher.widgets.render.BrowserPages
import dev.nebulauncher.ui.ImagePicker
import dev.nebulauncher.ui.WidgetAsks
import dev.nebulauncher.ui.Palette
import dev.nebulauncher.preset.Style
import dev.nebulauncher.ui.KeyIndicated
import dev.nebulauncher.ui.LauncherDirection
import dev.nebulauncher.ui.keyPressed
import dev.nebulauncher.ui.keysFocused
import dev.nebulauncher.ui.keysStartAgain
import dev.nebulauncher.ui.movesFocus
import dev.nebulauncher.ui.home.panelOf
import dev.nebulauncher.ui.LauncherStyle
import dev.nebulauncher.ui.SystemBarsEffect
import dev.nebulauncher.ui.applySystemBars
import dev.nebulauncher.ui.showNavigationBar
import dev.nebulauncher.ui.showStatusBar
import dev.nebulauncher.ui.home.LauncherRoot
import dev.nebulauncher.ui.home.LauncherState
import dev.nebulauncher.ui.home.PromptRequest
import dev.nebulauncher.ui.home.showsSystemWallpaper
import dev.nebulauncher.widgets.sharing.Share
import dev.nebulauncher.widgets.NativeWidgetBinding
import dev.nebulauncher.widgets.Screen
import dev.nebulauncher.storage.LauncherData
import dev.nebulauncher.system.AppLanguage
import dev.nebulauncher.system.registerNotExported

class MainActivity : ComponentActivity() {
    private val runtime get() = (application as App).runtime
    private val state = LauncherState()
    private val imagePicker = ImagePicker(this) { runtime }
    private val asks = WidgetAsks(this)
    private var pendingNativeHostId: Int? = null
    private var pendingNativeSlot: String? = null
    private var pendingNativeProvider: String? = null
    private var pendingNativeOwner: String? = null
    private var pendingNativeNew = false
    private var pendingNativePage: Int? = null
    private var pendingNativeScreen: Screen? = null
    private var addNativePage: Int? = null
    private var addNativeScreen: Screen? = null
    private var pickerGeneration = 0
    private var nativePackageReceiver: BroadcastReceiver? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        AppLanguage.applyTo(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (application !is App) {
            finish()
            return
        }
        applySystemBars(this, Palette.isLight)
        runtime.start()
        restoreNativeWidgetState(savedInstanceState)
        runtime.widgets.nativeWidgets.cleanupOrphans(setOfNotNull(pendingNativeHostId))
        state.onSettings = { page -> runtime.openSettings(page) }
        state.onAddAndroidWidget = {
            addNativePage = state.currentPage
            addNativeScreen = runtime.widgets.layout.screen
            showNativeWidgetPicker()
        }
        state.onSelectAndroidWidget = { provider ->
            beginNativeWidget(provider, slot = null, fresh = true, page = addNativePage, screen = addNativeScreen)
        }
        state.onBindAndroidWidget = { slot, provider -> bindNativeWidgetPlaceholder(slot, provider) }
        setContent {
            KeyIndicated { LauncherDirection { LauncherRoot(runtime, state) } }
            SystemBarsEffect(this@MainActivity)
            val fullScreen by remember { derivedStateOf { state.fullScreen && runtime.widgets.openScreen == null } }
            val statusBar = LauncherStyle.style[Style.STATUS_BAR_SHOWN] && !fullScreen
            LaunchedEffect(statusBar) { showStatusBar(this@MainActivity, statusBar) }
            val navigationBar = LauncherStyle.style[Style.NAVIGATION_BAR_SHOWN]
            LaunchedEffect(navigationBar) { showNavigationBar(this@MainActivity, navigationBar) }
            val wallpaper = showsSystemWallpaper(runtime.launcherReady, runtime.presets.liveWallpaperActive)
            LaunchedEffect(wallpaper) {
                if (wallpaper) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
                }
            }
        }
        handleDebugExec(intent)
        handleSharedWidget(intent)
        lifecycleScope.launch {
            snapshotFlow { runtime.launcherReady }.first { it }
            withResumed { requestHomeRole() }
        }
    }

    private fun requestHomeRole() {
        val roles = getSystemService(RoleManager::class.java)
        if (!roles.isRoleAvailable(RoleManager.ROLE_HOME) || roles.isRoleHeld(RoleManager.ROLE_HOME)) return
        val prefs = LauncherData.prefs(this)
        if (prefs.getBoolean("home_role_asked", false)) return
        prefs.edit { putBoolean("home_role_asked", true) }
        @Suppress("DEPRECATION")
        startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), 1)
    }

    private fun handleDebugExec(intent: Intent) {
        if (!BuildConfig.DEBUG) return
        intent.getStringExtra("exec")?.let(runtime::launchApp)
        intent.getStringExtra("preset")?.let { name ->
            lifecycleScope.launch {
                snapshotFlow { runtime.presets.loaded }.first { it }
                if (runtime.presets.presets.any { it.name == name }) runtime.presets.switchTo(name) else Log.w("debug", "no preset $name")
            }
        }
    }

    private fun handleSharedWidget(intent: Intent) {
        if (intent.action != Intent.ACTION_VIEW) return
        val data = intent.data ?: return
        if (data.scheme != "https" || data.host != Share.HOST || !data.path.orEmpty().startsWith(Share.PATH)) return
        state.shared = data.toString()
    }

    override fun onResume() {
        super.onResume()
        away = false
        runtime.wm.focus(null)
        runtime.keyboard.imagePicker = imagePicker
        asks.resumed(runtime)
        removeStaleWindowTasks()
        // Android shows pinned shortcuts only to the default home app.
        runtime.androidApps.checkShortcutAccess()
        lifecycleScope.launch { runtime.presets.refreshLiveWallpaper() }
    }

    /** Android's task list goes through the system for each task, a few ms each. */
    private fun removeStaleWindowTasks() {
        lifecycleScope.launch {
            val windows =
                withContext(Dispatchers.IO) {
                    getSystemService(ActivityManager::class.java).appTasks.mapNotNull { task ->
                        val data = runCatching { task.taskInfo?.baseIntent?.data }.getOrNull() ?: return@mapNotNull null
                        if (data.scheme == "omarchy" && data.host == "window") task to data.lastPathSegment else null
                    }
                }
            val stale = windows.filter { (_, handle) -> runtime.wm.windowByHandle(handle) == null }.map { it.first }
            // Android throws on finishing a task that's already gone.
            if (stale.isNotEmpty()) withContext(Dispatchers.IO) { stale.forEach { runCatching { it.finishAndRemoveTask() } } }
        }
    }

    private var away = false

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (application !is App) return
        val nothingOpen =
            state.drawer.value == 0f && state.pulled == null && !state.homeMenuOpen && state.shared == null &&
                state.sharing == null && runtime.widgets.openScreen == null && state.editing == null
        val homePressed = !away && intent.hasCategory(Intent.CATEGORY_HOME)
        if (homePressed && nothingOpen) state.onHomeAgain()
        if (homePressed) {
            runtime.terminals.deactivate()
            currentFocus?.let {
                getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0)
                it.clearFocus()
            }
        }
        state.close()
        if (!away) state.closePull()
        state.closeScreens()
        runtime.widgets.openScreen = null
        state.editing = null
        handleDebugExec(intent)
        handleSharedWidget(intent)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        runtime.androidApps.openAnimation.touched(window.decorView, event)
        return super.dispatchTouchEvent(event)
    }

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) keyPressed(window.decorView)
        if (event.isMetaPressed && event.action == KeyEvent.ACTION_DOWN && shortcut(event.keyCode, repeat = event.repeatCount > 0)) return true
        if (event.keyCode != KeyEvent.KEYCODE_BACK && runtime.terminals.active != null && runtime.keyboard.handle(event)) return true
        if (movesFocus(event.keyCode) && event.action == KeyEvent.ACTION_DOWN) {
            if (keysStartAgain(window.decorView) || !keysFocused(window.decorView) && state.focusHome()) return true
        }
        return super.dispatchKeyEvent(event) || escapeAsBack(event)
    }

    override fun onStart() {
        super.onStart()
        runtime.widgets.nativeWidgets.pruneMissingPackages()
        if (nativePackageReceiver == null) {
            nativePackageReceiver =
                registerNotExported(IntentFilter(Intent.ACTION_PACKAGE_REMOVED).apply { addDataScheme("package") }) { intent ->
                    val packageName = intent.data?.schemeSpecificPart ?: return@registerNotExported
                    runtime.widgets.nativeWidgets.onPackageRemoved(packageName, intent.getBooleanExtra(Intent.EXTRA_REPLACING, false))
                }
        }
        runtime.widgets.nativeWidgets.startListening()
        runtime.widgets.homeStarted()
        runtime.screenStarted()
        BrowserPages.started(true)
    }

    /** Android sends the lift of keys held as home goes, like Super, elsewhere. */
    override fun onPause() {
        super.onPause()
        runtime.keyboard.releaseHeld()
        if (runtime.keyboard.imagePicker === imagePicker) runtime.keyboard.imagePicker = null
        asks.paused(runtime)
    }

    override fun onStop() {
        super.onStop()
        away = true
        state.closeNow()
        runtime.usage.settle()
        runtime.widgets.homeStopped()
        runtime.widgets.nativeWidgets.stopListening()
        nativePackageReceiver?.let { runCatching { unregisterReceiver(it) } }
        nativePackageReceiver = null
        runtime.screenStopped()
        BrowserPages.started(false)
    }

    override fun onDestroy() {
        if (application is App) runtime.widgets.nativeWidgets.clearViews(this)
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        pendingNativeHostId?.let { outState.putInt(PENDING_NATIVE_ID, it) }
        pendingNativeSlot?.let { outState.putString(PENDING_NATIVE_SLOT, it) }
        pendingNativeProvider?.let { outState.putString(PENDING_NATIVE_PROVIDER, it) }
        pendingNativeOwner?.let { outState.putString(PENDING_NATIVE_OWNER, it) }
        if (pendingNativeNew) outState.putBoolean(PENDING_NATIVE_NEW, true)
        pendingNativePage?.let { outState.putInt(PENDING_NATIVE_PAGE, it) }
        pendingNativeScreen?.let { outState.putString(PENDING_NATIVE_SCREEN, it.key) }
        super.onSaveInstanceState(outState)
    }

    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?,
    ) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_NATIVE_BIND -> {
                val id = pendingNativeHostId ?: return
                if (resultCode != RESULT_OK) {
                    discardNativeWidget()
                    return
                }
                val selected = data?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id) ?: id
                if (selected != id) {
                    runtime.widgets.nativeWidgets.delete(id)
                    pendingNativeHostId = selected
                }
                finishNativeBind(selected)
            }
            REQUEST_NATIVE_CONFIGURE -> {
                val id = pendingNativeHostId ?: return
                if (resultCode == RESULT_OK) commitNativeWidget(id) else discardNativeWidget()
            }
        }
    }

    private fun restoreNativeWidgetState(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) return
        pendingNativeHostId = savedInstanceState.getInt(PENDING_NATIVE_ID, -1).takeIf { it >= 0 }
        pendingNativeSlot = savedInstanceState.getString(PENDING_NATIVE_SLOT)
        pendingNativeProvider = savedInstanceState.getString(PENDING_NATIVE_PROVIDER)
        pendingNativeOwner = savedInstanceState.getString(PENDING_NATIVE_OWNER)
        pendingNativeNew = savedInstanceState.getBoolean(PENDING_NATIVE_NEW, false)
        pendingNativePage =
            if (savedInstanceState.containsKey(PENDING_NATIVE_PAGE)) savedInstanceState.getInt(PENDING_NATIVE_PAGE) else null
        pendingNativeScreen =
            savedInstanceState.getString(PENDING_NATIVE_SCREEN)?.let { key -> Screen.entries.firstOrNull { it.key == key } }
    }

    private fun showNativeWidgetPicker() {
        if (pendingNativeHostId != null) return
        val generation = ++pickerGeneration
        state.androidWidgetProviders = emptyList()
        lifecycleScope.launch {
            val providers =
                withContext(Dispatchers.IO) {
                    runCatching {
                        runtime.widgets.nativeWidgets.installedProviders(refresh = true)
                            .filter { it.widgetCategory == 0 || (it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN) != 0 }
                    }.getOrDefault(emptyList())
                }
            if (generation == pickerGeneration && state.androidWidgetProviders != null) state.androidWidgetProviders = providers
        }
    }

    private fun bindNativeWidgetPlaceholder(
        slot: String,
        provider: String,
    ) {
        val info = runtime.widgets.nativeWidgets.providerInfo(provider) ?: return
        beginNativeWidget(info, slot, fresh = false, page = null, screen = null)
    }

    private fun beginNativeWidget(
        providerInfo: AppWidgetProviderInfo,
        slot: String?,
        fresh: Boolean,
        page: Int?,
        screen: Screen?,
    ) {
        if (pendingNativeHostId != null) return
        val native = runtime.widgets.nativeWidgets
        val owner = native.owner()
        val actualSlot = if (fresh) native.newSlot(owner) else slot ?: return
        val provider = providerInfo.provider
        val id = native.allocate()
        pendingNativeHostId = id
        pendingNativeSlot = actualSlot
        pendingNativeProvider = provider.flattenToString()
        pendingNativeOwner = owner
        pendingNativeNew = fresh
        pendingNativePage = if (fresh) page ?: state.currentPage else null
        pendingNativeScreen = if (fresh) screen ?: runtime.widgets.layout.screen else null
        val allowed =
            try {
                native.bind(id, provider)
            } catch (e: Exception) {
                Log.w("native-widgets", "can't bind app widget $id", e)
                discardNativeWidget()
                return
            }
        if (allowed) {
            finishNativeBind(id)
            return
        }
        try {
            startActivityForResult(
                Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, provider)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, Process.myUserHandle()),
                REQUEST_NATIVE_BIND,
            )
        } catch (e: Exception) {
            Log.w("native-widgets", "can't open the widget binding screen", e)
            discardNativeWidget()
        }
    }

    private fun finishNativeBind(hostId: Int) {
        if (pendingNativeHostId != hostId) return
        val native = runtime.widgets.nativeWidgets
        val info = native.info(hostId)
        if (info == null || info.provider.flattenToString() != pendingNativeProvider) {
            discardNativeWidget()
            return
        }
        if (info.configure != null) {
            try {
                native.startConfigure(this, hostId, REQUEST_NATIVE_CONFIGURE)
            } catch (e: Exception) {
                Log.w("native-widgets", "can't configure app widget $hostId", e)
                discardNativeWidget()
            }
        } else {
            commitNativeWidget(hostId)
        }
    }

    private fun commitNativeWidget(hostId: Int) {
        if (pendingNativeHostId != hostId) return
        val native = runtime.widgets.nativeWidgets
        val info = native.info(hostId)
        val owner = pendingNativeOwner
        val slot = pendingNativeSlot
        val provider = pendingNativeProvider
        if (info == null || owner == null || slot == null || provider == null || info.provider.flattenToString() != provider) {
            discardNativeWidget()
            return
        }
        val fresh = pendingNativeNew
        if (fresh && owner != native.owner()) {
            discardNativeWidget()
            return
        }
        val page = pendingNativePage ?: state.currentPage
        val screen = pendingNativeScreen ?: runtime.widgets.layout.screen
        native.upsert(NativeWidgetBinding(owner, slot, provider, hostId))
        if (!fresh) {
            clearNativeWidgetPending()
            return
        }
        lifecycleScope.launch {
            val added = runCatching { runtime.widgets.home.addNativeWidget(slot, provider, page, screen) }.getOrDefault(false)
            if (added) {
                runCatching { runtime.widgets.home.flush() }
                clearNativeWidgetPending()
            } else {
                native.release(owner, slot)
                clearNativeWidgetPending()
            }
        }
    }

    private fun clearNativeWidgetPending() {
        pendingNativeHostId = null
        pendingNativeSlot = null
        pendingNativeProvider = null
        pendingNativeOwner = null
        pendingNativeNew = false
        pendingNativePage = null
        pendingNativeScreen = null
    }

    private fun discardNativeWidget() {
        val id = pendingNativeHostId
        clearNativeWidgetPending()
        if (id != null) runtime.widgets.nativeWidgets.delete(id)
    }

    private fun shortcut(
        keyCode: Int,
        repeat: Boolean,
    ): Boolean {
        fun act(action: () -> Unit) {
            if (!repeat) action()
        }
        when (keyCode) {
            KeyEvent.KEYCODE_ESCAPE -> if (runtime.terminals.active != null) act { runtime.terminals.deactivate() } else return false
            // Android keeps Super+Space (the Assistant on a Pixel) and Super+Enter (Home) for itself.
            KeyEvent.KEYCODE_D, KeyEvent.KEYCODE_SPACE -> act { state.toggle() }
            KeyEvent.KEYCODE_T, KeyEvent.KEYCODE_ENTER -> act { runtime.terminal(null, "Terminal") }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                val panel = if (state.pulled != null) null else runtime.panelOf(runtime.gestures.swipeDown) ?: return false
                act { if (panel == null) state.closePull() else state.openPull(panel) }
            }
            KeyEvent.KEYCODE_A -> act { state.promptRequest = PromptRequest.Type }
            in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> act { state.requestedPage = keyCode - KeyEvent.KEYCODE_0 }
            else -> return false
        }
        return true
    }

    private companion object {
        const val REQUEST_NATIVE_BIND = 2
        const val REQUEST_NATIVE_CONFIGURE = 3
        const val PENDING_NATIVE_ID = "native_widget_id"
        const val PENDING_NATIVE_SLOT = "native_widget_slot"
        const val PENDING_NATIVE_PROVIDER = "native_widget_provider"
        const val PENDING_NATIVE_OWNER = "native_widget_owner"
        const val PENDING_NATIVE_NEW = "native_widget_new"
        const val PENDING_NATIVE_PAGE = "native_widget_page"
        const val PENDING_NATIVE_SCREEN = "native_widget_screen"
    }
}
