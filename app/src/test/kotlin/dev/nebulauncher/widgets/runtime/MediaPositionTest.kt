package dev.nebulauncher.widgets.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaPositionTest {
    @Test fun playingMovesOnFromTheLastReportedPosition() {
        assertEquals(13.0, mediaPosition(10_000, 1_000, 1f, true, 4_500, null), 0.0)
    }

    @Test fun speedScalesTheDrift() {
        assertEquals(16.0, mediaPosition(10_000, 1_000, 2f, true, 4_000, null), 0.0)
    }

    @Test fun pausedStaysWhereItWas() {
        assertEquals(10.0, mediaPosition(10_000, 1_000, 1f, false, 60_000, null), 0.0)
    }

    @Test fun neverRunsPastTheTrack() {
        assertEquals(180.0, mediaPosition(179_000, 1_000, 1f, true, 3_600_000, 180_000), 0.0)
    }

    @Test fun noUpdateTimeMeansNoDrift() {
        assertEquals(10.0, mediaPosition(10_000, 0, 1f, true, 60_000, null), 0.0)
    }

    @Test fun neverNegative() {
        assertEquals(0.0, mediaPosition(-5_000, 1_000, 1f, true, 1_000, null), 0.0)
    }
}
