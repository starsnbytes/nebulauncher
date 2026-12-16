package dev.nebulauncher.upgrade

import dev.nebulauncher.upgrade.SyncedFile.Companion.saveStep
import dev.nebulauncher.upgrade.SyncedFile.SaveStep
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncedFileTest {
    @Test fun aSaveOfWhatsThereAlreadyWritesNothing() {
        assertEquals(SaveStep.SAME, saveStep("a = 1\n", "a = 1\n", "a = 1", editedSince = false))
        assertEquals(SaveStep.SAME, saveStep("a = 1\n", "a = 1", "a = 1", editedSince = false))
    }

    @Test fun aChangedTextIsWritten() {
        assertEquals(SaveStep.WRITE, saveStep("a = 2\n", "a = 1\n", "a = 1", editedSince = false))
        assertEquals(SaveStep.WRITE, saveStep("a = 2\n", null, null, editedSince = false))
    }

    @Test fun anEditItHasntReadIsLeftAlone() {
        assertEquals(SaveStep.LEAVE, saveStep("a = 2\n", "a = 3\n", "a = 1", editedSince = false))
        assertEquals(SaveStep.LEAVE, saveStep("a = 1\n", "a = 1\n", "a = 1", editedSince = true))
    }
}
