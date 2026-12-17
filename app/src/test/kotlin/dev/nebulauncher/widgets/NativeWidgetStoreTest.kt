package dev.nebulauncher.widgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class NativeWidgetStoreTest {
    private fun tempFile(): File = Files.createTempFile("native-widgets", ".json").toFile().also { it.delete() }

    @Test fun roundTripsBindingsForSeveralPresets() {
        val store = NativeWidgetStore(tempFile())
        val bindings =
            listOf(
                NativeWidgetBinding("frieren", "nw-calendar", "pkg/.Calendar", 17),
                NativeWidgetBinding("frieren", "nw-weather", "pkg/.Weather", 18),
                NativeWidgetBinding("stardust", "nw-calendar", "pkg/.Calendar", 19),
            )
        store.write(bindings)
        assertEquals(bindings, store.read())
    }

    @Test fun missingFileReadsAsNoBindings() {
        assertTrue(NativeWidgetStore(tempFile()).read().isEmpty())
    }

    @Test fun corruptEntriesAreIgnored() {
        val file = tempFile()
        file.writeText(
            """
            {"v":1,"data":{"bindings":[
              {"owner":"frieren","slot":"nw-ok","provider":"pkg/.Ok","host":7},
              {"owner":"","slot":"nw-bad","provider":"pkg/.Bad","host":8},
              {"owner":"frieren","slot":"nw-nohost","provider":"pkg/.NoHost"},
              {"owner":"frieren","slot":"nw-badhost","provider":"pkg/.BadHost","host":"x"}
            ]}}
            """.trimIndent(),
        )
        assertEquals(listOf(NativeWidgetBinding("frieren", "nw-ok", "pkg/.Ok", 7)), NativeWidgetStore(file).read())
    }
}
