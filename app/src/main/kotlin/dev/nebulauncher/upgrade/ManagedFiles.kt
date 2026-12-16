package dev.nebulauncher.upgrade

import android.content.Context
import android.util.Log
import dev.nebulauncher.widgets.lang.sha256Hex
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions

enum class Policy {
    /** Launcher plumbing (shims, scripts): always rewritten to the current version. */
    Owned,

    /**
     * A default the user may edit or delete: updated only while it's unchanged
     * since we wrote it, never brought back once deleted. A file that was
     * already there before we first wrote it is the user's.
     */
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

/**
 * Keeps launcher-provided files in step with the installed APK. Every file
 * we write is recorded with its hash in a manifest, which tells an untouched
 * default (safe to update or remove) from one the user edited (left alone).
 * Files that drop out of the desired set are deleted if still untouched, so
 * nothing lingers from older versions.
 */
class ManagedFiles(
    /** Paths in the manifest are relative to this, so they survive a moved data dir. */
    private val base: File,
    private val manifest: File,
) {
    private val realBase by lazy { base.canonicalFile }

    private fun reachedWithoutLinks(file: File): Boolean {
        val dir = file.absoluteFile.parentFile ?: return false
        return dir.canonicalFile == File(realBase, dir.relativeTo(base.absoluteFile).path).normalize()
    }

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
                    // Missing but recorded: the user deleted it.
                    Policy.Seeded -> if (current == null) before == null else current == before
                }
            if (!write) {
                // Edited or deleted defaults keep what we last wrote on record, so they stay the user's, removal included.
                before?.let { next[key] = it }
                continue
            }
            try {
                val bytes = m.content()
                val sha = sha256Hex(bytes)
                if (current != sha) writeAtomically(m.file, bytes, m.executable)
                next[key] = sha
            } catch (e: Exception) {
                // Keeps the old record: the next sync tries again, and nothing counts as removed.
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

/**
 * Replaces [file] in one rename, so a process reading or exec'ing it (a
 * running guest) never sees it half written.
 */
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
    file.parentFile?.mkdirs()
    val tmp = File(file.parentFile, ".${file.name}.tmp")
    Files.deleteIfExists(tmp.toPath())
    val mode = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString(if (executable) "rwxrwxrwx" else "rw-rw-rw-"))
    // Synced before the rename: after a power cut the file is the old one or the new one, never empty.
    FileChannel.open(tmp.toPath(), setOf(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS), mode).use {
        content(Channels.newOutputStream(it))
        it.force(true)
    }
    if (!tmp.renameTo(file)) {
        tmp.delete()
        error("can't replace $file")
    }
}
