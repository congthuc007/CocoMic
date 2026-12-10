package com.kaius.cocomic

import org.junit.Assert.assertEquals
import org.junit.Test

class OverlayPositionTest {
    @Test fun `keeps normalized vertical position when window dimensions change`() {
        val position = overlayFraction(315, 900)
        assertEquals(175, overlayOffset(position, 500))
    }

    @Test fun `clamps edge coordinates even when the expanded panel is too large`() {
        assertEquals(0, overlayOffset(1f, -80))
        assertEquals(0f, overlayFraction(100, 0), 0f)
        assertEquals(442, overlayOffset(2f, 442))
        assertEquals(0, overlayOffset(-0.5f, 442))
    }
}
