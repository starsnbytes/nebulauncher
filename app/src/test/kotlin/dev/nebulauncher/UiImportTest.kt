package dev.nebulauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UiImportTest {
    @Test
    fun onlyScreensUseUi() {
        val found =
            listOf("main", "foss", "play", "debug")
                .map { File("src/$it/kotlin/dev/nebulauncher") }
                .filter { it.isDirectory }
                .flatMap { base ->
                    base.walk().filter { it.isFile && it.extension == "kt" }.flatMap { file ->
                        val path = file.relativeTo(base).invariantSeparatorsPath
                        if (mayUseUi(path)) emptyList() else uiReferences(file.readText()).map { "$path: $it" }
                    }
                }
        assertTrue(MESSAGE + found.joinToString("\n"), found.isEmpty())
    }

    @Test
    fun findsImportsAndQualifiedNames() {
        val text =
            """
            package dev.nebulauncher.linux

            import dev.nebulauncher.ui.Mono
            import dev.nebulauncher.uikit.Other
            import dev.nebulauncher.ui.Palette

            val x = dev.nebulauncher.ui.home.Home
            """.trimIndent()
        assertEquals(listOf("dev.nebulauncher.ui.Mono", "dev.nebulauncher.ui.home.Home"), uiReferences(text))
    }

    @Test
    fun screensRootAndRenderMayUseUi() {
        assertEquals(
            listOf(true, true, true, true, false, false, false),
            listOf("ui/Theme.kt", "ui/home/Home.kt", "widgets/render/Render.kt", "MainActivity.kt", "linux/Proot.kt", "preset/StyleStore.kt", "widgets/WidgetEngine.kt").map(::mayUseUi),
        )
    }

    private fun mayUseUi(path: String) = '/' !in path || path.startsWith("ui/") || path.startsWith("widgets/render/")

    private val sharedUi = setOf("dev.nebulauncher.ui.LauncherStyle", "dev.nebulauncher.ui.Palette", "dev.nebulauncher.ui.settings.SettingsPage")

    private fun uiReferences(text: String) = Regex("""\bdev\.nebulauncher\.ui(?:\.\w+)+""").findAll(text).map { it.value }.distinct().filterNot { it in sharedUi }.toList()

    private companion object {
        const val MESSAGE =
            "Only ui/, widgets/render/ and the package root may use dev.nebulauncher.ui, except LauncherStyle, Palette and " +
                "SettingsPage shared across the fork's packages. Move what the code below needs out of ui: images and " +
                "icons to graphics/, files and MIME types to storage/, the app list to apps/, Android helpers to system/.\n"
    }
}
