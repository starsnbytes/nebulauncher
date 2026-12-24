package dev.nebulauncher.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue

internal class SkyMotion {
    var angle by mutableFloatStateOf(0f)
        private set

    private var last = Double.NaN

    fun advance(
        now: Double,
        spin: Float,
    ) {
        if (last.isNaN()) {
            last = now
            return
        }
        angle += spin * (now - last).toFloat()
        last = now
    }

    fun pause() {
        last = Double.NaN
    }
}
