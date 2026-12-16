package dev.nebulauncher.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeakerTest {
    @Test fun utteranceIdsCarryTheirGeneration() {
        assertEquals(0, generationOf(utteranceId(0, 5)))
        assertEquals(12, generationOf(utteranceId(12, 0)))
        assertEquals(3, generationOf(utteranceId(3, 41)))
    }

    @Test fun foreignIdsHaveNoGeneration() {
        assertNull(generationOf(null))
        assertNull(generationOf("s4"))
    }
}
