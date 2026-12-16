package dev.nebulauncher.preset

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PresetSwitchTest {
    @get:Rule val tmp = TemporaryFolder()

    private val presets get() = File(tmp.root, "presets")
    private val layoutFile get() = File(tmp.root, "home/layout.toml")
    private val guestHome get() = File(tmp.root, "arch/root")
    private val recordFile get() = File(tmp.root, SetupRecord.FILE)

    private class FakeLook(
        override val widgetDir: File,
        override val styleReadAtStart: Boolean,
        private val layoutFile: File,
    ) : SetupLook {
        override var style = Style()
        var swapFails = false

        override fun updateStyle(change: (Style) -> Style) {
            style = change(style)
        }

        override suspend fun awaitWidgets() = Unit

        override suspend fun flushHome() = Unit

        override suspend fun applyLayout(text: String) {
            layoutFile.parentFile.mkdirs()
            layoutFile.writeText(text)
        }

        override suspend fun swapWidgets(change: suspend (File) -> Unit) {
            check(!swapFails) { "widgets are busy" }
            change(widgetDir)
        }
    }

    private fun write(
        path: String,
        text: String,
    ) = File(tmp.root, path).apply {
        parentFile.mkdirs()
        writeText(text)
    }

    private fun look(styleReadAtStart: Boolean) = FakeLook(File(tmp.root, "widgets").apply { mkdirs() }, styleReadAtStart, layoutFile)

    private fun setups(
        look: SetupLook,
        linux: Boolean = false,
    ) = PresetSetups(look, presets, layoutFile, guestHome, { linux }, { null }, { emptyList() }, { _, _ -> }, { _, _ -> }, recordFile)

    private val nordStyle = "version = ${StyleFile.VERSION}\nwidgets.gaps-in = 3\nbackground = \"2-fjord.png\"\nlock-wallpaper = \"background\"\n"

    @Test fun aStyleFileThatWasntReadAtStartTakesTheShownPresetsLookInsteadOfSavingDefaultsOverIt() =
        runBlocking {
            write("presets/nord/style.toml", nordStyle)
            write("presets/nord/layout.toml", "columns = 5\n")
            write("home/layout.toml", "columns = 5\n")
            SetupRecord(recordFile).setLive("nord")
            val look = look(styleReadAtStart = false)
            val setups = setups(look)

            setups.start(look.style[Style.PRESET] ?: PresetDirs.DEFAULT)

            assertEquals("nord", setups.shown)
            assertEquals("nord", look.style[Style.PRESET])
            assertEquals(3.0, look.style[Style.GAPS_IN], 0.0)
            assertEquals("2-fjord.png", look.style[Style.BACKGROUND])
            setups.saveShown("nord")
            assertEquals(nordStyle, File(presets, "nord/style.toml").readText())
            assertFalse(File(presets, "default/style.toml").exists())
        }

    @Test fun aStyleFileReadAtStartIsLeftAsItIs() =
        runBlocking {
            write("presets/nord/style.toml", nordStyle)
            SetupRecord(recordFile).setLive("nord")
            val look = look(styleReadAtStart = true)
            val setups = setups(look)

            setups.start(PresetDirs.DEFAULT)

            assertEquals("nord", setups.shown)
            assertNull(look.style[Style.PRESET])
            assertEquals(Style.GAPS_IN.default, look.style[Style.GAPS_IN], 0.0)
        }

    @Test fun aPresetPartlyPutUpIsTheShownOne() =
        runBlocking {
            write("presets/nord/style.toml", nordStyle)
            write("presets/frieren/layout.toml", "columns = 4\n")
            write("presets/frieren/widgets/clock.owl", "widget \"frieren clock\" { }\n")
            SetupRecord(recordFile).setLive("nord")
            val look = look(styleReadAtStart = true)
            val setups = setups(look)
            setups.start("nord")
            look.swapFails = true

            setups.putUp("frieren", setups.change("frieren") { true })

            assertEquals("frieren", setups.shown)
            assertEquals("frieren", SetupRecord(recordFile).live())
            assertEquals("frieren", setups.status?.preset)
            assertEquals("columns = 4\n", layoutFile.readText())
        }

    @Test fun linuxBecomingReadyGetsTheShownPresetsLinuxFilesWhereTheGuestHasNone() =
        runBlocking {
            write("presets/nord/style.toml", nordStyle)
            write("presets/nord/starship.toml", "format = \"nord\"\n")
            write("presets/nord/fastfetch.jsonc", "{ \"nord\": true }\n")
            write("arch/root/.config/fastfetch/config.jsonc", "{ \"mine\": true }\n")
            SetupRecord(recordFile).setLive("nord")
            val setups = setups(look(styleReadAtStart = true), linux = true)
            setups.start("nord")

            setups.linuxReady()

            assertEquals("format = \"nord\"\n", File(guestHome, ".config/starship.toml").readText())
            assertEquals("{ \"mine\": true }\n", File(guestHome, ".config/fastfetch/config.jsonc").readText())
            assertFalse(File(guestHome, ".config/omarchy/branding/about.txt").exists())
        }
}
