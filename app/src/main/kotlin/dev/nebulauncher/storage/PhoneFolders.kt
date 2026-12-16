package dev.nebulauncher.storage

import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import dev.nebulauncher.linux.deleteWithoutFollowing
import dev.nebulauncher.ui.files.mimeOf
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributeView
import java.nio.file.attribute.FileTime
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CancellationException

internal fun Intent.showingStorage(): Intent = putExtra("android.provider.extra.SHOW_ADVANCED", true).putExtra("android.content.extra.SHOW_ADVANCED", true)

/** Android's storage provider names a document "primary:Pictures/Trips". Linux has no path to a memory card. */
internal fun storagePathOf(
    authority: String?,
    id: String,
): String? = id.takeIf { authority == "com.android.externalstorage.documents" && it.startsWith("primary:") }?.removePrefix("primary:")?.trim('/')

internal fun copiesOut(file: File) = !Files.isSymbolicLink(file.toPath()) && (file.isDirectory || file.isFile)

internal fun freeFile(
    dir: File,
    name: String,
): File {
    fun taken(file: File) = Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)
    if (!taken(File(dir, name))) return File(dir, name)
    val stem = name.substringBeforeLast('.').takeIf { '.' in name && !name.startsWith('.') } ?: name
    val ext = if (stem == name) "" else "." + name.substringAfterLast('.')
    return generateSequence(2) { it + 1 }.map { File(dir, "$stem ($it)$ext") }.first { !taken(it) }
}

internal fun saveWhole(
    dir: File,
    name: String,
    write: (OutputStream) -> Unit,
): File {
    val temp = File(dir, ".copy-${UUID.randomUUID()}.part")
    try {
        FileChannel.open(temp.toPath(), setOf(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)).use {
            write(Channels.newOutputStream(it))
        }
        val dest = freeFile(dir, name)
        Files.move(temp.toPath(), dest.toPath())
        return dest
    } catch (e: Throwable) {
        deleteWithoutFollowing(temp)
        throw e
    }
}

internal const val KEEP_FREE_BYTES = 256L shl 20
private const val SPACE_CHECK_BYTES = 8L shl 20

internal fun copyLeavingRoom(
    input: InputStream,
    out: OutputStream,
    free: () -> Long,
    stopped: () -> Boolean,
) {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var unchecked = SPACE_CHECK_BYTES
    while (true) {
        if (stopped()) throw CancellationException("copying stopped")
        if (unchecked >= SPACE_CHECK_BYTES) {
            if (free() < KEEP_FREE_BYTES) throw IOException("the phone is almost full")
            unchecked = 0
        }
        val read = input.read(buffer)
        if (read < 0) break
        out.write(buffer, 0, read)
        unchecked += read
    }
}

internal fun stampWithoutFollowing(
    file: File,
    modified: Long,
) {
    val time = FileTime.fromMillis(modified)
    Files.getFileAttributeView(file.toPath(), BasicFileAttributeView::class.java, LinkOption.NOFOLLOW_LINKS).setTimes(time, null, null)
}

internal fun clearForCopy(dest: File) {
    if (Files.isSymbolicLink(dest.toPath()) || (dest.exists() && !dest.isFile && !dest.isDirectory)) dest.delete()
}

internal fun requireUnmoved(
    dir: File,
    real: File,
) {
    if (dir.canonicalFile != real) throw IOException("${dir.name} was swapped for a link")
}

/**
 * Android keeps a folder picker's grant across restarts and updates until it's taken back here, or the app is
 * uninstalled. proot can't mount a content uri, so Linux reaches them through `nebulauncher`.
 *
 * The grants themselves are the list: nothing is saved.
 */
class PhoneFolders(
    private val context: Context,
) {
    class Folder(
        val name: String,
        val tree: Uri,
        val root: Doc,
        val storagePath: String?,
    )

    class Doc(
        val tree: Uri,
        val id: String,
        val name: String,
        val path: String,
        val isDir: Boolean,
        val size: Long,
        val modified: Long,
    ) {
        val uri: Uri get() = DocumentsContract.buildDocumentUriUsingTree(tree, id)
    }

    private val resolver get() = context.contentResolver

    var changes by mutableIntStateOf(0)
        private set

    @WorkerThread
    fun folders(): List<Folder> {
        val seen = HashMap<String, Int>()
        return resolver.persistedUriPermissions
            .filter { it.isReadPermission && it.isWritePermission && DocumentsContract.isTreeUri(it.uri) }
            .sortedBy { it.persistedTime }
            .mapNotNull { grant ->
                val tree = grant.uri
                val id = DocumentsContract.getTreeDocumentId(tree)
                val root = runCatching { doc(tree, id, "") }.getOrNull() ?: return@mapNotNull null
                val n = (seen[root.name] ?: 0) + 1
                seen[root.name] = n
                val name = if (n == 1) root.name else "${root.name} $n"
                Folder(name, tree, root.copyAs(name), storagePathOf(tree.authority, id))
            }
    }

    fun add(tree: Uri) {
        resolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        changes++
    }

    fun remove(folder: Folder) {
        runCatching { resolver.releasePersistableUriPermission(folder.tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        changes++
    }

    fun find(
        path: String,
        folders: List<Folder> = folders(),
    ): Doc? {
        val parts = path.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || ".." in parts) return null
        var doc = folders.firstOrNull { it.name == parts[0] }?.root ?: return null
        for (part in parts.drop(1)) doc = child(doc, part) ?: return null
        return doc
    }

    fun list(dir: Doc): List<Doc> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(dir.tree, dir.id)
        val docs = ArrayList<Doc>()
        query(uri)?.use { c -> while (c.moveToNext()) docs += c.doc(dir.tree, dir.path) }
        return docs.sortedWith(compareBy<Doc>({ !it.isDir }, { it.name.lowercase() }))
    }

    fun child(
        dir: Doc,
        name: String,
    ): Doc? = list(dir).firstOrNull { it.name == name }

    fun mkdir(
        dir: Doc,
        name: String,
    ): Doc = create(dir, name, Document.MIME_TYPE_DIR)

    fun createFile(
        dir: Doc,
        name: String,
    ): Doc = create(dir, name, mimeOf(name) ?: "application/octet-stream")

    private fun create(
        dir: Doc,
        name: String,
        mime: String,
    ): Doc {
        checkName(name)
        if (child(dir, name) != null) throw IOException("$name already exists")
        val uri = DocumentsContract.createDocument(resolver, dir.uri, mime, name) ?: throw IOException("cannot create $name")
        val doc = doc(dir.tree, DocumentsContract.getDocumentId(uri), dir.path)
        return if (doc.name != name && !doc.isDir) rename(doc, name) else doc
    }

    fun rename(
        doc: Doc,
        name: String,
    ): Doc {
        checkName(name)
        if (doc.name == name) return doc
        val parent = doc.path.substringBeforeLast('/')
        val uri = DocumentsContract.renameDocument(resolver, doc.uri, name) ?: doc.uri
        return doc(doc.tree, DocumentsContract.getDocumentId(uri), parent)
    }

    fun delete(doc: Doc) {
        if (!DocumentsContract.deleteDocument(resolver, doc.uri)) throw IOException("cannot delete ${doc.name}")
    }

    fun copyIn(
        doc: Doc,
        dest: File,
    ) {
        val dir = dest.absoluteFile.parentFile ?: throw IOException("cannot copy over /")
        copyIn(doc, dir, dest.name, dir.canonicalFile)
    }

    private fun copyIn(
        doc: Doc,
        dir: File,
        name: String,
        realDir: File,
    ) {
        requireUnmoved(dir, realDir)
        val dest = File(dir, name)
        clearForCopy(dest)
        if (doc.isDir) {
            if (!dest.isDirectory && !dest.mkdir()) throw IOException("cannot create $name")
            for (c in list(doc)) if (c.name.isNotBlank() && '/' !in c.name && c.name != "." && c.name != "..") copyIn(c, dest, c.name, File(realDir, name))
        } else {
            (resolver.openInputStream(doc.uri) ?: throw FileNotFoundException(doc.path)).use { input ->
                Files.newOutputStream(dest.toPath(), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS).use {
                    copyLeavingRoom(input, it, dir::getUsableSpace) { false }
                }
            }
            if (doc.modified > 0) stampWithoutFollowing(dest, doc.modified)
        }
    }

    fun copyOut(
        src: File,
        dir: Doc,
        name: String = src.name,
    ): Doc {
        checkName(name)
        if (!src.isDirectory && !src.isFile) throw IOException("${src.name} isn't a file or folder")
        val there = child(dir, name)
        if (src.isDirectory) {
            if (there != null && !there.isDir) throw IOException("${there.path} is a file")
            val folder = there ?: mkdir(dir, name)
            for (c in src.listFiles().orEmpty()) if (copiesOut(c)) copyOut(c, folder)
            return folder
        }
        if (there?.isDir == true) throw IOException("${there.path} is a folder")
        val doc = there ?: createFile(dir, name)
        src.inputStream().use { input ->
            (resolver.openOutputStream(doc.uri, "wt") ?: throw FileNotFoundException(doc.path)).use { input.copyTo(it) }
        }
        return doc
    }

    fun copyIn(
        uri: Uri,
        dir: File,
        stopped: () -> Boolean = { false },
    ): File {
        val name = nameOf(uri)
        return saveWhole(dir, name) { out ->
            (resolver.openInputStream(uri) ?: throw FileNotFoundException(name)).use { input ->
                copyLeavingRoom(input, out, dir::getUsableSpace, stopped)
            }
        }
    }

    fun writeShared(
        text: CharSequence,
        dir: File,
    ): File {
        val moment = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return saveWhole(dir, "shared-$moment.txt") { it.write(text.toString().toByteArray()) }
    }

    private fun nameOf(uri: Uri): String =
        query(uri, arrayOf(Document.COLUMN_DISPLAY_NAME))?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            ?.substringAfterLast('/')?.takeIf { it.isNotBlank() && it != "." && it != ".." } ?: "file"

    private fun doc(
        tree: Uri,
        id: String,
        parent: String,
    ): Doc = query(DocumentsContract.buildDocumentUriUsingTree(tree, id))?.use { c -> if (c.moveToFirst()) c.doc(tree, parent) else null } ?: throw FileNotFoundException(id)

    private fun query(
        uri: Uri,
        columns: Array<String> = COLUMNS,
    ): Cursor? = resolver.query(uri, columns, null, null, null)

    private fun Cursor.doc(
        tree: Uri,
        parent: String,
    ): Doc {
        val name = getString(1).orEmpty()
        return Doc(
            tree = tree,
            id = getString(0),
            name = name,
            path = if (parent.isEmpty()) name else "$parent/$name",
            isDir = getString(2) == Document.MIME_TYPE_DIR,
            size = if (isNull(3) || getString(2) == Document.MIME_TYPE_DIR) 0 else getLong(3),
            modified = if (isNull(4)) 0 else getLong(4),
        )
    }

    private fun Doc.copyAs(name: String) = Doc(tree, id, name, name, isDir, size, modified)

    private companion object {
        val COLUMNS =
            arrayOf(
                Document.COLUMN_DOCUMENT_ID,
                Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_MIME_TYPE,
                Document.COLUMN_SIZE,
                Document.COLUMN_LAST_MODIFIED,
            )

        fun checkName(name: String) {
            if (name.isBlank() || '/' in name || name == "." || name == "..") throw IOException("invalid name")
        }
    }
}
