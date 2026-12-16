package dev.nebulauncher.widgets.render

internal class FramePacer {
    private var due = UNSET

    fun restart() {
        due = UNSET
    }

    fun fires(
        now: Long,
        tick: Long,
    ): Boolean {
        val early = tick / 4
        if (due == UNSET || due - now > tick + early) due = onGrid(now, tick)
        if (now < due - early) return false
        due = if (now - due > tick) onGrid(now, tick) + tick else due + tick
        return true
    }

    fun idleNanos(
        now: Long,
        tick: Long,
    ): Long = if (due == UNSET) 0L else due - tick / 4 - now

    private companion object {
        const val UNSET = Long.MIN_VALUE
    }
}

internal fun onGrid(
    now: Long,
    tick: Long,
): Long = now - Math.floorMod(now, tick)
