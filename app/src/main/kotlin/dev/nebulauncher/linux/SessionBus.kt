package dev.nebulauncher.linux

import android.os.SystemClock
import android.util.Log
import kotlin.concurrent.thread

private const val TAG = "session-bus"

private const val MAX_BACKOFF_MS = 60_000L

class SessionBus(
    private val proot: Proot,
) {
    private var running = false
    private val runLock = Object()
    private var started = false

    fun start() {
        synchronized(runLock) {
            running = true
            runLock.notify()
        }
        if (started) return
        started = true
        thread(name = "session-bus", isDaemon = true) { supervise() }
    }

    fun stop() = synchronized(runLock) { running = false }

    private fun supervise() {
        var backoff = 1000L
        while (true) {
            synchronized(runLock) { while (!running) runLock.wait() }
            val started = SystemClock.elapsedRealtime()
            val code =
                runCatching {
                    proot.run("exec dbus-daemon --session --address=$ADDRESS --nofork --nopidfile") { Log.i(TAG, "[dbus-daemon] $it") }
                }.getOrElse { -1 }
            if (SystemClock.elapsedRealtime() - started > MAX_BACKOFF_MS) backoff = 1000L
            Log.w(TAG, "dbus-daemon exited $code; restarting in ${backoff / 1000} s")
            Thread.sleep(backoff)
            backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
        }
    }

    companion object {
        const val ADDRESS = "unix:path=${Proot.GUEST_RUNTIME_DIR}/bus"
    }
}
