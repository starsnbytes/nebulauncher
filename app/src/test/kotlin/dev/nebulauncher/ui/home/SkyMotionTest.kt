package dev.nebulauncher.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test

class SkyMotionTest {
    @Test
    fun spinsAtTheRequestedSpeed() {
        val motion = SkyMotion()
        motion.advance(0.0, 0.15f)
        motion.advance(20.0, 0.15f)
        assertEquals(3f, motion.angle, 0.001f)
    }

    @Test
    fun resumingAfterPauseDoesNotTurn() {
        val motion = SkyMotion()
        motion.advance(0.0, 0.5f)
        motion.advance(10.0, 0.5f)
        motion.pause()
        motion.advance(30.0, 0.5f)
        assertEquals(5f, motion.angle, 0.001f)
        motion.advance(40.0, 0.5f)
        assertEquals(10f, motion.angle, 0.001f)
    }
}
