package dev.nebulauncher.linux

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory

/** nebulauncher-link.sh, what a linked computer's key is forced to. */
class LinkScriptTest {
    private val script = File("src/main/assets/nebulauncher-link.sh")
    private lateinit var dir: File
    private lateinit var fake: File

    @Before fun setUp() {
        assumeTrue("needs bash", BASH != null)
        dir = createTempDirectory("link").toFile().canonicalFile
        fake =
            File(dir, "nebulauncher").apply {
                writeText("#!/bin/sh\nprintf '%s|' \"\$@\"\n[ \"\$2\" = put ] && cat \"\$5\"\nexit 0\n")
                setExecutable(true)
            }
    }

    @After fun tearDown() {
        if (::dir.isInitialized) dir.deleteRecursively()
    }

    private class Run(
        val code: Int,
        val out: String,
    )

    private fun run(
        command: String?,
        stdin: ByteArray = ByteArray(0),
        id: String = "abc123",
        theme: File? = null,
    ): Run {
        val p =
            ProcessBuilder(BASH!!, script.absolutePath, id)
                .apply {
                    environment()["NEBULAUNCHER_COMMAND"] = fake.path
                    environment()["NEBULAUNCHER_LINK_TMP"] = dir.path
                    if (theme != null) environment()["NEBULAUNCHER_LINK_THEME"] = theme.path
                    if (command != null) environment()["SSH_ORIGINAL_COMMAND"] = command else environment().remove("SSH_ORIGINAL_COMMAND")
                }.redirectErrorStream(true)
                .start()
        p.outputStream.use { it.write(stdin) }
        val out = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(20, TimeUnit.SECONDS))
        return Run(p.exitValue(), out)
    }

    @Test fun passesRequestsWithTheComputersId() {
        assertEquals("link|hello|abc123|", run("hello").out)
        assertEquals("link|widgets|abc123|", run("widgets").out)
        assertEquals("link|get|abc123|clock.owl|", run("get clock.owl").out)
        assertEquals("link|theme|abc123|tokyo-night|", run("theme tokyo-night").out)
        assertEquals("link|sync|abc123|", run("sync").out)
        assertEquals("link|sync|abc123|background|on|", run("sync background on").out)
        assertEquals(2, run("sync background").code)
        assertEquals("link|sync|abc123|widget|notes.owl|on|", run("sync widget notes.owl on").out)
        assertEquals("link|synced|abc123|", run("synced").out)
        assertEquals("link|state|abc123|get|notes.owl|", run("state get notes.owl").out)
        assertEquals(2, run("state notes.owl").code)
    }

    @Test fun putHandsOverStdinAndCleansUp() {
        val r = run("put clock.owl", "widget \"clock\" {}\n".toByteArray())
        assertEquals(0, r.code)
        assertTrue(r.out, r.out.startsWith("link|put|abc123|clock.owl|${dir.path}/nebulauncher-link."))
        assertTrue(r.out.endsWith("|widget \"clock\" {}\n"))
        assertEquals(listOf("nebulauncher"), dir.list()!!.toList())
    }

    @Test fun refusesTheRest() {
        for (bad in listOf(null, "", "sh", "widgets extra", "get", "get a b", "put", "hello; sh")) {
            val r = run(bad)
            assertEquals("'$bad': ${r.out}", 2, r.code)
            assertTrue(r.out, !r.out.startsWith("link|"))
        }
        assertEquals(2, run("hello", id = "").code)
        assertEquals("link|get|abc123|*|", run("get *").out)
        assertEquals("link|get|abc123|\$(id)|", run("get \$(id)").out)
    }

    @Test fun watchAnswersOnceThemeOrBackgroundIsntTheOneSeen() {
        fake.writeText("#!/bin/sh\necho '{\"theme\":true,\"background\":false}'\n")
        val theme = File(dir, "theme").apply { writeText("tokyo-night\n1-launch.jpg\n") }
        assertEquals(
            "{\"theme\":\"tokyo-night\",\"background\":\"\",\"key\":\"tokyo-night//\",\"syncTheme\":true}\n",
            run("watch ristretto//", theme = theme).out,
        )
        fake.writeText("#!/bin/sh\necho '{\"theme\":true,\"background\":true}'\n")
        Thread {
            Thread.sleep(1_000)
            theme.writeText("redshift\n2-orbit.jpg\n")
        }.start()
        assertEquals(
            "{\"theme\":\"redshift\",\"background\":\"2-orbit.jpg\",\"key\":\"redshift/2-orbit.jpg/\",\"syncTheme\":true}\n",
            run("watch tokyo-night/1-launch.jpg/", theme = theme).out,
        )
        theme.writeText("redshift\na\"b.jpg\n")
        assertEquals(
            "{\"theme\":\"redshift\",\"background\":\"\",\"key\":\"redshift//\",\"syncTheme\":true}\n",
            run("watch", theme = theme).out,
        )
    }

    @Test fun bggetSendsTheImageTheLauncherCopiedAndDeletesIt() {
        val img = File(dir, "nebulauncher-bg-abc").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        fake.writeText("#!/bin/sh\necho '{\"path\":\"${img.path}\"}'\n")
        val r = run("bgget 2-orbit.jpg")
        assertEquals(0, r.code)
        assertEquals("\u0001\u0002\u0003", r.out)
        assertTrue(!img.exists())
        fake.writeText("#!/bin/sh\necho '{\"path\":\"/etc/passwd\"}'\n")
        assertEquals(1, run("bgget 2-orbit.jpg").code)
    }

    @Test fun watchStopsWhereTheLauncherSaysNo() {
        fake.writeText("#!/bin/sh\necho 'nebulauncher: theme sync is off' >&2\nexit 3\n")
        val r = run("watch", theme = File(dir, "theme").apply { writeText("x\n") })
        assertEquals(3, r.code)
        assertTrue(r.out, !r.out.contains("theme\""))
    }

    @Test fun watchWakesForAWidgetChange() {
        fake.writeText("#!/bin/sh\necho '{\"theme\":true,\"background\":false}'\n")
        val theme = File(dir, "theme").apply { writeText("x\n\nabc123\n") }
        assertEquals("{\"theme\":\"x\",\"background\":\"\",\"key\":\"x//abc123\",\"syncTheme\":true}\n", run("watch x//000", theme = theme).out)
    }

    @Test fun watchAnswersWhenWhatDevicesMayFollowChanged() {
        fake.writeText("#!/bin/sh\necho '{\"theme\":true,\"background\":false}'\n")
        val theme = File(dir, "theme").apply { writeText("x\n\n\nlinks1\n") }
        Thread {
            Thread.sleep(1_000)
            theme.writeText("x\n\n\nlinks2\n")
        }.start()
        val started = System.nanoTime()
        assertEquals("{\"theme\":\"x\",\"background\":\"\",\"key\":\"x//\",\"syncTheme\":true}\n", run("watch x//", theme = theme).out)
        assertTrue(System.nanoTime() - started < 10_000_000_000)
    }

    @Test fun statePutHandsOverStdin() {
        fake.writeText("#!/bin/sh\nprintf '%s|' \"\$@\"\ncat \"\$6\"\n")
        val r = run("state put notes.owl", "{\"savedAt\":1,\"values\":{}}".toByteArray())
        assertTrue(r.out, r.out.startsWith("link|state|abc123|put|notes.owl|"))
        assertTrue(r.out, r.out.endsWith("{\"savedAt\":1,\"values\":{}}"))
        assertEquals(listOf("nebulauncher"), dir.list()!!.toList())
    }

    /** nebulauncher-sync, the plugin's script that the launcher runs to follow other devices (DeviceSync), parses. */
    @Test fun syncEngineParses() {
        val p = ProcessBuilder(BASH!!, "-n", File("src/main/assets/nebulauncher-sync.sh").absolutePath).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(10, TimeUnit.SECONDS))
        assertEquals(out, 0, p.exitValue())
    }

    @Test fun refusesAWidgetTooBig() {
        val r = run("put big.owl", ByteArray(ComputerLink.MAX_BYTES.toInt() + 1) { 'a'.code.toByte() })
        assertEquals(2, r.code)
        assertEquals(listOf("nebulauncher"), dir.list()!!.toList())
    }

    private companion object {
        val BASH = listOf("/opt/homebrew/bin/bash", "/usr/local/bin/bash", "/usr/bin/bash", "/bin/bash").firstOrNull { File(it).canExecute() }
    }
}
