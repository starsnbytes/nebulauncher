package dev.nebulauncher.preset

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PresetSetupsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val presets get() = File(tmp.root, "presets")

    private val stockFiles =
        mapOf(
            "strip.owl" to "strip \"stock\" { }\n",
            "drawer.owl" to "panel \"drawer\" { }\n",
            "keybar.owl" to "keybar \"stock\" { }\n",
            "10-clock.owl" to "widget \"clock\" { }\n",
        )

    private val folders by lazy { SetupFolders(presets) { stockFiles[it]?.toByteArray() } }

    private fun write(
        path: String,
        text: String,
    ) = File(presets, path).apply {
        parentFile.mkdirs()
        writeText(text)
    }

    private fun read(path: String) = File(presets, path).takeIf { it.isFile }?.readText()

    private fun widgets(vararg pairs: Pair<String, String>) = pairs.associate { (n, t) -> n to t.toByteArray() }

    private fun stockWidgets() = stockFiles.filterKeys { it in SetupFiles.ALWAYS }.mapValues { it.value.toByteArray() }

    private fun style(vararg pairs: Pair<String, Any>): Map<String, Any> = linkedMapOf<String, Any>("version" to 1.0).apply { putAll(pairs) }

    private val noDefaults: (String) -> ByteArray? = { null }

    private fun stamp(dir: File) = dir.walkTopDown().filter { it.isFile }.associate { it.path to (it.lastModified() to it.readText()) }

    @Test fun everySettingIsEitherThemedOrDevice() {
        assertEquals(StyleFile.ALL.toSet(), (StyleFile.PER_PRESET + StyleFile.DEVICE).toSet())
        assertTrue(StyleFile.PER_PRESET.intersect(StyleFile.DEVICE.toSet()).isEmpty())
        assertEquals(StyleFile.ALL.size, StyleFile.PER_PRESET.size + StyleFile.DEVICE.size)
        assertTrue(Style.PRESET in StyleFile.DEVICE && Style.TERMINAL_TEXT in StyleFile.DEVICE)
        assertTrue(Style.BACKGROUND in StyleFile.PER_PRESET && Style.TERMINAL_FONT in StyleFile.PER_PRESET && Style.STRIP_FILE in StyleFile.PER_PRESET && Style.KEYBAR_FILE in StyleFile.PER_PRESET)
    }

    @Test fun aSetupTakesThemedKeysKeepsDeviceOnesAndDefaultsTheRest() {
        val live =
            Style()
                .with(Style.PRESET, "nord")
                .with(Style.TERMINAL_TEXT, 14.0)
                .with(Style.FORCE_SINGLE_PAGE, true)
                .with(Style.GAPS_IN, 10.0)
                .with(Style.CORNER_SCALE, 1.0)
        val setup = style("theme" to "other", "terminal.text" to 8.0, "widgets.gaps-in" to 2.0, "home.strip" to "frieren-strip.owl", "no.such-key" to 1.0)
        val next = live.withPreset("frieren", setup)
        assertEquals("frieren", next[Style.PRESET])
        assertEquals(14.0, next[Style.TERMINAL_TEXT], 0.0)
        assertTrue(next[Style.FORCE_SINGLE_PAGE])
        assertEquals(2.0, next[Style.GAPS_IN], 0.0)
        assertEquals(Style.CORNER_SCALE.default, next[Style.CORNER_SCALE], 0.0)
        assertEquals("frieren-strip.owl", next[Style.STRIP_FILE])
    }

    @Test fun aSetupsWallpaperWinsOverTheFirstBackground() {
        val live = Style().with(Style.PRESET, "nord").with(Style.BACKGROUND, "1-nord.png")
        assertNull(live.withPreset("frieren", style("widgets.gaps-in" to 2.0))[Style.BACKGROUND])
        assertEquals("3-set.jpg", live.withPreset("frieren", style("background" to "3-set.jpg"))[Style.BACKGROUND])
        assertNull(live.withPreset("frieren", null)[Style.BACKGROUND])
        assertEquals("3-set.jpg", live.withSetupKeys(style("background" to "3-set.jpg"))[Style.BACKGROUND])
        assertEquals("1-nord.png", live.withSetupKeys(style())[Style.BACKGROUND])
    }

    @Test fun theSourceIsThePresetsOwnThenTheDefaultThenNone() {
        assertNull(folders.source("nord"))
        assertNull(folders.load("nord"))
        write("default/layout.toml", "version = 1\n")
        assertEquals(File(presets, "default"), folders.source("nord"))
        write("nord/style.toml", "version = 1\n")
        assertEquals(File(presets, "nord"), folders.source("nord"))
    }

    @Test fun aPresetsOwnSetupFallsBackToTheDefaultFileByFile() {
        write("default/layout.toml", "columns = 6\n")
        write("default/about.txt", "default about")
        write("default/widgets/clock.owl", "widget \"default clock\" { }\n")
        write("nord/style.toml", "version = 1\nwidgets.gaps-in = 3\n")
        write("nord/widgets/clock.owl", "widget \"nord clock\" { }\n")
        val setup = folders.load("nord")!!
        assertEquals(3.0, setup.style!!["widgets.gaps-in"])
        assertEquals("columns = 6\n", setup.layout)
        assertEquals("default about", String(setup.extras.getValue("about.txt")))
        assertEquals("widget \"nord clock\" { }\n", String(setup.widgets.getValue("clock.owl")))
        assertEquals(setOf("clock.owl") + SetupFiles.ALWAYS, setup.widgets.keys)
    }

    @Test fun aPresetWithoutWidgetsOfItsOwnTakesTheDefaultsWidgetsAsAWhole() {
        write("default/widgets/clock.owl", "widget \"default clock\" { }\n")
        SetupFiles.writeReferences(File(presets, "default"), setOf("10-clock.owl"))
        write("nord/style.toml", "version = 1\nwidgets.gaps-in = 3\n")
        val setup = folders.load("nord")!!
        assertEquals(setOf("clock.owl", "10-clock.owl") + SetupFiles.ALWAYS, setup.widgets.keys)
        assertEquals("widget \"default clock\" { }\n", String(setup.widgets.getValue("clock.owl")))
        assertTrue("10-clock.owl" in setup.stock)

        assertTrue(folders.save("nord", Setup(style("widgets.gaps-in" to 4.0), null, setup.widgets), noDefaults))
        assertEquals(4.0, Toml.parse(read("nord/style.toml")!!)["widgets.gaps-in"])
        assertFalse(SetupFiles.hasWidgets(File(presets, "nord")))
        assertEquals(setup.widgets.keys, folders.load("nord")!!.widgets.keys)

        write("nord/widgets/own.owl", "widget \"own\" { }\n")
        assertEquals(setOf("own.owl") + SetupFiles.ALWAYS, folders.load("nord")!!.widgets.keys)
    }

    @Test fun onlyWidgetsFacesPanelsStripsAndKeyBarsBelongToAPreset() {
        val dir = File(tmp.root, "widgets").apply { mkdirs() }
        File(dir, "a.owl").writeText("widget \"a\" { }\n")
        File(dir, "b.owl").writeText("// a comment\nface \"b\" { }\n")
        File(dir, "c.owl").writeText("panel \"c\" { }\n")
        File(dir, "d.owl").writeText("strip \"d\" { }\n")
        File(dir, "e.owl").writeText("keybar \"e\" { }\n")
        File(dir, "app.owl").writeText("app \"x\" { }\n")
        File(dir, "wall.owl").writeText("wallpaper \"w\" { }\n")
        File(dir, ".stock-strip.owl").writeText("strip \"stock\" { }\n")
        File(dir, "parked.owl").writeText("// Parked by `theme`: this widget belongs to another theme, and this keeps its saved values.\nkeybar \"parked\" { }\n")
        File(dir, "notes.txt").writeText("widget \"n\" { }\n")
        assertEquals(setOf("a.owl", "b.owl", "c.owl", "d.owl", "e.owl"), SetupFiles.widgetsIn(dir).keys)
    }

    @Test fun anUnchangedSetupWritesNothing() {
        write("nord/style.toml", "version = 1\nwidgets.gaps-in = 3\ntheme = \"nord\"\nterminal.text = 9\n")
        write("nord/layout.toml", "columns = 6\n[[page]]\ntiles = []\n")
        write("nord/widgets/a.owl", "widget \"a\" { }\n")
        val before = stamp(presets)
        val live = Setup(style("widgets.gaps-in" to 3.0), "columns = 6\n\n[[page]]\ntiles = [ ]\n", widgets("a.owl" to "widget \"a\" { }\n") + stockWidgets())
        assertFalse(folders.save("nord", live, noDefaults))
        assertEquals(before, stamp(presets))
    }

    @Test fun aPresetShowingTheDefaultUnchangedGetsNoSetupFiles() {
        write("default/style.toml", "version = 1\n")
        write("default/layout.toml", "columns = 6\n")
        val live = Setup(style(), "columns = 6\n", stockWidgets())
        write("nord/colors.toml", "background = \"#2e3440\"\n")
        assertFalse(folders.save("nord", live, noDefaults))
        assertFalse(SetupFiles.hasSetup(File(presets, "nord")))
    }

    @Test fun aChangedSetupWritesOnlyWhatChanged() {
        write("nord/style.toml", "version = 1\nwidgets.gaps-in = 3\n")
        write("nord/layout.toml", "columns = 6\n")
        write("nord/widgets/a.owl", "widget \"a\" { }\n")
        write("nord/widgets/b.owl", "widget \"b\" { }\n")
        write("nord/widgets/gone.owl", "widget \"gone\" { }\n")
        val old = System.currentTimeMillis() - 60_000
        File(presets, "nord").walkTopDown().forEach { it.setLastModified(old) }
        val live = Setup(style("widgets.gaps-in" to 3.0), "columns = 6\n", widgets("a.owl" to "widget \"a\" { }\n", "b.owl" to "widget \"b2\" { }\n") + stockWidgets())
        assertTrue(folders.save("nord", live, noDefaults))
        assertEquals(old, File(presets, "nord/style.toml").lastModified())
        assertEquals(old, File(presets, "nord/layout.toml").lastModified())
        assertEquals(old, File(presets, "nord/widgets/a.owl").lastModified())
        assertEquals("widget \"b2\" { }\n", read("nord/widgets/b.owl"))
        assertNull(read("nord/widgets/gone.owl"))
        assertEquals(live.widgets.keys, folders.load("nord")!!.widgets.keys)
    }

    @Test fun aChangedPresetShowingTheDefaultGetsSetupFilesOfItsOwn() {
        write("default/style.toml", "version = 1\n")
        write("default/layout.toml", "columns = 6\n")
        write("default/starship.toml", "format = \"x\"\n")
        val live =
            Setup(
                style("widgets.gaps-in" to 3.0, "theme" to "nord"),
                "columns = 6\n",
                widgets("a.owl" to "widget \"a\" { }\n") + stockWidgets(),
                mapOf("starship.toml" to "format = \"x\"\n".toByteArray(), "about.txt" to "mine".toByteArray()),
            )
        assertTrue(folders.save("nord", live, { if (it == "about.txt") "stock about".toByteArray() else null }))
        val style = Toml.parse(read("nord/style.toml")!!)
        assertEquals(3.0, style["widgets.gaps-in"])
        assertFalse("theme" in style || "preset" in style)
        assertEquals("columns = 6\n", read("nord/layout.toml"))
        assertEquals("widget \"a\" { }\n", read("nord/widgets/a.owl"))
        assertEquals("mine", read("nord/about.txt"))
        assertNull(read("nord/starship.toml"))
        assertNull(read("default/widgets/a.owl"))
    }

    @Test fun aStockWidgetIsSavedByNameAndLoadedAsTheCurrentStock() {
        write("nord/style.toml", "version = 1\n")
        write("nord/widgets/10-clock.owl", "widget \"old copy\" { }\n")
        val live = Setup(style(), null, widgets("10-clock.owl" to stockFiles.getValue("10-clock.owl")) + stockWidgets())
        assertTrue(folders.save("nord", live, noDefaults))
        assertNull(read("nord/widgets/10-clock.owl"))
        assertEquals(setOf("10-clock.owl") + SetupFiles.ALWAYS, SetupFiles.references(File(presets, "nord")))
        val newer = SetupFolders(presets) { name -> stockFiles[name]?.let { "$it// newer\n" }?.toByteArray() }
        val loaded = newer.load("nord")!!
        assertArrayEquals("widget \"clock\" { }\n// newer\n".toByteArray(), loaded.widgets.getValue("10-clock.owl"))
        assertTrue("10-clock.owl" in loaded.stock)
        assertFalse(folders.save("nord", live, noDefaults))
    }

    @Test fun theFirstStartFillsTheDefaultOnce() {
        val live = Setup(style("widgets.gaps-in" to 3.0), "columns = 6\n", widgets("a.owl" to "widget \"a\" { }\n"))
        assertTrue(folders.seed(live, noDefaults))
        assertEquals("widget \"a\" { }\n", read("default/widgets/a.owl"))
        assertFalse(folders.seed(Setup(style(), null, emptyMap()), noDefaults))
        assertEquals("columns = 6\n", read("default/layout.toml"))
    }

    @Test fun retiredWidgetsOfAnyPresetsSetupAreKept() {
        write("nord/widgets/a.owl", "widget \"a\" { }\n")
        write("frieren/widgets/b.owl", "widget \"b\" { }\n")
        SetupFiles.writeReferences(File(presets, "default").apply { mkdirs() }, setOf("10-clock.owl", "../escape.owl"))
        assertEquals(setOf("a.owl", "b.owl", "10-clock.owl"), folders.retained())
    }

    @Test fun aPresetHoldingOnlyItsOldOnesFallsBackToTheDefault() {
        write("default/layout.toml", "columns = 6\n")
        write("nord/.old/20260101-000000/layout.toml", "columns = 4\n")
        assertFalse(folders.hasOwn("nord"))
        assertEquals(File(presets, "default"), folders.source("nord"))
        assertEquals("columns = 6\n", folders.load("nord")!!.layout)
    }

    @Test fun wholeNumberSettingsSurviveAPresetRoundTrip() {
        val live =
            Style()
                .with(Style.COLUMNS, 5)
                .with(Style.HOME_PAGE, 2)
                .with(Style.UNFOLDED_COLUMNS, 8)
                .with(Style.GAPS_IN, 3.0)
        val setup = Setup(StyleFile.encodePerPreset(live), "columns = 5\n", stockWidgets())
        assertTrue(folders.seed(setup, noDefaults))
        assertFalse(folders.save("nord", setup, noDefaults))
        assertFalse(SetupFiles.hasSetup(File(presets, "nord")))
        val back = Style().withSetupKeys(folders.load("nord")!!.style!!)
        assertEquals(5, back[Style.COLUMNS])
        assertEquals(2, back[Style.HOME_PAGE])
        assertEquals(8, back[Style.UNFOLDED_COLUMNS])
        assertEquals(3.0, back[Style.GAPS_IN], 0.0)
        val changed = Setup(StyleFile.encodePerPreset(live.with(Style.COLUMNS, 7)), "columns = 5\n", stockWidgets())
        assertTrue(folders.save("nord", changed, noDefaults))
        assertEquals(7, Style().withSetupKeys(folders.load("nord")!!.style!!)[Style.COLUMNS])
    }

    @Test fun savingAPresetDeletesOnlyTheWidgetsItOwns() {
        write("nord/style.toml", "version = 1\n")
        write("nord/widgets/gone.owl", "widget \"gone\" { }\n")
        write("nord/widgets/app.owl", "app \"x\" { }\n")
        write("nord/widgets/wall.owl", "wallpaper \"w\" { }\n")
        write("nord/widgets/parked.owl", "${SetupFiles.PARKED}: kept.\nwidget \"p\" { }\n")
        write("nord/widgets/notes.txt", "widget \"n\" { }\n")
        val live = Setup(style("widgets.gaps-in" to 3.0), null, widgets("a.owl" to "widget \"a\" { }\n") + stockWidgets())
        assertTrue(folders.save("nord", live, noDefaults))
        assertNull(read("nord/widgets/gone.owl"))
        assertEquals("widget \"a\" { }\n", read("nord/widgets/a.owl"))
        for (kept in listOf("app.owl", "wall.owl", "parked.owl", "notes.txt")) assertTrue(kept, File(presets, "nord/widgets/$kept").isFile)
    }

    @Test fun resetSavesTheLiveSetupFirstThenMovesThePresetAside() {
        write("default/layout.toml", "columns = 6\n")
        write("nord/style.toml", "version = 1\nwidgets.gaps-in = 3\n")
        write("nord/widgets/a.owl", "widget \"a\" { }\n")
        SetupFiles.writeReferences(File(presets, "nord"), setOf("10-clock.owl"))
        write("nord/.old/20250101-000000/layout.toml", "history")
        write("nord/colors.toml", "background = \"#2e3440\"\n")
        write("nord/btop.theme", "theme")
        write("nord/backgrounds/1-fjord.png", "png")
        val live = Setup(style("widgets.gaps-in" to 4.0), "columns = 6\n", widgets("a.owl" to "widget \"a2\" { }\n") + stockWidgets())

        val kept = folders.reset("nord", live, noDefaults, "20261215-120000")

        assertEquals(File(presets, "nord/.old/20261215-120000"), kept)
        assertEquals(4.0, Toml.parse(read("nord/.old/20261215-120000/style.toml")!!)["widgets.gaps-in"])
        assertEquals("widget \"a2\" { }\n", read("nord/.old/20261215-120000/widgets/a.owl"))
        assertTrue(File(presets, "nord/.old/20261215-120000/${SetupFiles.REFERENCES}").isFile)
        assertEquals("history", read("nord/.old/20250101-000000/layout.toml"))
        assertEquals(listOf(PresetDirs.OLD, "backgrounds", "btop.theme", "colors.toml"), File(presets, "nord").list()!!.sorted())
        assertFalse(folders.hasOwn("nord"))
        assertEquals(File(presets, "default"), folders.source("nord"))
        assertNull(folders.reset("nord", live, noDefaults, "20261215-120000"))
    }

    @Test fun makeDefaultTurnsThePresetsSetupIntoTheDefaultsAndThePresetFollowsIt() {
        write("default/layout.toml", "columns = 6\n")
        write("default/about.txt", "default about")
        write("default/widgets/old.owl", "widget \"old\" { }\n")
        write("default/colors.toml", "background = \"#1a1b26\"\n")
        write("nord/colors.toml", "background = \"#2e3440\"\n")
        write("nord/style.toml", "version = 1\nwidgets.gaps-in = 3\n")
        write("nord/widgets/a.owl", "widget \"a\" { }\n")
        write("nord/.old/20250101-000000/layout.toml", "history")
        val live = Setup(style("widgets.gaps-in" to 5.0), "columns = 6\n", widgets("a.owl" to "widget \"a\" { }\n", "b.owl" to "widget \"b\" { }\n") + stockWidgets())
        val before = folders.load("nord")!!.widgets.keys

        val kept = folders.makeDefault("nord", live, noDefaults, "20261215-120000")

        assertEquals(File(presets, "nord/.old/20261215-120000"), kept)
        assertEquals("columns = 6\n", read("default/.old/20261215-120000/layout.toml"))
        assertEquals("widget \"old\" { }\n", read("default/.old/20261215-120000/widgets/old.owl"))
        assertEquals(5.0, Toml.parse(read("default/style.toml")!!)["widgets.gaps-in"])
        assertEquals("widget \"b\" { }\n", read("default/widgets/b.owl"))
        assertNull(read("default/widgets/old.owl"))
        assertEquals("columns = 6\n", read("default/layout.toml"))
        assertEquals("default about", read("default/about.txt"))
        assertEquals("background = \"#1a1b26\"\n", read("default/colors.toml"))
        assertEquals("background = \"#2e3440\"\n", read("nord/colors.toml"))
        assertFalse(File(presets, "default/.old/20261215-120000/colors.toml").exists())
        assertEquals("history", read("nord/.old/20250101-000000/layout.toml"))
        assertEquals(5.0, Toml.parse(read("nord/.old/20261215-120000/style.toml")!!)["widgets.gaps-in"])
        assertFalse(folders.hasOwn("nord"))
        assertEquals(File(presets, "default"), folders.source("nord"))
        assertEquals(before + "b.owl", folders.load("nord")!!.widgets.keys)
        assertFalse(folders.save("nord", live, noDefaults))
    }

    @Test fun whichPresetIsUpIsRemembered() {
        val record = SetupRecord(File(tmp.root, SetupRecord.FILE))
        assertNull(record.live())
        record.setLive("nord")
        assertEquals("nord", SetupRecord(File(tmp.root, SetupRecord.FILE)).live())
    }

    @Test fun theStripAndKeyBarAreBareWidgetFileNames() {
        val decoded = StyleFile.decode(style("home.strip" to "../../.bashrc", "keybar.file" to "keys/k.owl"))
        assertEquals(Style.STRIP_FILE.default, decoded.style[Style.STRIP_FILE])
        assertEquals(Style.KEYBAR_FILE.default, decoded.style[Style.KEYBAR_FILE])
        assertEquals(listOf("home.strip", "keybar.file"), decoded.problems.map { it.substringBefore(':') }.sorted())
        for (bad in listOf("strip.txt", ".stock-strip.owl", "a\\b.owl", "/tmp/x.owl")) assertEquals(bad, Style.STRIP_FILE.default, Style().withSetupKeys(style("home.strip" to bad))[Style.STRIP_FILE])
        assertEquals("frieren-keys.owl", Style().withSetupKeys(style("keybar.file" to "frieren-keys.owl"))[Style.KEYBAR_FILE])
    }

    @Test fun thePromptBarFileIsUnsetOrABareWidgetFileName() {
        assertNull(Style()[Style.BAR_FILE])
        assertTrue(Style.BAR_FILE in StyleFile.PER_PRESET)
        assertEquals("bar.owl", Style().withSetupKeys(style("bar.file" to "bar.owl"))[Style.BAR_FILE])
        for (bad in listOf("../x.owl", ".x.owl", "x.txt", "")) {
            val decoded = StyleFile.decode(style("bar.file" to bad))
            assertNull(bad, decoded.style[Style.BAR_FILE])
            assertEquals(bad, listOf("bar.file"), decoded.problems.map { it.substringBefore(':') })
        }
        assertTrue(SetupFiles.owned("bar.owl", "bar \"mine\" {\n Text { text: 1 } }".toByteArray()))
        assertTrue("\n# file = \"bar.owl\"\n" in StyleFile.defaultsText().substringAfter("\n[bar]\n"))
    }

    private fun styleOf(path: String) = Toml.parse(read(path)!!)

    @Test fun aPresetHoldingOnlyItsPicturesIsTheSameAsDefault() {
        write("default/style.toml", "version = 2\nwidgets.gaps-in = 4\nbackground = \"1-liftoff.webp\"\nlock-wallpaper = \"1-liftoff.webp\"\n")
        write("default/layout.toml", "columns = 6\n")
        write("nord/style.toml", "version = 2\nbackground = \"2-fjord.png\"\nlock-wallpaper = \"background\"\n")
        assertFalse(folders.hasOwn("nord"))
        assertEquals(File(presets, "default"), folders.source("nord"))
        val style = folders.load("nord")!!.style!!
        assertEquals(4.0, style["widgets.gaps-in"])
        assertEquals("2-fjord.png", style["background"])
        assertEquals("background", style["lock-wallpaper"])
        write("bare/colors.toml", "background = \"#000000\"\n")
        val bare = folders.load("bare")!!.style!!
        assertFalse("background" in bare || "lock-wallpaper" in bare)
        write("nord/style.toml", "version = 2\nbackground = \"2-fjord.png\"\nlock-wallpaper = \"wallpaper-aurora.owl\"\n")
        assertTrue(folders.hasOwn("nord"))
        write("plain/style.toml", "version = 2\n")
        assertTrue(folders.hasOwn("plain"))
    }

    @Test fun savingAPresetThatMatchesTheDefaultWritesOnlyItsPictures() {
        write("default/style.toml", "version = 2\nwidgets.gaps-in = 4\nbackground = \"1-liftoff.webp\"\n")
        write("default/layout.toml", "columns = 6\n")
        write("nord/colors.toml", "background = \"#2e3440\"\n")
        val live = Setup(style("widgets.gaps-in" to 4.0, "background" to "2-fjord.png"), "columns = 6\n", stockWidgets())
        assertTrue(folders.save("nord", live, noDefaults))
        assertEquals(mapOf<String, Any>("version" to 2.0, "background" to "2-fjord.png"), styleOf("nord/style.toml"))
        assertFalse(folders.hasOwn("nord"))
        assertFalse(folders.save("nord", live, noDefaults))
        assertTrue(folders.save("nord", Setup(style("widgets.gaps-in" to 4.0), "columns = 6\n", stockWidgets()), noDefaults))
        assertFalse(File(presets, "nord/style.toml").exists())
        assertTrue(folders.save("nord", Setup(style("widgets.gaps-in" to 4.0, "background" to "1-liftoff.webp"), "columns = 6\n", stockWidgets()), noDefaults))
        assertEquals("1-liftoff.webp", styleOf("nord/style.toml")["background"])
        assertNull(read("nord/layout.toml"))
        assertFalse(folders.hasOwn("nord"))
        assertTrue(folders.save("nord", Setup(style("widgets.gaps-in" to 5.0, "background" to "2-fjord.png"), "columns = 6\n", stockWidgets()), noDefaults))
        assertTrue(folders.hasOwn("nord"))
        assertEquals(5.0, styleOf("nord/style.toml")["widgets.gaps-in"])
        assertEquals("2-fjord.png", styleOf("nord/style.toml")["background"])
    }

    @Test fun resetKeepsThePresetsPictures() {
        write("default/style.toml", "version = 2\nwidgets.gaps-in = 4\nbackground = \"1-liftoff.webp\"\n")
        write("default/layout.toml", "columns = 6\n")
        write("nord/style.toml", "version = 2\nwidgets.gaps-in = 3\nbackground = \"omarchy.webp\"\nlock-wallpaper = \"background\"\n")
        write("nord/layout.toml", "columns = 5\n")
        val live = Setup(style("widgets.gaps-in" to 3.0, "background" to "omarchy.webp", "lock-wallpaper" to "background"), "columns = 5\n", stockWidgets())
        val old = folders.reset("nord", live, noDefaults, "20261215-120000")!!
        assertEquals(3.0, Toml.parse(File(old, "style.toml").readText())["widgets.gaps-in"])
        assertEquals(mapOf<String, Any>("version" to 2.0, "background" to "omarchy.webp", "lock-wallpaper" to "background"), styleOf("nord/style.toml"))
        assertNull(read("nord/layout.toml"))
        assertFalse(folders.hasOwn("nord"))
        val shown = folders.load("nord")!!
        assertEquals(4.0, shown.style!!["widgets.gaps-in"])
        assertEquals("omarchy.webp", shown.style!!["background"])
        val after = Setup(style("widgets.gaps-in" to 4.0, "background" to "omarchy.webp", "lock-wallpaper" to "background"), "columns = 6\n", stockWidgets())
        assertFalse(folders.save("nord", after, noDefaults))
        assertFalse(folders.hasOwn("nord"))
    }

    @Test fun makeDefaultLeavesEachPresetsPicturesWithIt() {
        write("default/style.toml", "version = 2\nwidgets.gaps-in = 4\nbackground = \"1-liftoff.webp\"\n")
        write("default/layout.toml", "columns = 6\n")
        write("nord/style.toml", "version = 2\nwidgets.gaps-in = 3\nbackground = \"2-fjord.png\"\n")
        val live = Setup(style("widgets.gaps-in" to 3.0, "background" to "2-fjord.png"), "columns = 6\n", stockWidgets())
        assertTrue(folders.makeDefault("nord", live, noDefaults, "20261215-120000") != null)
        val default = styleOf("default/style.toml")
        assertEquals(3.0, default["widgets.gaps-in"])
        assertEquals("1-liftoff.webp", default["background"])
        assertEquals(mapOf<String, Any>("version" to 2.0, "background" to "2-fjord.png"), styleOf("nord/style.toml"))
        assertFalse(folders.hasOwn("nord"))
        assertEquals("2-fjord.png", folders.load("nord")!!.style!!["background"])
        assertEquals(3.0, folders.load("nord")!!.style!!["widgets.gaps-in"])
        assertFalse(folders.save("nord", live, noDefaults))
    }
}
