package dev.nebulauncher.ui.home

import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.nebulauncher.graphics.decodeImage
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow
import kotlin.math.roundToInt

internal const val HDR_HEADROOM = 2f
private const val HDR_EXTRA_NITS = 203.0
private const val HDR_THRESHOLD = 0.55f
private const val PQ_LEVELS = 256

private val SRGB_LINEAR =
    FloatArray(256) { i ->
        val v = i / 255f
        if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
    }

private fun pqCode(nits: Double): Float {
    val y = (nits / 10_000.0).coerceIn(0.0, 1.0).pow(0.1593017578125)
    return Math.pow((0.8359375 + 18.8515625 * y) / (1.0 + 18.6875 * y), 78.84375).toFloat()
}

private fun smooth(t: Double) = t * t * (3 - 2 * t)

private fun halfBits(value: Float): Short {
    val bits = java.lang.Float.floatToRawIntBits(value)
    val sign = (bits ushr 16) and 0x8000
    var exponent = ((bits ushr 23) and 0xFF) - 127 + 15
    val mantissa = bits and 0x7FFFFF
    if (exponent >= 31) return (sign or 0x7C00).toShort()
    if (exponent <= 0) {
        if (exponent < -10) return sign.toShort()
        val rounded = ((mantissa or 0x800000) ushr (1 - exponent)) + 0x1000
        return (sign or (rounded ushr 13)).toShort()
    }
    val rounded = mantissa + 0x1000
    if (rounded and 0x800000 != 0) {
        exponent += 1
        if (exponent >= 31) return (sign or 0x7C00).toShort()
        return (sign or (exponent shl 10)).toShort()
    }
    return (sign or (exponent shl 10) or (rounded ushr 13)).toShort()
}

@Composable
internal fun HdrWindow(active: Boolean) {
    val activity = LocalActivity.current ?: return
    val window = activity.window
    DisposableEffect(window, active) {
        if (!active) return@DisposableEffect onDispose {}
        val previousMode = window.colorMode
        val previousHeadroom = if (Build.VERSION.SDK_INT >= 35) window.desiredHdrHeadroom else 0f
        window.colorMode = ActivityInfo.COLOR_MODE_HDR
        if (Build.VERSION.SDK_INT >= 35) window.desiredHdrHeadroom = HDR_HEADROOM
        onDispose {
            window.colorMode = previousMode
            if (Build.VERSION.SDK_INT >= 35) window.desiredHdrHeadroom = previousHeadroom
        }
    }
}

internal fun hdrHighlights(file: File): ImageBitmap? {
    if (Build.VERSION.SDK_INT < 34) return null
    val source = decodeImage(file, maxSide = 2048, hardware = false) ?: return null
    return runCatching {
        try {
            val width = source.width
            val height = source.height
            val pixels = IntArray(width * height)
            source.getPixels(pixels, 0, width, 0, 0, width, height)
            val codes = ShortArray(PQ_LEVELS)
            for (i in 0 until PQ_LEVELS) {
                val t = i.toDouble() / (PQ_LEVELS - 1)
                codes[i] = halfBits(pqCode(HDR_EXTRA_NITS * smooth(t)))
            }
            val bytes = ByteBuffer.allocateDirect(width * height * 8).order(ByteOrder.nativeOrder())
            for (pixel in pixels) {
                val r = SRGB_LINEAR[(pixel shr 16) and 0xFF]
                val g = SRGB_LINEAR[(pixel shr 8) and 0xFF]
                val b = SRGB_LINEAR[pixel and 0xFF]
                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val level =
                    if (luma <= HDR_THRESHOLD) {
                        0
                    } else {
                        (((luma - HDR_THRESHOLD) / (1f - HDR_THRESHOLD)).coerceAtMost(1f) * (PQ_LEVELS - 1))
                            .roundToInt()
                    }
                val code = codes[level]
                bytes.putShort(code)
                bytes.putShort(code)
                bytes.putShort(code)
                bytes.putShort(0x3C00)
            }
            bytes.flip()
            val bitmap =
                Bitmap.createBitmap(
                    width,
                    height,
                    Bitmap.Config.RGBA_F16,
                    true,
                    ColorSpace.get(ColorSpace.Named.BT2020_PQ),
                )
            bitmap.copyPixelsFromBuffer(bytes)
            bitmap.asImageBitmap()
        } finally {
            source.recycle()
        }
    }.getOrNull()
}
