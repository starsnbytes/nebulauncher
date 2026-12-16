package dev.nebulauncher.preset

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CropMovesTest {
    @Test fun aScreenWideImageHasNothingToScrollSoOffsetsDontRedraw() {
        assertFalse(cropMoves(1080, 2400, 1080, 2400, 0f, 1f))
    }

    @Test fun aWiderImageScrollsWithThePages() {
        assertTrue(cropMoves(2160, 2400, 1080, 2400, 0f, 0.5f))
    }

    @Test fun aTinyOffsetStepThatLandsOnTheSamePixelDoesntRedraw() {
        assertFalse(cropMoves(2160, 2400, 1080, 2400, 0.5f, 0.5001f))
    }
}
