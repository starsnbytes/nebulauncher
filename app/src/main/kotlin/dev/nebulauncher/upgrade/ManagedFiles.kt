package dev.nebulauncher.upgrade

import android.content.Context
import android.util.Log
import dev.nebulauncher.system.readUpTo
import dev.nebulauncher.widgets.lang.sha256Hex
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions

enum class Policy {
    Owned,

    Seeded,
}

class Managed(
    val file: File,
    val policy: Policy,
    val executable: Boolean = false,
    val content: () -> ByteArray,
) {
    companion object {
        fun text(
            file: File,
            policy: Policy,
            executable: Boolean = false,
            content: () -> String,
        ) = Managed(file, policy, executable) { content().toByteArray() }

        fun asset(
            context: Context,
            path: String,
            file: File,
            policy: Policy,
            executable: Boolean = false,
        ) = Managed(file, policy, executable) { context.assets.open(path).use { it.readBytes() } }
    }
}

class ManagedFiles(
    private val base: File,
    private val manifest: File,
) {
    private fun reachedWithoutLinks(file: File) = file.reachedWithoutLinks(base)

    fun sync(desired: List<Managed>) {
        val recorded = load()
        val next = HashMap<String, String>()
        var failed = false
        for (m in desired) {
            val key = m.file.relativeTo(base).path
            val before = recorded[key]
            if (!reachedWithoutLinks(m.file)) {
                Log.w("managed", "left ${m.file} alone: a folder on its way is a link")
                before?.let { next[key] = it }
                continue
            }
            val current = hash(m.file)
            val write =
                when (m.policy) {
                    Policy.Owned -> true
                    Policy.Seeded -> if (current == null) before == null else current == before
                }
            if (!write) {
                before?.let { next[key] = it }
                continue
            }
            try {
                val bytes = m.content()
                val sha = sha256Hex(bytes)
                if (current != sha) writeAtomically(m.file, bytes, m.executable)
                next[key] = sha
            } catch (e: Exception) {
                Log.w("managed", "can't write ${m.file}", e)
                failed = true
                before?.let { next[key] = it }
            }
        }
        if (failed) return save(recorded + next)
        for ((key, sha) in recorded - next.keys) {
            val file = File(base, key)
            if (reachedWithoutLinks(file) && hash(file) == sha) file.delete()
        }
        if (next != recorded) save(next)
    }

    fun forgetAll() = manifest.delete()

    fun record(
        file: File,
        bytes: ByteArray,
    ) {
        val recorded = load()
        val key = file.relativeTo(base).path
        val sha = sha256Hex(bytes)
        if (recorded[key] != sha) save(recorded + (key to sha))
    }

    private fun load(): Map<String, String> {
        val json = Versioned.readFile(manifest, VERSION) ?: return emptyMap()
        return json.keys().asSequence().associateWith { json.getString(it) }
    }

    private fun save(files: Map<String, String>) =
        Versioned.writeFile(manifest, VERSION, JSONObject(files as Map<*, *>))

    private companion object {
        const val VERSION = 1

        const val NOT_A_FILE = "not a file"

        fun hash(file: File): String? {
            val path = file.toPath()
            if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return null
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return NOT_A_FILE
            return Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { sha256Hex(it.readBytes()) }
        }
    }
}

fun File.isLink() = Files.isSymbolicLink(toPath())

fun File.reachedWithoutLinks(base: File): Boolean {
    val top = base.absoluteFile
    var dir = absoluteFile.parentFile
    while (dir != null && dir != top) {
        if (dir.isLink()) return false
        dir = dir.parentFile
    }
    return dir != null
}

fun folderWithoutLink(folder: File): File {
    if (folder.isLink()) Files.delete(folder.toPath())
    folder.mkdirs()
    return folder
}

fun copyWithoutLinks(
    from: File,
    to: File,
) {
    if (from.isLink()) return
    if (from.isDirectory) {
        to.mkdirs()
        from.listFiles().orEmpty().forEach { copyWithoutLinks(it, File(to, it.name)) }
    } else if (from.isFile && !Files.exists(to.toPath(), LinkOption.NOFOLLOW_LINKS)) {
        Files.copy(from.toPath(), to.toPath(), LinkOption.NOFOLLOW_LINKS)
    }
}

fun readWithoutFollowing(
    file: File,
    limit: Int,
): ByteArray? {
    val path = file.toPath()
    if (file.parentFile?.isLink() == true || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return null
    val bytes = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { it.readUpTo(limit + 1) }
    if (bytes.size > limit) throw IOException("${file.name} is over $limit bytes")
    return bytes
}

fun writeAtomically(
    file: File,
    bytes: ByteArray,
    executable: Boolean = false,
) = writeAtomically(file, executable) { it.write(bytes) }

fun writeAtomically(
    file: File,
    executable: Boolean = false,
    content: (OutputStream) -> Unit,
) {
    check(file.parentFile?.isLink() != true) { "${file.parentFile} is a link" }
    file.parentFile?.mkdirs()
    val tmp = File(file.parentFile, ".${file.name}.tmp")
    Files.deleteIfExists(tmp.toPath())
    val mode = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString(if (executable) "rwxrwxrwx" else "rw-rw-rw-"))
    FileChannel.open(tmp.toPath(), setOf(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS), mode).use {
        content(Channels.newOutputStream(it))
        it.force(true)
    }
    if (!tmp.renameTo(file)) {
        tmp.delete()
        error("can't replace $file")
    }
}
