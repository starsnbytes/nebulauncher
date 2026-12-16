package dev.nebulauncher.linux

import dev.nebulauncher.upgrade.StepJournal
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RootfsJournalTest {
    @get:Rule val tmp = TemporaryFolder()

    private val file get() = File(tmp.root, "rootfs-steps.json")
    private val rootfs get() = File(tmp.root, "arch")

    private fun pacmanDb(vararg packages: String) {
        val local = File(rootfs, "var/lib/pacman/local").apply { mkdirs() }
        File(local, "ALPM_DB_VERSION").writeText("9\n")
        for (p in packages) File(local, "$p/desc").apply { parentFile.mkdirs() }.writeText("%NAME%\n$p\n")
    }

    @Test fun anUnreadableJournalOverAnInstalledSystemCountsAsSetUpSoNothingUnpacksOverIt() {
        pacmanDb("bash-5.2-1", "pacman-7.0-1")
        File(rootfs, "root/notes.txt").apply { parentFile.mkdirs() }.writeText("mine")
        file.writeText("{\"v\": 1, \"data\": {\"setup\": tr")

        val journal = openJournal(file, rootfs)

        assertTrue(journal.setupComplete)
        assertTrue("rootfs" in journal)
        assertFalse("etc-2" in journal)
        val reread = StepJournal(file)
        assertTrue(reread.loaded && reread.setupComplete && "rootfs" in reread)
        assertTrue(File(rootfs, "root/notes.txt").isFile)
    }

    @Test fun aMissingJournalOverAnInstalledSystemCountsAsSetUp() {
        pacmanDb("bash-5.2-1")
        val journal = openJournal(file, rootfs)
        assertTrue(journal.setupComplete && "rootfs" in journal)
    }

    @Test fun aRootfsWhoseUnpackingTheJournalSawStartIsUnpackedAgain() {
        StepJournal(file).reset()
        pacmanDb("bash-5.2-1")
        val journal = openJournal(file, rootfs)
        assertFalse(journal.setupComplete)
        assertFalse("rootfs" in journal)
    }

    @Test fun anUnreadableJournalWithoutAnInstalledSystemStartsTheSetupOver() {
        file.writeText("not json")
        pacmanDb()
        val journal = openJournal(file, rootfs)
        assertFalse(journal.loaded)
        assertFalse(journal.setupComplete)
        assertFalse("rootfs" in journal)
    }
}
