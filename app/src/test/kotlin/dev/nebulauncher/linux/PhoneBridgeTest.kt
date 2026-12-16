package dev.nebulauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption

class PhoneBridgeTest {
    @get:Rule val tmp = TemporaryFolder()

    private val inbox by lazy { tmp.newFolder("phone") }
    private val held by lazy { tmp.newFolder("held") }
    private val secret by lazy { File(tmp.newFolder("private"), "launcher.xml").apply { writeText("<token>t</token>") } }

    private fun take(name: String) = takeRequest(File(inbox, name), File(held, name), 64)

    private fun refused(name: String) {
        val failure = runCatching { take(name) }.exceptionOrNull()
        assertTrue("$name: $failure", failure is IOException)
        assertFalse("the request is gone", Files.exists(File(inbox, name).toPath(), LinkOption.NOFOLLOW_LINKS))
        assertEquals("nothing stays held", 0, held.list()!!.size)
    }

    @Test fun readsARequestAndTakesItAway() {
        File(inbox, "a.req").writeText("version\u0000")
        assertEquals("version\u0000", String(take("a.req")!!))
        assertEquals(0, inbox.list()!!.size + held.list()!!.size)
        assertNull("already taken", take("a.req"))
    }

    @Test fun aLinkedRequestIsRefusedWithoutReadingThroughIt() {
        Files.createSymbolicLink(File(inbox, "a.req").toPath(), secret.toPath())
        refused("a.req")
        assertEquals("<token>t</token>", secret.readText())
    }

    @Test(timeout = 10_000) fun aPipeIsRefusedWithoutWaitingOnIt() {
        assertEquals(0, ProcessBuilder("mkfifo", File(inbox, "a.req").path).start().waitFor())
        refused("a.req")
    }

    @Test fun aFolderIsRefused() {
        File(inbox, "a.req").mkdir()
        Files.createSymbolicLink(File(inbox, "a.req/own").toPath(), secret.parentFile.toPath())
        refused("a.req")
        assertTrue(secret.isFile)
    }

    @Test fun aTooBigRequestIsRefused() {
        File(inbox, "a.req").writeText("x".repeat(65))
        refused("a.req")
    }

    @Test fun allowsTheFirstCallAndDeniesAnEarlyRepeat() {
        val calls = HashMap<String, Long>()
        assertTrue(allowedCall(calls, "location", 2_000L, 1_000L))
        assertFalse(allowedCall(calls, "location", 2_000L, 2_000L))
        assertFalse(allowedCall(calls, "location", 2_000L, 2_999L))
        assertTrue(allowedCall(calls, "location", 2_000L, 3_000L))
    }

    @Test fun eachKeyIsRateLimitedOnItsOwn() {
        val calls = HashMap<String, Long>()
        assertTrue(allowedCall(calls, "link:alice", 500L, 1_000L))
        assertTrue(allowedCall(calls, "link:bob", 500L, 1_000L))
        assertFalse(allowedCall(calls, "link:alice", 500L, 1_200L))
        assertTrue(allowedCall(calls, "link:bob", 500L, 1_600L))
    }

    @Test fun aDeniedCallDoesNotResetTheClock() {
        val calls = HashMap<String, Long>()
        assertTrue(allowedCall(calls, "calendar", 2_000L, 1_000L))
        assertFalse(allowedCall(calls, "calendar", 2_000L, 1_500L))
        assertFalse(allowedCall(calls, "calendar", 2_000L, 2_900L))
        assertTrue(allowedCall(calls, "calendar", 2_000L, 3_000L))
    }

    @Test fun cappedCallMapDropsTheLeastRecentlyUsedKeyFirst() {
        val calls = cappedCallMap()
        repeat(MAX_LAST_CALL_KEYS) { allowedCall(calls, "link:$it", 0L, it.toLong()) }
        assertEquals(MAX_LAST_CALL_KEYS, calls.size)
        assertTrue(allowedCall(calls, "link:new", 0L, MAX_LAST_CALL_KEYS.toLong()))
        assertEquals(MAX_LAST_CALL_KEYS, calls.size)
        assertFalse(calls.containsKey("link:0"))
        assertTrue(calls.containsKey("link:new"))
    }

    @Test fun cappedCallMapNeverGrowsPastItsCapNoMatterHowManyDistinctKeysFlood() {
        val calls = cappedCallMap()
        repeat(MAX_LAST_CALL_KEYS * 50) { allowedCall(calls, "link:$it", 0L, it.toLong()) }
        assertEquals(MAX_LAST_CALL_KEYS, calls.size)
    }
}
