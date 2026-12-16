package dev.nebulauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PackageEventsTest {
    @Test fun nothingChangedNeedsNoReload() {
        assertNull(PackageEvents().take())
    }

    @Test fun aBurstBecomesOneReloadEvictingEveryPackage() {
        val events = PackageEvents()
        events.changed("a")
        events.changed("b")
        events.changed(null)
        events.changed("a")
        assertEquals(setOf("a", "b"), events.take())
        assertNull(events.take())
    }

    @Test fun aProfileChangeAloneStillReloads() {
        val events = PackageEvents()
        events.changed(null)
        assertEquals(emptySet<String>(), events.take())
    }
}
