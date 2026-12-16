package dev.nebulauncher.system

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

class ScreenLock : AccessibilityService() {
    @MainThread
    override fun onServiceConnected() {
        connected = this
    }

    @MainThread
    override fun onUnbind(intent: Intent?): Boolean {
        if (connected === this) connected = null
        return super.onUnbind(intent)
    }

    @MainThread
    override fun onDestroy() {
        if (connected === this) connected = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    companion object {
        private var connected by mutableStateOf<ScreenLock?>(null)

        val on: Boolean get() = connected != null

        @MainThread
        fun lock(): Boolean = connected?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) == true

        fun settings(): Intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
