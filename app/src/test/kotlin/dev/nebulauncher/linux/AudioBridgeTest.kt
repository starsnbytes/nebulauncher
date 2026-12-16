package dev.nebulauncher.linux

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioBridgeTest {
    @Test
    fun zerosAreSilence() = assertTrue(silent(ByteArray(64), 64))

    @Test
    fun oneNonZeroSampleIsSound() {
        val buf = ByteArray(64).also { it[63] = 1 }
        assertFalse(silent(buf, 64))
        assertTrue(silent(buf, 63))
    }
}
