package dev.nebulauncher.linux

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.Writer
import java.util.UUID

data class ShellResult(
    val out: String,
    val err: String,
    val code: Int,
) {
    val timedOut get() = code == 124
}

class GuestShell(
    private val proot: Proot,
) {
    private val mutex = Mutex()
    private var process: Process? = null
    private var stdin: Writer? = null
    private var stdout: BufferedReader? = null
    private var counter = 0
    private val nonce = UUID.randomUUID().toString().replace("-", "")

    suspend fun run(
        command: String,
        timeoutSeconds: Int = 10,
        retry: Boolean = true,
    ): ShellResult =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                runCatching { exec(command, timeoutSeconds) }.getOrElse {
                    stop()
                    if (!retry) throw it
                    exec(command, timeoutSeconds)
                }
            }
        }

    private fun exec(
        command: String,
        timeoutSeconds: Int,
    ): ShellResult {
        ensureStarted()
        val marker = "__omarchy_done_${nonce}_${counter++}__"
        val quoted = shellQuote(command)
        stdin!!.apply {
            write(
                "timeout $timeoutSeconds bash -c $quoted </dev/null 2>\"\$__err\" | head -c $MAX_OUT; " +
                    "printf '\\n%s %d\\n' $marker \"\${PIPESTATUS[0]}\"; " +
                    "head -c 8192 \"\$__err\"; printf '\\n%s\\n' $marker\n",
            )
            flush()
        }
        val out = StringBuilder()
        var code: Int
        while (true) {
            val line = readLine()
            if (line.startsWith("$marker ")) {
                code = line.substringAfter(' ').toIntOrNull() ?: -1
                break
            }
            out.appendLine(line)
        }
        val err = StringBuilder()
        while (true) {
            val line = readLine()
            if (line == marker) break
            err.appendLine(line)
        }
        return ShellResult(out.toString().trimEnd(), err.toString().trim(), code)
    }

    private fun readLine() = stdout!!.readLine() ?: error("guest shell exited")

    private fun ensureStarted() {
        if (process?.isAlive == true) return
        val p = proot.process("exec bash --noprofile --norc").start()
        process = p
        stdin = p.outputStream.bufferedWriter()
        stdout = p.inputStream.bufferedReader()
        stdin!!.apply {
            write("__err=/tmp/.guest-shell-err-\$\$\n")
            flush()
        }
    }

    private fun stop() {
        process?.let(::killTree)
        process = null
    }
}

private const val MAX_OUT = 4 shl 20

class ShellPool(
    proot: Proot,
    size: Int,
) {
    private val idle = Channel<GuestShell>(size).apply { repeat(size) { trySend(GuestShell(proot)) } }

    suspend fun run(
        command: String,
        timeoutSeconds: Int = 10,
        retry: Boolean = true,
    ): ShellResult {
        val shell = idle.receive()
        try {
            return shell.run(command, timeoutSeconds, retry)
        } finally {
            idle.trySend(shell)
        }
    }
}
