package dev.nebulauncher.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.nebulauncher.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.nebulauncher.ui.BracketAction
import dev.nebulauncher.ui.DialogFrame
import dev.nebulauncher.ui.Mono
import dev.nebulauncher.ui.Palette
import dev.nebulauncher.ui.TextSize
import dev.nebulauncher.apps.initials

@Composable
internal fun PinShortcutDialog(
    label: String,
    from: String?,
    loadIcon: () -> ImageBitmap?,
    onAdd: () -> Unit,
    onDismiss: () -> Unit,
) {
    val icon by produceState<ImageBitmap?>(null) { value = withContext(Dispatchers.IO) { loadIcon() } }
    DialogFrame(onDismiss) {
        BasicText(stringResource(R.string.shared_pin_title), style = Mono.copy(fontSize = TextSize.Title))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            icon?.let { Image(it, label, Modifier.size(52.dp)) }
                ?: IconBadge(52.dp, Palette.background) {
                    BasicText(initials(label), style = Mono.copy(color = Palette.accent, fontSize = TextSize.Title))
                }
            Column {
                BasicText(label, style = Mono.copy(fontSize = TextSize.Large), maxLines = 2, overflow = TextOverflow.Ellipsis)
                from?.let { BasicText(stringResource(R.string.shared_pin_from, it), style = Mono.copy(color = Palette.muted), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            BracketAction(stringResource(R.string.shared_cancel), Palette.muted, onClick = onDismiss)
            BracketAction(stringResource(R.string.shared_add), Palette.accent, onClick = onAdd)
        }
    }
}
