package dev.nebulauncher.widgets.runtime

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import dev.nebulauncher.system.registerExported
import dev.nebulauncher.widgets.lang.Num
import dev.nebulauncher.widgets.lang.Obj
import dev.nebulauncher.widgets.lang.Value
import dev.nebulauncher.widgets.lang.bool
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

internal object ScreenMonitor {
    private data class Snapshot(
        val on: Boolean,
        val locked: Boolean,
        val at: Double,
    )

    private val state = MutableStateFlow(Snapshot(false, true, 0.0))
    private var power: PowerManager? = null
    private var keyguard: KeyguardManager? = null
    private var started = false

    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        power = app.getSystemService(PowerManager::class.java)
        keyguard = app.getSystemService(KeyguardManager::class.java)
        state.value = snapshot(state.value.at)
        app.registerExported(
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            },
        ) { intent ->
            val at =
                if (intent.action == Intent.ACTION_USER_PRESENT) {
                    System.currentTimeMillis() / 1000.0
                } else {
                    state.value.at
                }
            state.value = snapshot(at)
        }
    }

    fun current(): Value = value(state.value)

    fun updates(): Flow<Value> = state.map(::value)

    private fun snapshot(at: Double) =
        Snapshot(
            on = power?.isInteractive == true,
            locked = keyguard?.isKeyguardLocked == true,
            at = at,
        )

    private fun value(snapshot: Snapshot): Value =
        Obj(
            mapOf(
                "on" to bool(snapshot.on),
                "locked" to bool(snapshot.locked),
                "at" to Num(snapshot.at),
            ),
        )
}
