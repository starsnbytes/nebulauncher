package dev.nebulauncher.preset

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.Collections

class OmarchyReleaseTest {
    @get:Rule val tmp = TemporaryFolder()

    private val repo =
        mapOf(
            "default/themed/btop.theme.tpl" to "theme[main_bg]=\"{{ background }}\"",
            "default/bash/rc" to "source aliases",
            "config/btop/btop.conf" to "theme = nord",
        )
    private val release = ReleaseFiles("abc", repo.map { (path, text) -> ReleaseFile(path, text.length.toLong()) })
    private val fetched = Collections.synchronizedList(mutableListOf<String>())
    private val dir by lazy { File(tmp.root, "omarchy") }

    private fun release(failOn: String? = null) =
        OmarchyRelease(dir) { path ->
            if (path == failOn) throw IOException("offline")
            fetched += path
            repo.getValue(path).toByteArray()
        }

    private fun download(r: OmarchyRelease = release()) = r.download(release) {}

    @Test fun parsesTheBundledList() {
        val files = ReleaseFiles.parse("# comment\nref abc\n12 default/themed/foot.ini.tpl\n0 config/lazygit/config.yml\n")
        assertEquals("abc", files.ref)
        assertEquals(listOf(ReleaseFile("default/themed/foot.ini.tpl", 12), ReleaseFile("config/lazygit/config.yml", 0)), files.files)
    }

    @Test fun bundledListIsForThePinnedCommitAndHoldsNoThemes() {
        val files = ReleaseFiles.parse(File("src/main/assets/${OmarchyRelease.RELEASE_FILES}").readText())
        assertEquals(OmarchyRelease.RELEASE, files.ref)
        assertTrue(files.files.any { it.path == "default/themed/foot.ini.tpl" })
        assertTrue(files.files.any { it.path.startsWith("default/bash/") })
        assertFalse(files.files.any { it.path.startsWith("themes/") })
        assertFalse(files.files.any { it.path.startsWith("/") || ".." in it.path })
    }

    @Test fun fetchesFromThePinnedCommit() {
        assertEquals("https://raw.githubusercontent.com/omacom/omarchy/${OmarchyRelease.RELEASE}/config/btop/btop.conf", rawUrl("config/btop/btop.conf"))
    }

    @Test fun downloadsEveryFileAndMarksTheRelease() {
        download()
        repo.forEach { (path, text) -> assertEquals(text, File(dir, path).readText()) }
        assertEquals("abc", File(dir, ".nebulauncher-ref").readText().trim())
        assertFalse(File(tmp.root, ".omarchy.download").exists())
    }

    @Test fun anInterruptedDownloadKeepsTheOldReleaseAndResumes() {
        File(dir, "default/old.tpl").apply { parentFile.mkdirs() }.writeText("old")
        try {
            download(release(failOn = "config/btop/btop.conf"))
            fail()
        } catch (e: IOException) {
            assertEquals("offline", e.message)
        }
        assertEquals("old", File(dir, "default/old.tpl").readText())
        fetched.clear()
        download()
        assertEquals(listOf("config/btop/btop.conf"), fetched.toList())
        assertFalse(File(dir, "default/old.tpl").exists())
    }

    @Test fun startsOverForAnotherCommitOrAWrongSize() {
        val staging = File(tmp.root, ".omarchy.download")
        File(staging, "default/bash/rc").apply { parentFile.mkdirs() }.writeText("x".repeat(repo.getValue("default/bash/rc").length))
        File(staging, "stale.txt").writeText("from a tarball")
        download()
        assertEquals(repo.getValue("default/bash/rc"), File(dir, "default/bash/rc").readText())
        assertFalse(File(dir, "stale.txt").exists())
    }

    @Test fun rejectsAFileOfTheWrongSize() {
        val r = OmarchyRelease(dir) { "short".toByteArray() }
        try {
            download(r)
            fail()
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("expected"))
        }
        assertFalse(dir.exists())
    }
}
