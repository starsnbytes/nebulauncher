package dev.nebulauncher.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import dev.nebulauncher.graphics.PixelIcons
import dev.nebulauncher.graphics.PixelPainter

@Composable
internal fun rememberPixelPainter(name: String): Painter {
    val context = LocalContext.current
    return remember(name) { PixelPainter(requireNotNull(PixelIcons.named(context, name)) { "pixel-icons.txt has no $name" }) }
}
