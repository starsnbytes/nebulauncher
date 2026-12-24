package dev.nebulauncher.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.nebulauncher.system.PowerSaver
import kotlinx.coroutines.delay
import kotlin.math.hypot
import kotlin.math.roundToInt

@Composable
internal fun SkyEffects(
    motion: SkyMotion,
    spin: Float,
    active: Boolean,
) {
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose {
            resumed = false
            motion.pause()
        }
    }
    LaunchedEffect(resumed, active, spin) {
        if (!resumed || !active) {
            motion.pause()
            return@LaunchedEffect
        }
        try {
            while (true) {
                motion.advance(System.currentTimeMillis() / 1000.0, spin)
                delay(if (PowerSaver.on) 250L else 100L)
            }
        } finally {
            motion.pause()
        }
    }
}

@Composable
internal fun SkyLayer(
    image: ImageBitmap,
    motion: SkyMotion,
    modifier: Modifier = Modifier,
    highlights: ImageBitmap? = null,
) {
    Canvas(modifier) {
        val edge = minOf(image.width, image.height)
        val source = IntSize(edge, edge)
        val center = Offset(size.width * 0.5f, size.height * 0.5f)
        val side = hypot(size.width, size.height) * 1.55f
        val left = (size.width - side) * 0.5f
        val top = (size.height - side) * 0.5f
        withTransform({ rotate(motion.angle, center) }) {
            drawImage(
                image = image,
                srcOffset = IntOffset((image.width - edge) / 2, (image.height - edge) / 2),
                srcSize = source,
                dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                dstSize = IntSize(side.roundToInt(), side.roundToInt()),
                filterQuality = FilterQuality.Medium,
            )
            if (highlights != null) {
                val lit = minOf(highlights.width, highlights.height)
                drawImage(
                    image = highlights,
                    srcOffset = IntOffset((highlights.width - lit) / 2, (highlights.height - lit) / 2),
                    srcSize = IntSize(lit, lit),
                    dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                    dstSize = IntSize(side.roundToInt(), side.roundToInt()),
                    filterQuality = FilterQuality.Medium,
                    blendMode = BlendMode.Plus,
                )
            }
        }
    }
}
