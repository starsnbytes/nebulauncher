package dev.nebulauncher.linux

import android.system.Os
import android.system.OsConstants
import java.io.File

fun killTree(process: Process) {
    val root = pidOf(process)
    if (root != null && process.isAlive) {
        repeat(3) {
            val tree = descendants(root)
            if (tree.isEmpty()) return@repeat
            for (pid in tree) runCatching { Os.kill(pid, OsConstants.SIGKILL) }
        }
        runCatching { Os.kill(root, OsConstants.SIGKILL) }
    } else {
        // The proot died on its own (killed by Android, say) while its guest ran a command: that command's
        // processes went to init, out of the tree, and spin untraced until the phone restarts (#317).
        killUntracedGuests()
    }
    process.destroy()
}

private fun killUntracedGuests() {
    for (dir in File("/proc").listFiles().orEmpty()) {
        val pid = dir.name.toIntOrNull() ?: continue
        val exe = runCatching { Os.readlink(File(dir, "exe").path) }.getOrNull()
        val status = runCatching { File(dir, "status").readText() }.getOrNull()
        if (untracedGuest(exe, status)) runCatching { Os.kill(pid, OsConstants.SIGKILL) }
    }
}

internal fun untracedGuest(
    exe: String?,
    status: String?,
): Boolean {
    if (exe == null || status == null || !exe.endsWith("/libproot-loader.so")) return false
    val tracer = status.lineSequence().firstOrNull { it.startsWith("TracerPid:") }?.substringAfter(':')?.trim()
    return tracer == "0"
}

/** Android's Process says its pid only in its text, "Process[pid=1234, hasExited=false]". */
private fun pidOf(process: Process): Int? = Regex("""pid=(\d+)""").find(process.toString())?.groupValues?.get(1)?.toIntOrNull()

internal fun statFields(proc: File): List<String>? =
    runCatching { File(proc, "stat").readText() }.getOrNull()?.substringAfterLast(')')?.trim()?.split(' ')

private fun descendants(root: Int): List<Int> {
    val children = HashMap<Int, MutableList<Int>>()
    for (dir in File("/proc").listFiles().orEmpty()) {
        val pid = dir.name.toIntOrNull() ?: continue
        val ppid = statFields(dir)?.getOrNull(1)?.toIntOrNull() ?: continue
        children.getOrPut(ppid) { ArrayList() }.add(pid)
    }
    val out = ArrayList<Int>()
    val queue = ArrayDeque(listOf(root))
    while (queue.isNotEmpty()) {
        for (c in children[queue.removeFirst()].orEmpty()) {
            out.add(c)
            queue.add(c)
        }
    }
    return out
}
