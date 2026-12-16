package dev.nebulauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class SystemUpdatesTest {
    private val day = 24 * 60 * 60 * 1000L

    @Test fun aDayOldCheckRunsAgainOnAnUnmeteredNetwork() {
        assertTrue(SystemUpdates.checkDue(now = 2 * day, checkedAt = day, lastAttempt = day, metered = false, saver = false))
        assertFalse(SystemUpdates.checkDue(now = 2 * day - 1, checkedAt = day, lastAttempt = day, metered = false, saver = false))
    }

    @Test fun meteredNetworkOrBatterySaverSkipsTheCheck() {
        assertFalse(SystemUpdates.checkDue(now = 3 * day, checkedAt = 0, lastAttempt = 0, metered = true, saver = false))
        assertFalse(SystemUpdates.checkDue(now = 3 * day, checkedAt = 0, lastAttempt = 0, metered = false, saver = true))
    }

    @Test fun aFailedCheckRetriesAfterFifteenMinutes() {
        val now = 3 * day
        assertFalse(SystemUpdates.checkDue(now, checkedAt = 0, lastAttempt = now - 14 * 60_000, metered = false, saver = false))
        assertTrue(SystemUpdates.checkDue(now, checkedAt = 0, lastAttempt = now - 15 * 60_000, metered = false, saver = false))
    }

    /** A check killed mid-sync leaves its lock; the next one clears it rather than failing on it until Linux restarts (#322). */
    @Test fun checkClearsALockNoPacmanHolds() {
        val dir = createTempDirectory("updates").toFile()
        val t = File(dir, "nebulauncher-updates")
        val bin = File(dir, "bin").apply { mkdirs() }
        // pacman as it behaves: -Sy fails on a lock, otherwise takes and drops it.
        File(bin, "pacman").apply {
            writeText(
                """
                #!/bin/sh
                case "${'$'}1" in
                  -Sy) [ -e "$t/db.lck" ] && exit 1; exit 0 ;;
                  -Qu) echo 'bash 5.3-1 -> 5.3-2' ;;
                esac
                """.trimIndent(),
            )
            setExecutable(true)
        }
        val pgrep = File(bin, "pgrep").apply { writeText(""); setExecutable(true) }
        fun check(): String {
            val script = SystemUpdates.CHECK_SCRIPT.replace("/var/cache/nebulauncher-updates", t.path)
            val process = ProcessBuilder("sh", "-c", script).redirectErrorStream(true)
            process.environment()["PATH"] = "${bin.path}:${System.getenv("PATH")}"
            return process.start().inputStream.bufferedReader().use { it.readText() }
        }

        t.mkdirs()
        File(t, "db.lck").writeText("")
        pgrep.writeText("#!/bin/sh\nexit 1\n")
        assertTrue(check().startsWith("#pacman\nbash 5.3-1 -> 5.3-2\n"))
        assertTrue("stale lock left", !File(t, "db.lck").exists())

        File(t, "db.lck").writeText("")
        pgrep.writeText("#!/bin/sh\nexit 0\n")
        assertEquals("#pacman-error\n#mise\n", check().substringBefore("{"))
        assertTrue("a held lock went", File(t, "db.lck").exists())
        dir.deleteRecursively()
    }
}
