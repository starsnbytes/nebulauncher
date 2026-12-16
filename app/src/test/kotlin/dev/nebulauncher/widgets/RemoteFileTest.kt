package dev.nebulauncher.widgets

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class RemoteFileTest {
    @get:Rule val dir = TemporaryFolder()

    private class Fake(
        private val code: Int,
        private val body: ByteArray = ByteArray(0),
        private val headers: Map<String, String> = emptyMap(),
    ) : HttpURLConnection(URL("https://fonts.test/a.ttf")) {
        override fun getResponseCode() = code

        override fun getInputStream() = ByteArrayInputStream(body)

        override fun getHeaderField(name: String): String? = headers[name]

        override fun connect() = Unit

        override fun disconnect() = Unit

        override fun usingProxy() = false
    }

    private fun files(): Pair<File, File> = File(dir.root, "f") to File(dir.root, "f.v")

    @Test fun aFirstDownloadKeepsTheValidators() {
        val (file, v) = files()
        val c = Fake(200, "font".toByteArray(), mapOf("ETag" to "\"x\"", "Last-Modified" to "Tue, 01 Dec 2026 00:00:00 GMT"))
        assertTrue(refreshRemoteFile(file, v, c, 100))
        assertNull(c.getRequestProperty("If-None-Match"))
        assertArrayEquals("font".toByteArray(), file.readBytes())
        assertEquals(listOf("\"x\"", "Tue, 01 Dec 2026 00:00:00 GMT"), v.readLines())
    }

    @Test fun notModifiedKeepsTheFileAndRefreshesItsAge() {
        val (file, v) = files()
        file.writeText("old")
        file.setLastModified(1_000_000)
        v.writeText("\"x\"\nTue, 01 Dec 2026 00:00:00 GMT")
        val c = Fake(304)
        assertTrue(refreshRemoteFile(file, v, c, 100))
        assertEquals("\"x\"", c.getRequestProperty("If-None-Match"))
        assertEquals("Tue, 01 Dec 2026 00:00:00 GMT", c.getRequestProperty("If-Modified-Since"))
        assertEquals("old", file.readText())
        assertTrue(file.lastModified() > 1_000_000)
    }

    @Test fun aChangedFileReplacesTheOld() {
        val (file, v) = files()
        file.writeText("old")
        v.writeText("\"x\"\n")
        assertTrue(refreshRemoteFile(file, v, Fake(200, "new".toByteArray(), mapOf("ETag" to "\"y\"")), 100))
        assertEquals("new", file.readText())
        assertEquals("\"y\"", v.readLines().first())
    }

    @Test fun anErrorKeepsTheOld() {
        val (file, v) = files()
        file.writeText("old")
        assertFalse(refreshRemoteFile(file, v, Fake(500), 100))
        assertEquals("old", file.readText())
    }

    @Test fun tooBigIsRefused() {
        val (file, v) = files()
        assertFalse(refreshRemoteFile(file, v, Fake(200, ByteArray(101)), 100))
        assertFalse(file.exists())
    }
}
