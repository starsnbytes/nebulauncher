package dev.nebulauncher.upgrade

import android.util.Log
import java.io.File

class Provisioner(
    filesDir: File,
    manifest: String,
    private val sources: List<() -> List<Managed>>,
) {
    private val files = ManagedFiles(filesDir, File(filesDir, manifest))

    @Synchronized
    fun sync() {
        runCatching { files.sync(sources.flatMap { it() }) }.onFailure { Log.e("provision", "sync failed", it) }
    }

    @Synchronized
    fun forgetAll() = files.forgetAll()

    @Synchronized
    fun record(
        file: File,
        bytes: ByteArray,
    ) = files.record(file, bytes)
}
