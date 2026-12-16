package dev.nebulauncher.upgrade

import android.util.Log
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.nebulauncher.widgets.runtime.watchFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** Never writes over an edit it hasn't read, or over a file that didn't parse. */
@MainThread
class SyncedFile(
    val file: File,
    private val errorsFile: File,
    private val what: String,
    private val render: () -> String,
) {
    private val tag = file.name

    private var problems = emptyList<String>()
    private val reported = LinkedHashSet<String>()

    var errors by mutableStateOf(emptyList<String>())
        private set

    /** A write's change can arrive after the next write. */
    private val ours = ArrayDeque<String>()

    /**
     * The file's text as we last knew it, written or read, without its end. A save finding something
     * else there leaves it be: someone wrote it since, and the watch will read it.
     */
    @Volatile private var onDisk: String? = null

    @Volatile private var external = 0

    /** Whether the file parsed when last read. Until it does, nothing is saved over it: it holds the user's work. */
    var readable = true

    var onWritten: (String) -> Unit = {}

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val writing = Mutex()
    private var saving: Job? = null
    private var watching: Job? = null

    fun open(): String? {
        errors = runCatching { errorsFile.takeIf { it.isFile }?.readLines()?.filter { it.isNotBlank() } }.getOrNull().orEmpty()
        val text = runCatching { file.takeIf { it.isFile }?.readText() }.getOrNull() ?: return null
        synchronized(ours) { ours += text }
        onDisk = text.trimEnd()
        return text
    }

    /** Writes the file now, once: the watch started next mustn't take a missing file for one deleted. */
    fun create() {
        val written = render()
        runCatching {
            file.parentFile?.mkdirs()
            writeAtomically(file, written.toByteArray())
        }.onSuccess { onWritten(written) }
            .onFailure { Log.w(tag, "can't save $what", it) }
        synchronized(ours) { ours += written }
        onDisk = written.trimEnd()
        saveErrors()
    }

    fun start(changed: (String) -> Unit) {
        if (watching != null) return
        watching =
            scope.launch {
                watchFile(file).collect { text ->
                    // watchFile trims the end.
                    val mine =
                        synchronized(ours) {
                            val i = ours.indexOfFirst { it.trimEnd() == text }
                            repeat(i + 1) { ours.removeFirst() }
                            i >= 0
                        }
                    if (mine) return@collect
                    // The file is theirs now; a save waiting to go out, or already going, would overwrite it.
                    external++
                    saving?.cancel()
                    onDisk = text
                    reported.clear()
                    changed(text)
                }
            }
    }

    suspend fun settle() {
        if (watching == null) return
        withTimeoutOrNull(SETTLE_MS) {
            while (withContext(Dispatchers.IO) { runCatching { file.readText().trimEnd() }.getOrNull() } != onDisk) delay(SETTLE_POLL_MS)
        }
    }

    val exists get() = file.isFile

    private var pendingSince = 0

    fun save() {
        saving?.cancel()
        if (!readable) return
        val since = external
        pendingSince = since
        saving =
            scope.launch {
                delay(SAVE_DELAY_MS)
                store(since)
            }
    }

    suspend fun flush() {
        val pending = saving?.takeIf { it.isActive } ?: return
        pending.cancelAndJoin()
        if (readable) store(pendingSince)
    }

    private suspend fun store(since: Int) {
        val text = render()
        withContext(Dispatchers.IO + NonCancellable) {
            writing.withLock {
                val there = runCatching { file.takeIf { it.isFile }?.readText() ?: "" }.getOrNull()
                when (saveStep(text, there, onDisk, since != external)) {
                    SaveStep.LEAVE -> Unit
                    SaveStep.SAME -> {
                        onDisk = text.trimEnd()
                        onWritten(there!!)
                    }
                    SaveStep.WRITE -> write(text)
                }
            }
        }
    }

    suspend fun replace(text: String) {
        saving?.cancel()
        withContext(Dispatchers.IO + NonCancellable) {
            writing.withLock {
                val there = runCatching { file.takeIf { it.isFile }?.readText() }.getOrNull()
                if (there != null && there.trimEnd() == text.trimEnd()) {
                    onDisk = there.trimEnd()
                    onWritten(there)
                } else {
                    write(text)
                }
            }
        }
    }

    private fun write(text: String) {
        synchronized(ours) {
            ours += text
            while (ours.size > MAX_OURS) ours.removeFirst()
        }
        runCatching {
            file.parentFile?.mkdirs()
            writeAtomically(file, text.toByteArray())
        }.onSuccess {
            onDisk = text.trimEnd()
            onWritten(text)
        }.onFailure {
            synchronized(ours) { ours.remove(text) }
            Log.w(tag, "can't save $what", it)
        }
    }

    fun setProblems(all: List<String>) {
        problems = all
        saveErrors()
    }

    fun report(problem: String) {
        if (reported.add(problem)) saveErrors()
    }

    fun drop(stale: (String) -> Boolean) {
        problems = problems.filterNot(stale)
        reported.removeAll(stale)
        saveErrors()
    }

    private fun saveErrors() {
        val all = problems + reported
        if (all == errors) return
        errors = all
        scope.launch(Dispatchers.IO) {
            writing.withLock {
                runCatching { if (all.isEmpty()) errorsFile.delete() else writeAtomically(errorsFile, (all.joinToString("\n") + "\n").toByteArray()) }
                    .onFailure { Log.w(tag, "can't write the errors of $what", it) }
            }
        }
    }

    internal enum class SaveStep { LEAVE, SAME, WRITE }

    internal companion object {
        fun saveStep(
            text: String,
            there: String?,
            onDisk: String?,
            editedSince: Boolean,
        ): SaveStep {
            val now = there?.trimEnd()
            return when {
                editedSince || now != onDisk -> SaveStep.LEAVE
                now == text.trimEnd() -> SaveStep.SAME
                else -> SaveStep.WRITE
            }
        }

        private const val SAVE_DELAY_MS = 400L

        private const val SETTLE_MS = 3_000L

        private const val SETTLE_POLL_MS = 50L

        private const val MAX_OURS = 8
    }
}
