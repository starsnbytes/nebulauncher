package dev.nebulauncher.ui.files

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class CopiesWholeTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun folderOfPlainFilesCopiesWhole() {
        File(tmp.root, "a/b").mkdirs()
        File(tmp.root, "a/b/c.txt").writeText("c")
        File(tmp.root, "a/d.txt").writeText("d")
        assertTrue(copiesWhole(File(tmp.root, "a")))
    }

    @Test
    fun nestedSymlinkKeepsTheFolderFromMoving() {
        File(tmp.root, "a/b").mkdirs()
        File(tmp.root, "a/b/c.txt").writeText("c")
        Files.createSymbolicLink(File(tmp.root, "a/b/link").toPath(), File(tmp.root, "a/b/c.txt").toPath())
        assertFalse(copiesWhole(File(tmp.root, "a")))
    }
}
