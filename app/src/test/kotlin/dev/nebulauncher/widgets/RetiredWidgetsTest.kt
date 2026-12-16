package dev.nebulauncher.widgets

import dev.nebulauncher.widgets.RetiredWidgets.Place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RetiredWidgetsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val file get() = File(tmp.root, RetiredWidgets.FILE)

    @Test fun aRetiredWidgetsPlaceOutlivesARestart() {
        val retired = RetiredWidgets(file)
        retired.retire("photos.owl", 1000, mapOf(Screen.MAIN to Place(2, Cell(1, 3, 3, 2), 6), Screen.UNFOLDED to Place(1, null, 8)))
        retired.retire("clock.owl", 2000, emptyMap())
        retired.write(retired.text())
        val read = RetiredWidgets(file).apply { load() }
        val entry = read.take("photos.owl")!!
        assertEquals(1000L, entry.at)
        assertEquals(mapOf(Screen.MAIN to Place(2, Cell(1, 3, 3, 2), 6), Screen.UNFOLDED to Place(1, null, 8)), entry.places)
        assertFalse("photos.owl" in read)
        assertTrue("clock.owl" in read)
    }

    @Test fun onlyOldNamesNobodyKeepsAreForgotten() {
        val retired = RetiredWidgets(file)
        retired.retire("old.owl", 1000, emptyMap())
        retired.retire("kept.owl", 1000, emptyMap())
        retired.retire("new.owl", 5000, emptyMap())
        assertEquals(listOf("old.owl"), retired.expire(4000) { it == "kept.owl" })
        assertFalse("old.owl" in retired)
        assertTrue("kept.owl" in retired)
        assertTrue("new.owl" in retired)
    }

    @Test fun aRememberedCellComesBackOnlyWhereItsFree() {
        val place = Place(1, Cell(3, 0, 3, 2), 6)
        assertEquals(Cell(3, 0, 3, 2), RetiredWidgets.cellOn(place, 6, 1, listOf(Cell(0, 0, 3, 2))))
        assertNull(RetiredWidgets.cellOn(place, 6, 1, listOf(Cell(4, 1, 1, 1))))
        assertEquals(Cell(4, 0, 4, 2), RetiredWidgets.cellOn(place, 8, 1, emptyList()))
        assertNull(RetiredWidgets.cellOn(Place(1, null, 6), 6, 1, emptyList()))
    }

    @Test fun anUnreadableRecordIsEmpty() {
        file.writeText("not json")
        val read = RetiredWidgets(file).apply { load() }
        assertEquals(emptyList<String>(), read.expire(Long.MAX_VALUE) { false })
    }
}
