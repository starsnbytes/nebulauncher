package dev.nebulauncher.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import dev.nebulauncher.R
import dev.nebulauncher.Runtime
import dev.nebulauncher.widgets.lang.OwlKind
import dev.nebulauncher.widgets.newOwlCommand
import dev.nebulauncher.ui.BracketAction
import dev.nebulauncher.ui.Mono
import dev.nebulauncher.ui.Palette
import dev.nebulauncher.ui.TextSize
import dev.nebulauncher.ui.frame
import dev.nebulauncher.ui.holdsKeys
import dev.nebulauncher.ui.settings.SettingsPage
import dev.nebulauncher.ui.settings.PresetStrip

@Composable
internal fun EditBar(content: @Composable () -> Unit) {
    Row(
        Modifier
            .frame(2.dp, Palette.accent, Palette.background)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
internal fun EditAction(
    label: String,
    color: androidx.compose.ui.graphics.Color = Palette.foreground,
    onClick: () -> Unit,
) {
    Box(Modifier.clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp)) {
        BasicText(label, style = Mono.copy(color = color, fontSize = TextSize.Body))
    }
}

@Composable
internal fun VoiceEditAction(onClick: () -> Unit) {
    val label = stringResource(R.string.home_edit_by_voice)
    Box(
        Modifier
            .clickable(onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = 8.dp, vertical = 8.dp),
    ) { VoiceIcon(Palette.foreground) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeMenu(
    runtime: Runtime,
    state: LauncherState,
) {
    if (!state.homeMenuOpen) return
    val engine = runtime.widgets
    val agent = runtime.agents.default
    val linux = linuxPhase(runtime) == LinuxPhase.Installed
    Menu(onDismiss = { state.homeMenuOpen = false }) {
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f).padding(start = 12.dp, end = 4.dp, top = 10.dp)) {
                BasicText(createWithLabel(agent?.name), style = Mono.copy(fontSize = TextSize.Item))
                FlowRow(Modifier.offset(x = (-8).dp)) {
                    val kinds: List<Triple<Int, String, (String) -> String>> =
                        listOf(
                            Triple(R.string.home_create_widget, "widget") { newOwlCommand(it, OwlKind.Widget) },
                            Triple(R.string.home_create_app, "app") { newOwlCommand(it, OwlKind.App) },
                            Triple(R.string.home_create_panel, "panel") { newOwlCommand(it, OwlKind.Panel) },
                            Triple(R.string.home_create_wallpaper, "wallpaper") { newOwlCommand(it, OwlKind.Wallpaper) },
                        )
                    for ((title, label, command) in kinds) {
                        BracketAction(stringResource(title), Palette.accent) {
                            state.homeMenuOpen = false
                            if (linux) state.withAgent(runtime, "New $label", command) else state.show(SettingsPage.Linux)
                        }
                    }
                }
            }
            SettingsButton(runtime) {
                state.homeMenuOpen = false
                state.show()
            }
        }
        Box(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            PresetStrip(runtime.presets, gutter = 20.dp)
        }
        MenuItem(stringResource(R.string.home_android_widget_add)) {
            state.homeMenuOpen = false
            state.onAddAndroidWidget()
        }
    }
}

@Composable
private fun Menu(
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Palette.overlay)
            .focusProperties { canFocus = false }
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(min = 240.dp, max = 360.dp)
                .frame(2.dp, Palette.accent, Palette.background, radius = 20.dp)
                .clickable(enabled = false) {}
                .holdsKeys()
                .padding(8.dp),
        ) { content() }
    }
}

@Composable
private fun MenuItem(
    label: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) { BasicText(label, style = Mono.copy(fontSize = TextSize.Item)) }
}
