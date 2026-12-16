package dev.nebulauncher.widgets.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

class FirstFixDelayTest {
    @Test fun noKnownFixAsksNow() {
        assertEquals(0L, firstFixDelay(null, 300_000))
    }

    @Test fun aRecentFixWaitsUntilItIsAnIntervalOld() {
        assertEquals(240_000L, firstFixDelay(60_000, 300_000))
    }

    @Test fun anOldFixAsksNow() {
        assertEquals(0L, firstFixDelay(900_000, 300_000))
    }
}
