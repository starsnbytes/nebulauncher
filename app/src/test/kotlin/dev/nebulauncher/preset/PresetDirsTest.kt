package dev.nebulauncher.preset

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class PresetDirsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val root get() = File(tmp.root, "presets")
    private val dirs by lazy { PresetDirs(root) }

    private fun write(
        path: String,
        text: String = "",
    ) = File(root, path).apply {
        parentFile.mkdirs()
        writeText(text)
    }

    private fun read(path: String) = File(root, path).takeIf { it.isFile }?.readText()

    private fun colors(background: String) = "background = \"$background\"\nforeground = \"#ffffff\"\n"

    @Test fun defaultComesFirstThenByName() {
        write("nord/colors.toml", colors("#2e3440"))
        write("default/colors.toml", colors("#1a1b26"))
        write("aetheria/colors.toml", colors("#101010"))
        write("Bad Name/colors.toml", colors("#000000"))
        write(".copy-x/colors.toml", colors("#000000"))
        assertEquals(listOf("default", "aetheria", "nord"), dirs.scan().map { it.name })
    }

    @Test fun whatAPresetLacksComesFromDefault() {
        write("default/colors.toml", colors("#1a1b26"))
        write("default/backgrounds/1-liftoff.webp")
        write("bare/style.toml", "version = 2\n")
        val bare = dirs.load("bare")!!
        assertEquals("#1a1b26", bare.colors["background"])
        assertEquals(listOf(File(root, "default/backgrounds/1-liftoff.webp")), bare.backgrounds())
        assertEquals(File(root, "default/colors.toml"), bare.guestFiles().getValue("colors.toml"))
        assertFalse(bare.isOwnBackground(bare.backgrounds().single()))
        write("bare/colors.toml", colors("#2e3440"))
        write("bare/backgrounds/2-mine.jpg")
        val own = dirs.load("bare")!!
        assertEquals("#2e3440", own.colors["background"])
        assertEquals(listOf("2-mine.jpg"), own.backgrounds().map { it.name })
        assertTrue(own.isOwnBackground(own.backgrounds().single()))
        assertEquals(File(root, "bare/colors.toml"), own.guestFiles().getValue("colors.toml"))
    }

    @Test fun linuxGetsThePresetsOmarchyFilesButNotItsSetup() {
        write("default/colors.toml", colors("#1a1b26"))
        write("nord/colors.toml", colors("#2e3440"))
        write("nord/btop.theme", "btop")
        write("nord/neovim.lua", "lua")
        write("nord/preview.png")
        write("nord/Preview.JPG")
        write("nord/.setup.json", "{}")
        for (name in SetupFiles.FILES) write("nord/$name", "setup")
        write("nord/widgets/a.owl", "widget \"a\" { }\n")
        assertEquals(listOf("btop.theme", "colors.toml", "neovim.lua"), dirs.load("nord")!!.guestFiles().keys.sorted())
    }

    @Test fun shortOrFunctionColorsKeepThePreset() {
        write("default/colors.toml", "background = \"#fff\"\nforeground = \"rgb(0, 0, 0)\"\norange = \"0xff8800\"\n")
        write("nord/colors.toml", colors("#2e3440"))
        assertEquals(listOf("default", "nord"), dirs.scan().map { it.name })
    }

    @Test fun symlinksAreSkipped() {
        val secret = File(tmp.root, "secret.txt").apply { writeText("secret") }
        write("mine/colors.toml", colors("#000000"))
        Files.createSymbolicLink(File(root, "mine/btop.theme").toPath(), secret.toPath())
        Files.createSymbolicLink(File(root, "linked").toPath(), File(root, "mine").toPath())
        assertTrue("btop.theme" !in dirs.load("mine")!!.guestFiles())
        assertNull(dirs.load("linked"))
        assertEquals(listOf("mine"), dirs.names())
    }

    @Test fun namesAreOmarchysThemeNames() {
        for (good in listOf("nord", "tokyo-night", "_x", "a.b+c-1")) assertTrue(good, PresetDirs.isValidName(good))
        for (bad in listOf("", ".", "..", ".hidden", "-x", "+x", "Nord", "a b", "a/b", "../x", "ä")) assertFalse(bad, PresetDirs.isValidName(bad))
        write("nord/colors.toml", colors("#2e3440"))
        assertFalse(dirs.canCreate("nord"))
        assertFalse(dirs.canCreate("../nord"))
        assertTrue(dirs.canCreate("nord-2"))
        assertNull(dirs.load(".."))
    }

    @Test fun olderThemeGetsColorsFromAlacritty() {
        val normal = listOf("black", "red", "green", "yellow", "blue", "magenta", "cyan", "white").joinToString("\n") { "$it = \"#102030\"" }
        write("old/alacritty.toml", "[colors.primary]\nbackground = \"#0a0b0c\"\n[colors.normal]\n$normal\n")
        assertEquals("#0a0b0c", dirs.load("old")!!.colors["background"])
    }

    @Test fun previewIsThePresetsOwnElseItsFirstBackground() {
        write("default/colors.toml", colors("#1a1b26"))
        write("default/backgrounds/1-liftoff.webp")
        write("nord/Preview.JPG")
        write("nord/preview.png")
        write("bare/backgrounds/b.jpg")
        write("bare/backgrounds/a.jpg")
        write("empty/style.toml")
        assertEquals("preview.png", dirs.load("nord")!!.preview.name)
        assertEquals("a.jpg", dirs.load("bare")!!.preview.name)
        assertEquals("1-liftoff.webp", dirs.load("empty")!!.preview.name)
    }

    @Test fun findsARenumberedBackground() {
        write("tokyo-night/colors.toml", colors("#1a1b26"))
        for (f in listOf("0-liftoff.webp", "1-winding-road.webp", "2-quattro.webp", "3-2-swirl.webp")) write("tokyo-night/backgrounds/$f")
        val preset = dirs.load("tokyo-night")!!
        assertEquals("2-quattro.webp", preset.backgroundNamed("2-quattro.webp")!!.name)
        assertEquals("2-quattro.webp", preset.backgroundNamed("1-quattro.webp")!!.name)
        assertEquals("3-2-swirl.webp", preset.backgroundNamed("2-2-swirl.webp")!!.name)
        assertNull(preset.backgroundNamed("quattro.webp"))
        assertEquals("0-liftoff.webp", preset.backgroundFor("9-gone.webp")!!.name)
        assertEquals("0-liftoff.webp", preset.backgroundFor(null)!!.name)
    }

    @Test fun duplicateCopiesTheWholeFolder() {
        write("nord/colors.toml", colors("#2e3440"))
        write("nord/backgrounds/1.jpg", "jpg")
        write("nord/style.toml", "version = 2\n")
        write("nord/widgets/a.owl", "widget \"a\" { }\n")
        write("nord/.old/20260101-000000/layout.toml", "history")
        dirs.duplicate("nord", "nord-copy")
        for (path in listOf("colors.toml", "backgrounds/1.jpg", "style.toml", "widgets/a.owl", ".old/20260101-000000/layout.toml")) {
            assertEquals(path, read("nord/$path"), read("nord-copy/$path"))
        }
        assertEquals(listOf("nord", "nord-copy"), dirs.names())
        assertFalse(root.list()!!.any { it.startsWith(".copy") })
    }

    @Test fun duplicateRefusesATakenOrBadName() {
        write("nord/colors.toml", colors("#2e3440"))
        write("kanagawa/colors.toml", colors("#1f1f28"))
        for (to in listOf("kanagawa", "Bad", "../x")) {
            try {
                dirs.duplicate("nord", to)
                fail(to)
            } catch (e: IllegalArgumentException) {
                assertEquals(colors("#1f1f28"), read("kanagawa/colors.toml"))
            }
        }
    }

    @Test fun renameMovesTheFolderButNeverDefault() {
        write("default/colors.toml", colors("#1a1b26"))
        write("nord/colors.toml", colors("#2e3440"))
        write("nord/style.toml", "version = 2\n")
        dirs.rename("nord", "arctic")
        assertFalse(File(root, "nord").exists())
        assertEquals("version = 2\n", read("arctic/style.toml"))
        for ((from, to) in listOf("default" to "other", "arctic" to "default", "arctic" to "Bad", "missing" to "x")) {
            try {
                dirs.rename(from, to)
                fail("$from -> $to")
            } catch (e: IllegalArgumentException) {
                assertTrue(File(root, "default/colors.toml").isFile && File(root, "arctic/colors.toml").isFile)
            }
        }
    }

    @Test fun removeDeletesTheFolderButNeverDefault() {
        write("default/colors.toml", colors("#1a1b26"))
        write("nord/colors.toml", colors("#2e3440"))
        write("nord/widgets/a.owl")
        dirs.remove("nord")
        assertFalse(File(root, "nord").exists())
        for (name in listOf("default", "..")) {
            try {
                dirs.remove(name)
                fail(name)
            } catch (e: IllegalArgumentException) {
                assertTrue(File(root, "default/colors.toml").isFile)
            }
        }
    }

    @Test fun theDefaultGetsWhatItMisses() {
        val shipped = mapOf("colors.toml" to colors("#1a1b26"), "backgrounds/1-liftoff.webp" to "liftoff")
        val open = { path: String -> shipped.getValue(path).toByteArray() }
        dirs.ensureDefault(shipped.keys.toList(), open)
        assertEquals(colors("#1a1b26"), read("default/colors.toml"))
        assertEquals("liftoff", read("default/backgrounds/1-liftoff.webp"))
        write("default/colors.toml", colors("#000000"))
        File(root, "default/backgrounds/1-liftoff.webp").delete()
        write("default/backgrounds/mine.jpg", "mine")
        dirs.ensureDefault(shipped.keys.toList(), open)
        assertEquals(colors("#000000"), read("default/colors.toml"))
        assertNull(read("default/backgrounds/1-liftoff.webp"))
        File(root, "default/backgrounds/mine.jpg").delete()
        dirs.ensureDefault(shipped.keys.toList(), open)
        assertEquals("liftoff", read("default/backgrounds/1-liftoff.webp"))
    }

    @Test fun theShippedDefaultIsTokyoNightWithLiftoff() {
        val assets = File("src/main/assets/presets/default")
        val colors = PresetColors.load(File(assets, "colors.toml"))
        assertEquals("#1a1b26", colors["background"])
        assertEquals(listOf("1-liftoff.webp"), File(assets, "backgrounds").list()!!.toList())
    }
}
