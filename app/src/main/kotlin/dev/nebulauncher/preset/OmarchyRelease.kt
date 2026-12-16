package dev.nebulauncher.preset

import androidx.annotation.WorkerThread
import dev.nebulauncher.net.httpGet
import dev.nebulauncher.storage.LauncherData
import dev.nebulauncher.upgrade.writeAtomically
import java.io.File
import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

data class ReleaseFile(
    val path: String,
    val size: Long,
)

/** The list scripts/fetch-preset-colors.sh writes to assets/omarchy-files.txt. */
data class ReleaseFiles(
    val ref: String,
    val files: List<ReleaseFile>,
) {
    companion object {
        /** Lines of "size path" after one "ref <omarchy commit>"; "#" lines are comments. */
        fun parse(text: String): ReleaseFiles {
            var ref = ""
            val files = mutableListOf<ReleaseFile>()
            text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.forEach { line ->
                val (first, rest) = line.substringBefore(' ') to line.substringAfter(' ', "")
                if (first == "ref") ref = rest else files += ReleaseFile(rest, first.toLong())
            }
            return ReleaseFiles(ref, files)
        }
    }
}

/** Omarchy's repo, where Omarchy keeps it (~/.local/share/omarchy). */
class OmarchyRelease(
    val dir: File,
    private val fetch: (String) -> ByteArray = ::fetchRaw,
) {
    private val marker = File(dir, ".nebulauncher-ref")

    fun isCurrent() = runCatching { marker.readText().trim() }.getOrNull() == RELEASE

    @WorkerThread
    fun download(
        release: ReleaseFiles,
        onProgress: (Int) -> Unit,
    ) {
        val staging = File(dir.parentFile, ".omarchy.download")
        val stagingMarker = File(staging, marker.name)
        if (runCatching { stagingMarker.readText().trim() }.getOrNull() != release.ref) {
            LauncherData.deleteTree(staging)
            staging.mkdirs()
            stagingMarker.writeText(release.ref + "\n")
        }
        val root = staging.canonicalFile
        val have = AtomicLong()
        var reported = -1L
        val report = { bytes: Long ->
            synchronized(have) {
                val megabytes = have.addAndGet(bytes) shr 20
                if (megabytes != reported) {
                    reported = megabytes
                    onProgress(megabytes.toInt())
                }
            }
        }
        val pool = Executors.newFixedThreadPool(PARALLEL)
        try {
            release.files
                .map { file ->
                    val target = requireNotNull(root.inside(file.path)) { "bad path ${file.path}" }
                    pool.submit {
                        if (target.length() != file.size || !target.isFile) {
                            val bytes = fetch(file.path)
                            if (bytes.size.toLong() != file.size) throw IOException("${file.path}: ${bytes.size} bytes, expected ${file.size}")
                            writeAtomically(target, bytes)
                        }
                        report(file.size)
                    }
                }.forEach {
                    try {
                        it.get()
                    } catch (e: ExecutionException) {
                        throw e.cause ?: e
                    }
                }
        } finally {
            pool.shutdownNow()
        }
        LauncherData.deleteTree(dir)
        check(staging.renameTo(dir)) { "can't move Omarchy's files into place" }
    }

    companion object {
        /** Written by scripts/fetch-preset-colors.sh. */
        const val RELEASE_FILES = "omarchy-files.txt"

        /** The Omarchy commit its configs and templates come from. Changing it updates them on every install; rerun scripts/fetch-preset-colors.sh after, for [RELEASE_FILES]. */
        const val RELEASE = "1b37ae97a9c2f52ed8ad156182f6b6505175d10e"

        private const val PARALLEL = 4
    }
}

private fun fetchRaw(path: String): ByteArray = httpGet(rawUrl(path), connectTimeout = 15_000, readTimeout = 30_000)

internal fun rawUrl(path: String): String = "https://raw.githubusercontent.com/omacom/omarchy/${OmarchyRelease.RELEASE}/$path"

private fun File.inside(path: String): File? = File(this, path).takeIf { it.canonicalPath.startsWith(this.path + File.separator) }
