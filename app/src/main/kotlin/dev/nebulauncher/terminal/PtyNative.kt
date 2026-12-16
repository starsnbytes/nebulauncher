package dev.nebulauncher.terminal

import android.util.Log

object TerminalLibrary {
    val available by lazy {
        try {
            System.loadLibrary("terminal")
            true
        } catch (e: UnsatisfiedLinkError) {
            Log.w("terminal", "no built-in terminal", e)
            false
        }
    }
}

object PtyNative {
    @JvmStatic external fun start(
        argv: Array<String>,
        env: Array<String>,
        cwd: String,
        rows: Int,
        cols: Int,
        leader: Boolean,
    ): IntArray?

    @JvmStatic external fun resize(
        fd: Int,
        rows: Int,
        cols: Int,
        width: Int,
        height: Int,
    )

    @JvmStatic external fun read(
        fd: Int,
        wake: Int,
        buf: ByteArray,
    ): Int

    @JvmStatic external fun write(
        fd: Int,
        wake: Int,
        buf: ByteArray,
        off: Int,
        len: Int,
    ): Boolean

    @JvmStatic external fun wakePipe(): IntArray?

    @JvmStatic external fun wake(fd: Int)

    @JvmStatic external fun close(fd: Int)

    @JvmStatic external fun waitFor(pid: Int): Int
}

object VtNative {
    @JvmStatic external fun create(
        cols: Int,
        rows: Int,
        cellWidth: Int,
        cellHeight: Int,
    ): Long

    @JvmStatic external fun free(h: Long)

    @JvmStatic external fun write(
        h: Long,
        buf: ByteArray,
        len: Int,
    ): Int

    @JvmStatic external fun replies(h: Long): ByteArray?

    @JvmStatic external fun resize(
        h: Long,
        cols: Int,
        rows: Int,
        cellWidth: Int,
        cellHeight: Int,
    )

    @JvmStatic external fun scroll(
        h: Long,
        delta: Int,
    )

    @JvmStatic external fun key(
        h: Long,
        key: Int,
        mods: Int,
        consumed: Int,
        text: String?,
        unshifted: Int,
    ): ByteArray?

    @JvmStatic external fun text(h: Long): ByteArray?

    @JvmStatic external fun cells(
        h: Long,
        codepoints: IntArray,
        fg: IntArray,
        bg: IntArray,
        flags: IntArray,
        more: IntArray,
        changed: BooleanArray,
        info: IntArray,
        all: Boolean,
        whileHeld: Boolean,
    ): Boolean

    @JvmStatic external fun colors(
        h: Long,
        fg: Int,
        bg: Int,
        cursor: Int,
        palette: IntArray?,
    )

    @JvmStatic external fun state(h: Long): Int

    @JvmStatic external fun scrollbar(h: Long): LongArray?

    @JvmStatic external fun scrollToBottom(h: Long)

    @JvmStatic external fun mouse(
        h: Long,
        action: Int,
        button: Int,
        mods: Int,
        x: Float,
        y: Float,
        width: Int,
        height: Int,
        cellWidth: Int,
        cellHeight: Int,
        padLeft: Int,
        padTop: Int,
        pressed: Boolean,
    ): ByteArray?

    @JvmStatic external fun focus(
        h: Long,
        gained: Boolean,
    ): ByteArray?

    @JvmStatic external fun paste(
        h: Long,
        text: ByteArray,
    ): ByteArray?

    @JvmStatic external fun link(
        h: Long,
        x: Int,
        y: Int,
    ): ByteArray?

    @JvmStatic external fun select(
        h: Long,
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        how: Int,
    ): Boolean

    @JvmStatic external fun clearSelection(h: Long)

    @JvmStatic external fun selection(h: Long): IntArray?

    @JvmStatic external fun selectedText(h: Long): ByteArray?

    @JvmStatic external fun events(h: Long): Array<String>?
}
