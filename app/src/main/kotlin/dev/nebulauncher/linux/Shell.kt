package dev.nebulauncher.linux

import androidx.annotation.StringRes
import dev.nebulauncher.R
import dev.nebulauncher.widgets.lang.shQuote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

fun shellQuote(s: String) = shQuote(s)

fun pacmanInstall(
    packages: Collection<String>,
    refresh: Boolean = false,
) = "pacman -Sy${if (refresh) "y" else ""}u --noconfirm --needed ${packages.joinToString(" ") { shellQuote(it) }} && $CLEAN_PACMAN_CACHE"

const val CLEAN_PACMAN_CACHE = "rm -rf /var/cache/pacman/pkg/*"

sealed interface JobState {
    data object Idle : JobState

    data class Working(
        @StringRes val action: Int,
        val log: List<String>,
    ) : JobState

    data class Failed(
        val log: List<String>,
    ) : JobState
}

class OutputTail(
    private val max: Int = 200,
) {
    private val lines = ArrayDeque<String>()

    private var dropped = 0

    private var frame: IntRange? = null

    private var inFrame = false

    private var redrawing = false

    fun add(raw: String): Boolean {
        val redraw = raw.endsWith('\r')
        val drawn = raw.trimEnd('\r').substringAfterLast('\r')
        val text = drawn.trim()
        if (text.isEmpty()) {
            if (!redraw) redrawing = false
            return false
        }
        if (redrawing) {
            lines.removeLastOrNull()
            frame = frame?.let { it.first..minOf(it.last, end - 1) }?.takeUnless { it.isEmpty() }
        }
        redrawing = redraw
        when {
            PROGRESS_BAR.containsMatchIn(text) -> {
                frame?.let { removeRange(it) }
                frame = end..end
                inFrame = true
            }
            inFrame && drawn.first().isWhitespace() -> frame = frame?.let { it.first..end }
            else -> inFrame = false
        }
        lines.addLast(text)
        while (lines.size > max) {
            lines.removeFirst()
            dropped++
        }
        return true
    }

    private val end get() = dropped + lines.size

    private fun removeRange(range: IntRange) {
        val from = (range.first - dropped).coerceAtLeast(0)
        val to = (range.last - dropped).coerceAtMost(lines.size - 1)
        for (i in to downTo from) lines.removeAt(i)
    }

    fun toList() = lines.toList()

    fun clear() {
        lines.clear()
        dropped = 0
        frame = null
        inFrame = false
        redrawing = false
    }

    override fun toString() = lines.joinToString("\n")

    private companion object {
        val PROGRESS_BAR = Regex("[░▒▓█▏▎▍▌▋▊▉━]{4,}")
    }
}

fun Proot.run(
    script: String,
    keepChildren: Boolean = false,
    onLine: (String) -> Unit = {},
): Int {
    val process = process(script, keepChildren).start()
    process.inputStream.bufferedReader().use { forEachOutputLine(it, onLine) }
    return process.waitFor()
}

internal fun forEachOutputLine(
    reader: java.io.Reader,
    onLine: (String) -> Unit,
) {
    val line = StringBuilder()
    while (true) {
        val c = reader.read()
        if (c < 0) break
        when (c.toChar()) {
            '\n' -> onLine(line.toString())
            '\r' -> onLine(line.append('\r').toString())
            else -> {
                line.append(c.toChar())
                continue
            }
        }
        line.clear()
    }
    if (line.isNotEmpty()) onLine(line.toString())
}

fun Proot.runJob(
    script: String,
    tail: OutputTail = OutputTail(),
    report: (List<String>) -> Unit = {},
): Pair<Boolean, OutputTail> {
    val ok =
        runCatching { run(script) { if (tail.add(it)) report(tail.toList()) } == 0 }
            .getOrElse {
                tail.add(it.message ?: it.toString())
                false
            }
    return ok to tail
}

suspend fun Proot.trackedJob(
    @StringRes action: Int,
    script: String,
    lock: Mutex? = null,
    publish: (JobState) -> Unit,
): Pair<Boolean, OutputTail> {
    if (lock != null) publish(JobState.Working(R.string.linux_job_waiting, emptyList()))
    val job: suspend () -> Pair<Boolean, OutputTail> = {
        withContext(Dispatchers.IO) {
            publish(JobState.Working(action, emptyList()))
            val first = runJob(script) { publish(JobState.Working(action, it)) }
            val result =
                if (!first.first && Mirrors.downloadFailed(first.second.toList()) && Mirrors.rotate(rootfs, first.second.toList())) {
                    runJob(script, first.second) { publish(JobState.Working(action, it)) }
                } else {
                    first
                }
            result.also { (ok, tail) ->
                publish(if (ok) JobState.Idle else JobState.Failed(tail.toList()))
            }
        }
    }
    return if (lock != null) lock.withLock { job() } else job()
}
