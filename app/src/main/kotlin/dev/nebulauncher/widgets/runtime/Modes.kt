package dev.nebulauncher.widgets.runtime

import androidx.core.content.edit
import androidx.core.net.toUri
import dev.nebulauncher.system.changeObserver
import dev.nebulauncher.system.registerNotExported
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.content.res.Resources
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.LocationManager
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.util.Log
import dev.nebulauncher.widgets.lang.Bool
import dev.nebulauncher.widgets.lang.Null
import dev.nebulauncher.widgets.lang.Num
import dev.nebulauncher.widgets.lang.Obj
import dev.nebulauncher.widgets.lang.Str
import dev.nebulauncher.widgets.lang.Value
import dev.nebulauncher.widgets.lang.bool
import dev.nebulauncher.widgets.lang.num
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.roundToInt

internal fun brightnessRaw(
    percent: Double,
    max: Int,
): Int = (percent.coerceIn(0.0, 100.0) * max / 100).roundToInt().coerceIn(0, max)

/**
 * Android lets a notification listener switch Do Not Disturb and an app with modify-system-settings access change screen
 * brightness. The radios, rotation and dark theme are read from Android's settings, which any app may read.
 */
class Modes(
    private val context: Context,
) {
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val cameras = context.getSystemService(CameraManager::class.java)
    private val location = context.getSystemService(LocationManager::class.java)
    private val resolver = context.contentResolver
    val brightnessGranted: Boolean get() = Settings.System.canWrite(context)
    private val brightnessAllowed = MutableStateFlow(brightnessGranted)

    private val flash: String? by lazy {
        runCatching {
            val ids = cameras.cameraIdList.filter { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            ids.firstOrNull { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK } ?: ids.firstOrNull()
        }.getOrNull()
    }

    private val flashInfo by lazy { flash?.let { runCatching { cameras.getCameraCharacteristics(it) }.getOrNull() } }

    private val torchSteps: Int by lazy {
        (if (Build.VERSION.SDK_INT >= 33) runCatching { flashInfo?.get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) }.getOrNull() else null) ?: 1
    }

    private val torchDefault: Int by lazy {
        (if (Build.VERSION.SDK_INT >= 33) runCatching { flashInfo?.get(CameraCharacteristics.FLASH_INFO_STRENGTH_DEFAULT_LEVEL) }.getOrNull() else null)?.takeIf { it in 1..torchSteps } ?: torchSteps
    }

    private val dimmable get() = Build.VERSION.SDK_INT >= 33 && torchSteps > 1

    /** Android reports the torch's state as soon as a callback is registered. */
    @Volatile private var torchOn = false

    @Volatile private var torchStrength = 0

    private val torchListeners = mutableSetOf<() -> Unit>()
    private var torchWatched = false
    private val torchCallback =
        object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(
                cameraId: String,
                enabled: Boolean,
            ) {
                if (cameraId != flash) return
                torchOn = enabled
                if (enabled && dimmable) torchStrength = runCatching { cameras.getTorchStrengthLevel(cameraId) }.getOrDefault(0)
                synchronized(torchListeners) { torchListeners.toList() }.forEach { it() }
            }

            override fun onTorchStrengthLevelChanged(
                cameraId: String,
                newStrengthLevel: Int,
            ) {
                if (cameraId != flash) return
                torchStrength = newStrengthLevel
                synchronized(torchListeners) { torchListeners.toList() }.forEach { it() }
            }
        }

    private val main = Handler(Looper.getMainLooper())

    @Synchronized private fun watchTorch() {
        if (torchWatched || flash == null) return
        torchWatched = true
        cameras.registerTorchCallback(torchCallback, main)
    }

    private fun dndOn() = dndAllows() != "all"

    private fun dndAllows() =
        when (notifications.currentInterruptionFilter) {
            NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "priority"
            NotificationManager.INTERRUPTION_FILTER_ALARMS -> "alarms"
            NotificationManager.INTERRUPTION_FILTER_NONE -> "none"
            else -> "all"
        }

    private val prefs = context.getSharedPreferences("modes", Context.MODE_PRIVATE)

    fun value(): Value =
        Obj(
            mapOf(
                "dnd" to bool(dndOn()),
                "dndAllows" to Str(dndAllows()),
                "saver" to bool(power.isPowerSaveMode),
                "ringer" to
                    Str(
                        when (audio.ringerMode) {
                            AudioManager.RINGER_MODE_SILENT -> "silent"
                            AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
                            else -> "normal"
                        },
                    ),
                "torch" to if (flash == null) Null else bool(torchOn),
                "torchLevel" to if (dimmable) Num(((if (torchOn && torchStrength > 0) torchStrength else torchPicked()) * 100.0 / torchSteps).roundToInt().toDouble()) else Null,
                "airplane" to bool(global(Settings.Global.AIRPLANE_MODE_ON) == 1),
                "wifi" to bool(global(Settings.Global.WIFI_ON).let { it == 1 || it == 2 }),
                "bluetooth" to bool(global(Settings.Global.BLUETOOTH_ON) == 1),
                "location" to bool(location.isLocationEnabled),
                "rotate" to bool(system(Settings.System.ACCELEROMETER_ROTATION) == 1),
                "dark" to bool(Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES),
                "brightness" to (system(Settings.System.SCREEN_BRIGHTNESS)?.let { Num((it.coerceIn(0, maxBrightness) * 100.0 / maxBrightness).roundToInt().toDouble()) } ?: Null),
                "autoBrightness" to bool(system(Settings.System.SCREEN_BRIGHTNESS_MODE) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC),
                "brightnessGranted" to bool(brightnessAllowed.value),
            ),
        )

    private val maxBrightness: Int by lazy {
        val res = Resources.getSystem()
        @Suppress("DiscouragedApi")
        val id = res.getIdentifier("config_screenBrightnessSettingMaximum", "integer", "android")
        (if (id != 0) runCatching { res.getInteger(id) }.getOrNull() else null)?.takeIf { it > 0 } ?: 255
    }

    private fun global(name: String) = runCatching { Settings.Global.getInt(resolver, name) }.getOrNull()

    private fun system(name: String) = runCatching { Settings.System.getInt(resolver, name) }.getOrNull()

    fun recheck() {
        brightnessAllowed.value = brightnessGranted
    }

    fun updates(): Flow<Value> =
        callbackFlow {
            val filter =
                IntentFilter().apply {
                    addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
                    addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
                    addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
                    addAction(LocationManager.MODE_CHANGED_ACTION)
                    addAction(Intent.ACTION_CONFIGURATION_CHANGED)
                }
            val receiver = context.registerNotExported(filter) { trySend(Unit) }
            val observer = changeObserver(main) { trySend(Unit) }
            val grants = launch { brightnessAllowed.collect { trySend(Unit) } }
            for (name in listOf(Settings.Global.AIRPLANE_MODE_ON, Settings.Global.WIFI_ON, Settings.Global.BLUETOOTH_ON)) {
                resolver.registerContentObserver(Settings.Global.getUriFor(name), false, observer)
            }
            for (name in listOf(Settings.System.ACCELEROMETER_ROTATION, Settings.System.SCREEN_BRIGHTNESS, Settings.System.SCREEN_BRIGHTNESS_MODE)) {
                resolver.registerContentObserver(Settings.System.getUriFor(name), false, observer)
            }
            val onTorch: () -> Unit = { trySend(Unit) }
            synchronized(torchListeners) { torchListeners += onTorch }
            watchTorch()
            trySend(Unit)
            awaitClose {
                context.unregisterReceiver(receiver)
                resolver.unregisterContentObserver(observer)
                grants.cancel()
                synchronized(torchListeners) { torchListeners -= onTorch }
            }
        }.conflate()
            .map { value() }
            // Android's camera and settings calls can take seconds on a busy phone.
            .flowOn(Dispatchers.IO)
            .distinctUntilChanged()

    fun dnd(
        arg: Value,
        stays: () -> Unit,
    ): Boolean {
        val listener = MediaListener.connected ?: return false
        val word = arg.toString()
        val level = arg !is Bool && (word == "priority" || word == "alarms" || word == "none")
        if (level && word != "none") prefs.edit { putString("dnd", word) }
        val on =
            when {
                arg is Bool -> arg.v
                word == "on" || level -> true
                word == "off" || word == "all" -> false
                word == "toggle" -> !dndOn()
                else -> return true
            }
        val filter =
            when {
                !on -> NotificationListenerService.INTERRUPTION_FILTER_ALL
                else ->
                    when (if (word == "none") word else prefs.getString("dnd", null)) {
                        "alarms" -> NotificationListenerService.INTERRUPTION_FILTER_ALARMS
                        "none" -> NotificationListenerService.INTERRUPTION_FILTER_NONE
                        else -> NotificationListenerService.INTERRUPTION_FILTER_PRIORITY
                    }
            }
        runCatching { listener.requestInterruptionFilter(filter) }.onFailure { Log.w("widgets", "dnd: ${it.message}") }
        // Android applies it at once, but says so through the listener's thread: a moment later, it's either off or stays.
        if (!on) main.postDelayed({ if (dndOn()) stays() }, 500)
        return true
    }

    private fun torchPicked(): Int = prefs.getInt("torch", 0).takeIf { it in 1..torchSteps } ?: torchDefault

    fun torch(arg: Value) {
        val id = flash ?: return
        watchTorch()
        main.post {
            val percent = if (arg is Bool) null else arg.num()
            if (percent != null && percent > 0 && dimmable) {
                prefs.edit { putInt("torch", ceil(percent.coerceAtMost(100.0) / 100 * torchSteps).toInt().coerceIn(1, torchSteps)) }
            }
            val on =
                when {
                    arg is Bool -> arg.v
                    percent != null -> percent > 0
                    arg.toString() == "on" -> true
                    arg.toString() == "off" -> false
                    arg.toString() == "toggle" -> !torchOn
                    else -> return@post
                }
            runCatching {
                if (on && dimmable) cameras.turnOnTorchWithStrengthLevel(id, torchPicked()) else cameras.setTorchMode(id, on)
            }.onFailure { Log.w("widgets", "torch: ${it.message}") }
        }
    }

    fun brightness(arg: Value) {
        val word = arg.toString()
        if (word == "request") {
            if (!brightnessGranted) openBrightnessSettings()
            return
        }
        if (!brightnessGranted) return
        val percent = arg.num()
        runCatching {
            if (percent != null) {
                Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, brightnessRaw(percent, maxBrightness))
            } else {
                when (word) {
                    "auto" -> Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
                    "manual" -> Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                }
            }
        }.onFailure { Log.w("widgets", "brightness: ${it.message}") }
    }

    fun openBrightnessSettings() {
        val intent =
            Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, "package:${context.packageName}".toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure {
            val fallback = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(fallback) }.onFailure { error -> Log.w("widgets", "brightness settings: ${error.message}") }
        }
    }
}
