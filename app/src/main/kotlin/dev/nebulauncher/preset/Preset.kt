package dev.nebulauncher.preset

import androidx.annotation.WorkerThread
import dev.nebulauncher.storage.LauncherData
import java.io.File
import java.nio.file.Files

internal val IMAGE_EXTENSIONS = listOf("png", "jpg", "jpeg", "webp")

private val NUMBERED = Regex("^[0-9]+-")

private val PRESET_NAME = Regex("^[a-z0-9_][a-z0-9._+-]*$")

internal fun titleOf(name: String) = name.split('-').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }

internal fun File.isLink() = Files.isSymbolicLink(toPath())

class Preset(
    val name: String,
    val dir: File,
    private val fallback: File,
    val colors: Map<String, String>,
) {
    val title get() = titleOf(name)
    val isLight get() = colors["mode"] == "light"
    val isDefault get() = name == PresetDirs.DEFAULT

    val preview: File by lazy {
        dir
            .listFiles { f -> f.isPreview() && f.isFile && !f.isLink() }
            ?.minByOrNull { IMAGE_EXTENSIONS.indexOf(it.extension.lowercase()) }
            ?: backgrounds().firstOrNull()
            ?: File(dir, "preview.png")
    }

    fun backgrounds(): List<File> = images(File(dir, PresetDirs.BACKGROUNDS)).ifEmpty { images(File(fallback, PresetDirs.BACKGROUNDS)) }

    fun backgroundNamed(name: String): File? {
        val all = backgrounds()
        all.firstOrNull { it.name == name }?.let { return it }
        val rest = name.replaceFirst(NUMBERED, "").takeIf { it != name } ?: return null
        return all.singleOrNull { it.name.replaceFirst(NUMBERED, "") == rest }
    }

    fun backgroundFor(named: String?): File? = named?.let(::backgroundNamed) ?: backgrounds().firstOrNull()

    fun isOwnBackground(file: File) = file.parentFile == File(dir, PresetDirs.BACKGROUNDS)

    @WorkerThread
    fun guestFiles(): Map<String, File> {
        val files = LinkedHashMap<String, File>()
        for (f in dir.listFiles().orEmpty().sortedBy { it.name }) {
            if (!f.isFile || f.isLink() || f.extension == "png" || f.name.startsWith('.') || f.isPreview() || f.name in SetupFiles.FILES) continue
            files[f.name] = f
        }
        if (PresetDirs.COLORS !in files) File(fallback, PresetDirs.COLORS).takeIf { it.isFile && !it.isLink() }?.let { files[PresetDirs.COLORS] = it }
        return files
    }

    private fun File.isPreview() = nameWithoutExtension.equals("preview", ignoreCase = true) && extension.lowercase() in IMAGE_EXTENSIONS

    private fun images(dir: File): List<File> =
        dir
            .listFiles { f -> f.extension.lowercase() in IMAGE_EXTENSIONS && f.isFile && !f.isLink() }
            .orEmpty()
            .sortedBy { it.name }
}

class PresetDirs(
    val root: File,
) {
    val default get() = File(root, DEFAULT)

    fun dir(name: String) = File(root, name)

    @WorkerThread
    fun names(): List<String> {
        val names = root.listFiles { f -> f.isDirectory && !f.isLink() && isValidName(f.name) }.orEmpty().map { it.name }
        return names.filter { it == DEFAULT } + names.filter { it != DEFAULT }.sorted()
    }

    @WorkerThread
    fun scan(onError: (String, Throwable) -> Unit = { _, _ -> }): List<Preset> =
        names().mapNotNull { name -> runCatching { load(name) }.onFailure { onError(name, it) }.getOrNull() }

    @WorkerThread
    fun load(name: String): Preset? {
        if (!isValidName(name)) return null
        val dir = dir(name)
        if (!dir.isDirectory || dir.isLink()) return null
        val colors = colorsOf(dir) ?: colorsOf(default) ?: return null
        return Preset(name, dir, default, colors)
    }

    fun canCreate(name: String) = isValidName(name) && !dir(name).exists()

    @WorkerThread
    fun duplicate(
        from: String,
        to: String,
    ) {
        val source = dir(from)
        require(source.isDirectory && canCreate(to)) { "can't copy $from to $to" }
        val staging = File(root, ".copy-$to")
        LauncherData.deleteTree(staging)
        copyTree(source, staging)
        Files.move(staging.toPath(), dir(to).toPath())
    }

    @WorkerThread
    fun rename(
        from: String,
        to: String,
    ) {
        require(from != DEFAULT && dir(from).isDirectory && canCreate(to)) { "can't rename $from to $to" }
        Files.move(dir(from).toPath(), dir(to).toPath())
    }

    @WorkerThread
    fun remove(name: String) {
        require(name != DEFAULT && isValidName(name)) { "can't remove $name" }
        LauncherData.deleteTree(dir(name))
    }

    @WorkerThread
    fun ensureDefault(
        files: List<String>,
        open: (String) -> ByteArray,
    ) {
        val pictures = File(default, BACKGROUNDS)
        val hasPictures = pictures.listFiles { f -> f.extension.lowercase() in IMAGE_EXTENSIONS }.orEmpty().isNotEmpty()
        for (path in files) {
            val target = File(default, path)
            if (target.exists() || hasPictures && target.parentFile == pictures) continue
            target.parentFile?.mkdirs()
            target.writeBytes(open(path))
        }
    }

    companion object {
        const val DEFAULT = "default"
        const val COLORS = "colors.toml"
        const val BACKGROUNDS = "backgrounds"
        const val OLD = ".old"

        fun isValidName(name: String) = PRESET_NAME.matches(name)

        @WorkerThread
        fun colorsOf(dir: File): Map<String, String>? {
            val toml = File(dir, COLORS)
            if (toml.isFile && !toml.isLink()) return PresetColors.load(toml)
            val alacritty = File(dir, "alacritty.toml")
            if (alacritty.isFile && !alacritty.isLink()) return PresetColors.fromAlacritty(alacritty.readText())?.let(PresetColors::resolve)
            return null
        }

        @WorkerThread
        private fun copyTree(
            from: File,
            to: File,
        ) {
            to.mkdirs()
            for (f in from.listFiles().orEmpty()) {
                if (f.isLink()) continue
                val target = File(to, f.name)
                if (f.isDirectory) {
                    copyTree(f, target)
                } else if (f.isFile && !target.exists()) {
                    f.copyTo(target)
                }
            }
        }
    }
}
