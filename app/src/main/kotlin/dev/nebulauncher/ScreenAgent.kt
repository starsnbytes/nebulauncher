package dev.nebulauncher

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.RectF
import android.provider.Settings
import android.view.Gravity
import android.view.accessibility.AccessibilityEvent
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.nebulauncher.linux.LinuxApp
import dev.nebulauncher.linux.ScreenControl
import dev.nebulauncher.system.ScreenAccess
import dev.nebulauncher.system.ScreenApps
import dev.nebulauncher.system.registerNotExported
import dev.nebulauncher.ui.Overlay
import dev.nebulauncher.ui.ScreenAskCard

class ScreenAgent : AccessibilityService() {
    private val runtime get() = (application as? App)?.runtime

    private var card: Overlay? = null

    private var cardFor: ScreenApps.Ask? = null

    private val access =
        ScreenAccess(
            this,
            object : ScreenAccess.Ours {
                override suspend fun aside() = Unit

                override fun hide(hidden: Boolean): Boolean = false

                override fun letThrough(area: RectF): Boolean = false

                override fun touchable() = Unit

                override fun touched(): Boolean = false

                override fun asking() = card != null

                override fun linuxApps() = runtime?.linuxApps?.apps.orEmpty()

                override fun launch(app: LinuxApp) {
                    runtime?.launch(app)
                }
            },
        )

    private var screenEvents: BroadcastReceiver? = null

    @MainThread
    override fun onServiceConnected() {
        connected = this
        screenEvents =
            registerNotExported(
                IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_USER_PRESENT)
                },
            ) {
                if (it.action == Intent.ACTION_SCREEN_OFF) cardFor?.reply?.complete(ScreenApps.Reply.None)
            }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        access.changed()
    }

    override fun onInterrupt() = Unit

    @MainThread
    override fun onUnbind(intent: Intent?): Boolean {
        runtime?.screenApps?.forget()
        gone()
        return super.onUnbind(intent)
    }

    @MainThread
    override fun onDestroy() {
        gone()
        super.onDestroy()
    }

    private fun gone() {
        screenEvents?.let { runCatching { unregisterReceiver(it) } }
        screenEvents = null
        cardFor?.reply?.complete(ScreenApps.Reply.None)
        card?.destroy()
        card = null
        if (connected === this) connected = null
    }

    @MainThread
    private fun show(ask: ScreenApps.Ask) {
        card?.destroy()
        cardFor = ask
        card = Overlay(this, Gravity.BOTTOM, wide = true, keepsScreenOn = true).also { it.show { ScreenAskCard(ask.app.label) { reply -> ask.reply.complete(reply) } } }
    }

    @MainThread
    private fun close(ask: ScreenApps.Ask) {
        if (cardFor !== ask) return
        cardFor = null
        card?.destroy()
        card = null
    }

    companion object {
        private var connected by mutableStateOf<ScreenAgent?>(null)

        @Volatile private var declaredHere: Boolean? = null

        val on: Boolean get() = connected != null

        val control: ScreenControl? get() = connected?.access

        fun declared(context: Context): Boolean =
            declaredHere ?: runCatching { context.packageManager.getServiceInfo(ComponentName(context, ScreenAgent::class.java), 0) }.isSuccess.also { declaredHere = it }

        fun enabled(context: Context): Boolean =
            Settings.Secure
                .getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                .orEmpty()
                .split(':')
                .any { ComponentName.unflattenFromString(it) == ComponentName(context, ScreenAgent::class.java) }

        @MainThread
        internal fun ask(ask: ScreenApps.Ask): Boolean {
            val agent = connected ?: return false
            agent.show(ask)
            return true
        }

        @MainThread
        internal fun asked(ask: ScreenApps.Ask) {
            connected?.close(ask)
        }

        @MainThread
        fun lock(): Boolean = connected?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) == true

        fun settings(): Intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    }
}
