package dev.nebulauncher.preset

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PresetColorsTest {
    private val alacritty =
        """
        [colors.primary]
        background = "#1a1b26"
        foreground = '0xC0CAF5' # a comment

        [colors.normal]
        black = "#15161e"
        red = "#f7768e"
        green = "#9ece6a"
        yellow = "#e0af68"
        blue = "#7aa2f7"
        magenta = "#bb9af7"
        cyan = "#7dcfff"
        white = "#a9b1d6"

        [colors]
        bright.red = "#ff0000"
        normal.red = "#000000"

        [colors.bright]
        black = "#414868"

        [[hints.enabled]]
        black = "#123456"
        """.trimIndent()

    @Test fun readsAlacrittyLikeOmarchy() {
        val c = PresetColors.fromAlacritty(alacritty)!!
        assertEquals("#1a1b26", c["background"])
        assertEquals("#c0caf5", c["foreground"])
        assertEquals("#1a1b26", c["color0"])
        assertEquals("#f7768e", c["color1"])
        assertEquals("#c0caf5", c["color7"])
        assertEquals("#414868", c["color8"])
        assertEquals("#ff0000", c["color9"])
        assertEquals("#9ece6a", c["color10"])
        assertEquals("#7aa2f7", c["accent"])
        assertEquals("#c0caf5", c["selection"])
        assertEquals("#f7768e", PresetColors.resolve(c)["red"])
    }

    @Test fun themeTypeFollowsMode() {
        assertEquals("dark", PresetColors.resolve(mapOf("background" to "#1a1b26"))["theme_type"])
        assertEquals("light", PresetColors.resolve(mapOf("background" to "#1a1b26", "mode" to "light"))["theme_type"])
        assertEquals("light", PresetColors.resolve(mapOf("background" to "#1a1b26", "theme_type" to "light"))["mode"])
    }

    @Test fun colorsThatArentSixDigitHexStayAsWrittenAndDeriveNothing() {
        val c = PresetColors.resolve(mapOf("background" to "#fff", "red" to "rgb(255, 0, 0)", "orange" to "0xff8800", "blue" to "#0000ff"))
        assertEquals("#fff", c["background"])
        assertNull(c["dark_background"])
        assertNull(c["bright_red"])
        assertNull(c["brown"])
        assertEquals("dark", c["mode"])
        assertEquals("#3333ff", c["bright_blue"])
    }

    @Test fun needsAllNormalColors() {
        assertNull(PresetColors.fromAlacritty("[colors.normal]\nblack = \"#000000\"\n"))
    }
}
