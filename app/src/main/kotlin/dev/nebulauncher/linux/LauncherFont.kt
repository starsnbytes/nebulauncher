package dev.nebulauncher.linux

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Resources
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontStyle
import android.util.Log
import androidx.annotation.MainThread
import androidx.compose.ui.text.font.FontFamily
import dev.nebulauncher.R
import dev.nebulauncher.preset.Style
import dev.nebulauncher.preset.StyleStore
import dev.nebulauncher.upgrade.Managed
import dev.nebulauncher.upgrade.Policy
import dev.nebulauncher.ui.LauncherStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

@MainThread
class LauncherFont(
    private val proot: Proot,
    private val style: StyleStore,
    private val resources: Resources,
) {
    private val cache = File(proot.filesDir, "launcher-font")

    private val system: FontFamily by lazy {
        SYSTEM_MONO.takeIf { File(it).isFile }?.let { withSymbols(listOf(Face(400, false, it)), guestPaths = false) } ?: FontFamily.Monospace
    }

    private val symbols by lazy { listOf(single(R.font.noto_symbols), single(R.font.nerd_symbols)) }

    private var shown: List<Face>? = null

    fun restore() {
        val family = style.style[Style.FONT]
        show(if (family == Style.SYSTEM_FONT) null else cached(family), null)
    }

    suspend fun apply() {
        val family = style.style[Style.FONT]
        if (family == Style.SYSTEM_FONT) return show(null, null)
        val faces = withContext(Dispatchers.IO) { cached(family) ?: find(family).also { save(family, it) } }
        if (faces == shown) return
        val font = withContext(Dispatchers.IO) { load(faces) }
        if (style.style[Style.FONT] == family) show(faces, font)
    }

    private fun show(
        faces: List<Face>?,
        font: FontFamily?,
    ) {
        val built = font ?: faces?.let(::load)
        LauncherStyle.font = built ?: system
        shown = faces.takeIf { built != null }
    }

    fun forget() {
        show(null, null)
        cache.delete()
        loaded.clear()
    }

    private val loaded = HashMap<String, FontFamily?>()

    suspend fun family(name: String): FontFamily? {
        if (name in loaded) return loaded[name]
        return withContext(Dispatchers.IO) { load(cached(name) ?: find(name)) }.also { loaded[name] = it }
    }

    private fun find(family: String): List<Face> {
        val faces = mutableListOf<Face>()
        runCatching { proot.run("fc-list -f '%{weight}\\t%{slant}\\t%{file}\\n' " + shellQuote(":spacing=100:family=" + escape(family))) { line -> parse(line)?.let(faces::addAll) } }
            .onFailure { Log.w(TAG, "can't list $family's files", it) }
        return faces.distinctBy { it.weight to it.italic }
    }

    private fun cached(family: String): List<Face>? {
        val lines = runCatching { cache.readLines() }.getOrNull() ?: return null
        if (lines.firstOrNull() != family) return null
        val faces = lines.drop(1).mapNotNull(Face::decode)
        return faces.takeIf { it.isNotEmpty() && it.all { face -> proot.guestFile(face.path)?.isFile == true } }
    }

    private fun save(
        family: String,
        faces: List<Face>,
    ) {
        runCatching { cache.writeText((listOf(family) + faces.map(Face::encode)).joinToString("\n", postfix = "\n")) }
            .onFailure { Log.w(TAG, "can't remember the font", it) }
    }

    private fun load(faces: List<Face>): FontFamily? = withSymbols(faces, guestPaths = true)

    private fun withSymbols(
        faces: List<Face>,
        guestPaths: Boolean,
    ): FontFamily? {
        val fonts =
            faces.mapNotNull { face ->
                val file = (if (guestPaths) proot.guestFile(face.path) else File(face.path)) ?: return@mapNotNull null
                runCatching {
                    Font.Builder(file)
                        .setWeight(face.weight)
                        .setSlant(if (face.italic) FontStyle.FONT_SLANT_ITALIC else FontStyle.FONT_SLANT_UPRIGHT)
                        .setFontVariationSettings("'wght' ${face.weight}")
                        .build()
                }.getOrNull()
            }
        if (fonts.isEmpty()) return null
        return runCatching {
            val family = android.graphics.fonts.FontFamily.Builder(fonts.first()).apply { fonts.drop(1).forEach(::addFont) }.build()
            val typeface =
                Typeface.CustomFallbackBuilder(family)
                    .apply { symbols.forEach(::addCustomFallback) }
                    .setSystemFallback("monospace")
                    .build()
            FontFamily(androidx.compose.ui.text.font.Typeface(typeface))
        }.onFailure { Log.w(TAG, "can't build the font", it) }.getOrNull()
    }

    private fun single(font: Int) = android.graphics.fonts.FontFamily.Builder(Font.Builder(resources, font).build()).build()

    data class Face(
        val weight: Int,
        val italic: Boolean,
        val path: String,
    ) {
        fun encode() = "$weight\t$italic\t$path"

        companion object {
            fun decode(line: String): Face? {
                val (weight, italic, path) = line.split('\t', limit = 3).takeIf { it.size == 3 } ?: return null
                return Face(weight.toIntOrNull() ?: return null, italic.toBooleanStrict(), path)
            }
        }
    }

    companion object {
        private const val TAG = "launcher-font"

        private const val SYSTEM_MONO = "/system/fonts/DroidSansMono.ttf"

        private val WEIGHTS = listOf(0 to 100, 40 to 200, 50 to 300, 80 to 400, 100 to 500, 180 to 600, 200 to 700, 205 to 800, 210 to 900)

        /** Android reads TrueType and OpenType files; fontconfig also lists bitmap fonts. */
        private val READABLE = Regex("\\.(ttf|otf|ttc)$", RegexOption.IGNORE_CASE)

        fun parse(line: String): List<Face>? {
            val (weight, slant, path) = line.split('\t', limit = 3).takeIf { it.size == 3 } ?: return null
            if (!READABLE.containsMatchIn(path)) return null
            val italic = (range(slant)?.first ?: return null) > 0
            val (low, high) = range(weight) ?: return null
            val weights =
                if (low == high) {
                    listOf(WEIGHTS.minBy { abs(it.first - low) }.second)
                } else {
                    WEIGHTS.filter { it.first in low..high }.map { it.second }
                }
            return weights.map { Face(it, italic, path) }
        }

        private fun range(value: String): Pair<Int, Int>? {
            val numbers = value.trim('[', ']', ' ').split(' ').map { it.toDoubleOrNull()?.toInt() ?: return null }
            return numbers.firstOrNull()?.let { it to numbers.last() }
        }

        fun escape(family: String) = family.replace(Regex("[\\\\:,\\-]")) { "\\" + it.value }
    }
}

@SuppressLint("ResourceType")
fun guestSymbolFont(
    context: Context,
    rootfs: File,
) = listOf(
    Managed(File(rootfs, "usr/local/share/fonts/nebulauncher/noto-symbols.ttf"), Policy.Owned) {
        context.resources.openRawResource(R.font.noto_symbols).use { it.readBytes() }
    },
)
