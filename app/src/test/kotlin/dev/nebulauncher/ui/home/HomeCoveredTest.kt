package dev.nebulauncher.ui.home

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeCoveredTest {
    private fun pulledTo(fraction: Float) =
        LauncherState().apply {
            pulled = "controls"
            runBlocking { pull.snapTo(fraction) }
        }

    @Test fun aFullyPulledPanelCoversHome() {
        assertTrue(pulledTo(1f).homeCovered)
    }

    @Test fun aPanelBeingPulledLeavesHomeShowing() {
        assertFalse(pulledTo(0.6f).homeCovered)
    }

    @Test fun aPullWithoutAPanelLeavesHomeShowing() {
        val state = LauncherState()
        runBlocking { state.pull.snapTo(1f) }
        assertFalse(state.homeCovered)
    }

    @Test fun anOpenDrawerStillCoversHome() {
        val state = LauncherState()
        runBlocking { state.drawer.snapTo(1f) }
        assertTrue(state.homeCovered)
    }
}
