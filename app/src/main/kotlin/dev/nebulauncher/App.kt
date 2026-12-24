package dev.nebulauncher

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import dev.nebulauncher.system.AppLanguage
import dev.nebulauncher.system.PowerSaver
import dev.nebulauncher.widgets.runtime.ScreenMonitor
import dev.nebulauncher.widgets.lang.MeshKernels
import dev.nebulauncher.widgets.render.NativeMeshKernel

class App : Application() {
    val runtime by lazy { Runtime(this) }

    override fun onCreate() {
        super.onCreate()
        MeshKernels.kernel = NativeMeshKernel
        PowerSaver.start(this)
        ScreenMonitor.start(this)
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        AppLanguage.load(this, base)
    }

    override fun getResources(): Resources = AppLanguage.resources(baseContext, super.getResources())

    override fun onConfigurationChanged(newConfig: Configuration) {
        // Android has set the default Locale back to the phone's.
        AppLanguage.applyDefault()
        super.onConfigurationChanged(newConfig)
    }
}
