package dev.nebulauncher.widgets.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

class BrightnessTest {
    @Test fun percentBecomesStoredBrightness() {
        assertEquals(0L, brightnessRaw(-10.0, 255).toLong())
        assertEquals(0L, brightnessRaw(0.0, 255).toLong())
        assertEquals(128L, brightnessRaw(50.0, 255).toLong())
        assertEquals(255L, brightnessRaw(100.0, 255).toLong())
        assertEquals(255L, brightnessRaw(120.0, 255).toLong())
        assertEquals(85L, brightnessRaw(33.3, 255).toLong())
    }
}
