package dev.nebulauncher.preset

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ThemeSetHooksTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun theThemeSetHooksRunInNameOrderWithTheThemesNameAndAFailureDoesntStopTheRest() {
        val home = tmp.newFolder("home")
        val out = File(home, "out")
        fun hook(
            path: String,
            body: String,
        ) = File(home, ".config/omarchy/hooks/$path").apply {
            parentFile.mkdirs()
            writeText(body)
        }
        hook("theme-set", "echo \"main \$1\" >> ${out.path}\n")
        hook("theme-set.d/20-b", "echo \"b \$1\" >> ${out.path}\n")
        hook("theme-set.d/10-a", "echo \"a \$1\" >> ${out.path}\nexit 3\n")
        hook("theme-set.d/30-c.sample", "echo \"sample\" >> ${out.path}\n")

        val process =
            ProcessBuilder("/bin/sh", "-c", themeSetHooks("nord"))
                .redirectErrorStream(true)
                .apply { environment()["HOME"] = home.path }
                .start()
        val printed = process.inputStream.bufferedReader().readText()
        process.waitFor()

        assertEquals("main nord\na nord\nb nord\n", out.readText())
        assertEquals("hook failed: ${home.path}/.config/omarchy/hooks/theme-set.d/10-a (3)\n", printed)
    }
}
