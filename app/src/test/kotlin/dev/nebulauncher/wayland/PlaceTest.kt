package dev.nebulauncher.wayland

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaceTest {
    @Test fun popupBelowAnchorStartsAtItsBottomRightCorner() {
        assertEquals(Geometry(110, 70, 40, 30), place(Geometry(10, 20, 100, 50), 8, 8, 40, 30, 0, 0))
        assertEquals(Geometry(35, 30, 40, 30), place(Geometry(10, 20, 100, 50), 0, 0, 40, 30, -5, 0))
    }

    @Test fun farAwayAnchorsClampInsteadOfWrapping() {
        val huge = Geometry(Int.MAX_VALUE - 1, Int.MAX_VALUE - 1, Int.MAX_VALUE, Int.MAX_VALUE)
        val far = place(huge, 8, 8, 10, 10, Int.MAX_VALUE, Int.MAX_VALUE)
        assertEquals(Int.MAX_VALUE, far.x)
        assertEquals(Int.MAX_VALUE, far.y)
        val low = place(Geometry(Int.MIN_VALUE, Int.MIN_VALUE, 1, 1), 5, 5, Int.MAX_VALUE, Int.MAX_VALUE, Int.MIN_VALUE, Int.MIN_VALUE)
        assertEquals(Int.MIN_VALUE, low.x)
        assertEquals(Int.MIN_VALUE, low.y)
    }
}
