package dev.nebulauncher.ui.settings

import dev.nebulauncher.ui.LocalPanelScrollEnd
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.nebulauncher.apps.IconPack
import dev.nebulauncher.R
import dev.nebulauncher.Runtime
import dev.nebulauncher.linux.LauncherFont
import dev.nebulauncher.linux.LinuxState
import dev.nebulauncher.linux.TerminalFont
import dev.nebulauncher.linux.TerminalText
import dev.nebulauncher.terminal.TerminalLibrary
import dev.nebulauncher.preset.Preset
import dev.nebulauncher.preset.PresetDirs
import dev.nebulauncher.preset.PresetStore
import dev.nebulauncher.preset.ColorSpec
import dev.nebulauncher.preset.Setting
import dev.nebulauncher.preset.Style
import dev.nebulauncher.preset.StyleStore
import dev.nebulauncher.preset.Toml
import dev.nebulauncher.widgets.WidgetEngine
import dev.nebulauncher.widgets.editWidgetCommand
import java.io.File
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.nebulauncher.ui.ActionsRow
import dev.nebulauncher.ui.BelowAnchorStart
import dev.nebulauncher.ui.BracketAction
import dev.nebulauncher.ui.ChoicePopup
import dev.nebulauncher.ui.ConfirmDialog
import dev.nebulauncher.ui.Corners
import dev.nebulauncher.ui.EdgeGap
import dev.nebulauncher.ui.Glyph
import dev.nebulauncher.ui.HomeGap
import dev.nebulauncher.ui.LauncherStyle
import dev.nebulauncher.ui.LeftToRight
import dev.nebulauncher.ui.TextAlignEnd
import dev.nebulauncher.ui.Mono
import dev.nebulauncher.ui.OverlayPanel
import dev.nebulauncher.ui.Palette
import dev.nebulauncher.ui.PanelPadding
import dev.nebulauncher.ui.Symbol
import dev.nebulauncher.ui.TextDialog
import dev.nebulauncher.ui.TextSize
import dev.nebulauncher.ui.bleed
import dev.nebulauncher.graphics.decodeSampled
import dev.nebulauncher.ui.frame
import dev.nebulauncher.ui.hexColor
import dev.nebulauncher.ui.home.IconBadge
import dev.nebulauncher.ui.terminal.AsciiArt
import dev.nebulauncher.ui.terminal.SplashLoop
import dev.nebulauncher.ui.terminal.SplashThumbnail
import dev.nebulauncher.ui.home.TileLabel
import dev.nebulauncher.apps.familiarApps
import dev.nebulauncher.apps.icons
import dev.nebulauncher.apps.initials
import dev.nebulauncher.ui.home.showsLabel
import dev.nebulauncher.ui.home.tileFrame
import dev.nebulauncher.ui.home.tileIconSize
import dev.nebulauncher.ui.home.barProblem
import dev.nebulauncher.widgets.lang.OwlKind
import dev.nebulauncher.widgets.newOwlCommand
import dev.nebulauncher.ui.keyStepped
import dev.nebulauncher.ui.menuLongPresses
import dev.nebulauncher.ui.passesKeys
import dev.nebulauncher.ui.promptTile
import dev.nebulauncher.ui.tile

@Composable
fun StyleScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
    onAgent: (title: String, command: (bin: String) -> String) -> Unit,
) {
    val store = runtime.presets
    val scope = rememberCoroutineScope()
    val linux by runtime.bootstrap.state.collectAsState()
    OverlayPanel(stringResource(R.string.style_title), onDismiss, scrollsUnderBars = true) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(LocalPanelScrollEnd.current)) {
            PresetSection(store)
            store.current?.let { WallpaperSection(runtime, it, onAgent) }
            Heading(R.string.style_home_screen)
            val style = runtime.style
            Flag(R.string.style_icons, R.string.style_monochrome, R.string.style_colored, style, Style.MONOCHROME_ICONS)
            ChoiceOption(R.string.style_launcher_icons, listOf(R.string.style_icons_smooth to Style.SMOOTH_ICONS, R.string.style_icons_pixel to Style.PIXEL_ICONS), Style.ICON_STYLE, style)
            IconPackOption(style)
            Flag(R.string.style_home_apps, R.string.style_boxed, R.string.style_icon_only, style, Style.APP_TILES)
            Flag(R.string.style_recent_apps, R.string.style_shown, R.string.style_hidden, style, Style.RECENT_APPS)
            if (style.style[Style.RECENT_APPS]) BarFileOption(runtime, onAgent, STRIP_TEXTS)
            Flag(R.string.style_empty_page_left, R.string.style_shown, R.string.style_hidden, style, Style.EMPTY_PAGE_LEFT)
            Flag(R.string.style_empty_page_right, R.string.style_shown, R.string.style_hidden, style, Style.EMPTY_PAGE_RIGHT)
            Flag(R.string.style_parallax, R.string.style_on, R.string.style_off, style, Style.PARALLAX)
            ChoiceOption(R.string.style_page_turn, listOf(R.string.style_page_turn_flat to "flat", R.string.style_page_turn_curl to "curl"), Style.PAGE_TURN, style)
            Flag(R.string.style_app_animation, R.string.style_on, R.string.style_off, style, Style.APP_ANIMATION)
            CountOption(R.string.style_columns, Style.COLUMNS, style)
            Flag(R.string.style_pages, R.string.style_pages_one, R.string.style_pages_auto, style, Style.FORCE_SINGLE_PAGE)
            Flag(R.string.style_cover_screen, R.string.style_cover_upright, R.string.style_cover_turned, style, Style.COVER_SCREEN)
            Flag(R.string.style_unfolded, R.string.style_unfolded_own, R.string.style_unfolded_pages, style, Style.UNFOLDED_LAYOUT)
            if (style.style[Style.UNFOLDED_LAYOUT]) CountOption(R.string.style_unfolded_columns, Style.UNFOLDED_COLUMNS, style)
            NumberOption(R.string.style_corners, Corners.entries.map { it.label to it.scale.toDouble() }, Style.CORNER_SCALE, style)
            HomePreview(runtime)
            Heading(R.string.style_widgets)
            Stepper(R.string.style_gaps_in, style, Style.GAPS_IN)
            Stepper(R.string.style_gaps_out, style, Style.GAPS_OUT)
            Stepper(R.string.style_border_width, style, Style.TILE_BORDER_WIDTH)
            NumberSlider(R.string.style_opacity, style, Style.TILE_OPACITY)
            Flag(R.string.style_frosted_glass, R.string.style_on, R.string.style_off, style, Style.TILE_FROST)
            WidgetPreview()
            Heading(R.string.style_android_widgets)
            Flag(R.string.style_screens_frame, R.string.style_on, R.string.style_off, style, Style.ANDROID_WIDGET_FRAME)
            Flag(R.string.style_android_widget_colors, R.string.style_on, R.string.style_off, style, Style.ANDROID_WIDGET_COLORS)
            PromptBarSection(runtime, onAgent)
            Heading(R.string.style_screens)
            Flag(R.string.style_screens_frame, R.string.style_screens_wrap, R.string.style_screens_inset, style, Style.SCREEN_WRAP)
            if (!style.style[Style.SCREEN_WRAP]) Stepper(R.string.style_gaps_out, style, Style.SCREEN_GAPS_OUT)
            Stepper(R.string.style_border_width, style, Style.SCREEN_BORDER_WIDTH)
            Heading(R.string.style_keybar)
            BarFileOption(runtime, onAgent, KEYBAR_TEXTS)
            Stepper(R.string.style_gaps_out, style, Style.KEYBAR_GAPS_OUT)
            Stepper(R.string.style_border_width, style, Style.KEYBAR_BORDER_WIDTH)
            Heading(R.string.style_system_bars)
            Flag(R.string.style_status_bar, R.string.style_shown, R.string.style_hidden, style, Style.STATUS_BAR_SHOWN)
            Flag(R.string.style_bars_background, R.string.style_shown, R.string.style_hidden, style, Style.STATUS_BAR.framed, Style.NAVIGATION_BAR.framed)
            Stepper(R.string.style_border_width, style, Style.STATUS_BAR.borderWidth, Style.NAVIGATION_BAR.borderWidth)
            if (linux == LinuxState.Installed) {
                Heading(R.string.style_launcher_widgets)
                val fonts = listOf(Style.SYSTEM_FONT) + runtime.terminalFont.families
                val systemFont = stringResource(R.string.style_system_font)
                FontOption(fonts, style.style[Style.FONT], label = { if (it == Style.SYSTEM_FONT) systemFont else it }) { family ->
                    style.update { it.with(Style.FONT, family) }
                }
                TerminalSection(runtime.terminalFont, runtime.launcherFont, style, runtime.agents.default?.name)
                BasicText(
                    stringResource(R.string.style_more_settings, "~/${StyleStore.GUEST_DIR}/defaults.toml"),
                    Modifier.padding(top = 20.dp),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
            }
        }
    }
}

private class BarTexts(
    val file: Setting.WidgetFile,
    val stockFile: String,
    @StringRes val label: Int,
    @StringRes val removed: Int,
    @StringRes val stock: Int,
    @StringRes val edited: Int,
    @StringRes val backToStock: Int,
    @StringRes val gone: Int,
    @StringRes val restoreTitle: Int,
    @StringRes val restoreMessage: Int,
)

private val KEYBAR_TEXTS =
    BarTexts(
        Style.KEYBAR_FILE,
        WidgetEngine.STOCK_KEYBAR,
        R.string.style_keys,
        R.string.style_keybar_removed,
        R.string.style_keybar_stock,
        R.string.style_keybar_edited,
        R.string.style_keybar_back_to_stock,
        R.string.style_keybar_gone,
        R.string.style_keybar_restore_title,
        R.string.style_keybar_restore_message,
    )

private val STRIP_TEXTS =
    BarTexts(
        Style.STRIP_FILE,
        WidgetEngine.STOCK_STRIP,
        R.string.style_strip,
        R.string.style_strip_removed,
        R.string.style_strip_stock,
        R.string.style_strip_edited,
        R.string.style_strip_back_to_stock,
        R.string.style_strip_gone,
        R.string.style_strip_restore_title,
        R.string.style_strip_restore_message,
    )

@Composable
private fun BarFileOption(
    runtime: Runtime,
    onAgent: (title: String, command: (bin: String) -> String) -> Unit,
    texts: BarTexts,
) {
    val name = runtime.style.style[texts.file]
    val spec = runtime.widgets.specs.firstOrNull { it.file.name == name }
    val file = File(runtime.widgets.dir, name)
    val stockFile = File(runtime.widgets.dir, texts.stockFile)
    val stock = remember(spec) { spec != null && runCatching { spec.file.readBytes().contentEquals(stockFile.readBytes()) }.getOrDefault(false) }
    val scope = rememberCoroutineScope()
    var restoring by remember { mutableStateOf(false) }
    val actions = listOfNotNull(BarAction.Edit.takeIf { spec != null }, BarAction.Stock.takeIf { !stock })

    fun restore() {
        scope.launch(Dispatchers.IO) { runCatching { stockFile.copyTo(file, overwrite = true) } }
    }
    DropdownOption(
        stringResource(texts.label),
        value = {
            BasicText(
                stringResource(
                    when {
                        spec == null -> texts.removed
                        spec.program == null -> R.string.style_keybar_errors
                        stock -> texts.stock
                        else -> texts.edited
                    },
                ),
                style = Mono.copy(color = if (spec != null && spec.program == null) Palette.red else Palette.foreground),
            )
        },
    ) { close ->
        val labels = mapOf(BarAction.Edit to stringResource(R.string.style_keybar_edit), BarAction.Stock to stringResource(texts.backToStock))
        ChoicePopup(actions, null, BelowAnchorStart, onDismiss = close, onPick = { action ->
            when (action) {
                BarAction.Edit -> spec?.let { onAgent("Edit ${it.name}") { bin -> editWidgetCommand(bin, it) } }
                BarAction.Stock -> if (spec == null) restore() else restoring = true
            }
        }, label = { labels.getValue(it) })
    }
    OptionHint(if (spec == null) stringResource(texts.gone, file.name) else file.name)
    if (restoring) {
        ConfirmDialog(
            stringResource(texts.restoreTitle),
            stringResource(texts.restoreMessage, file.name),
            stringResource(R.string.style_replace),
            onDismiss = { restoring = false },
        ) {
            restoring = false
            restore()
        }
    }
}

private enum class BarAction {
    Edit,
    Stock,
}

private enum class PresetNaming { Duplicate, Rename }

@Composable
private fun PresetSection(store: PresetStore) {
    LaunchedEffect(store, store.loaded) { if (store.loaded) store.rescan() }
    val current = store.current
    var naming by remember { mutableStateOf<PresetNaming?>(null) }
    var removing by remember { mutableStateOf(false) }
    Heading(R.string.preset_heading)
    if (store.presets.isNotEmpty()) {
        LazyRow(
            Modifier.bleed(PanelPadding),
            state = rememberRowShowing(store.presets.indexOfFirst { it.name == current?.name }, current?.name),
            contentPadding = PaddingValues(horizontal = PanelPadding),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(store.presets, key = { it.name }) { preset ->
                PresetCard(preset, selected = preset.name == current?.name, Modifier.width(160.dp)) { store.switchTo(preset.name) }
            }
        }
    }
    if (current == null) return
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
        BracketAction(stringResource(R.string.preset_duplicate), Palette.accent) { naming = PresetNaming.Duplicate }
        if (!current.isDefault) {
            BracketAction(stringResource(R.string.preset_rename), Palette.accent) { naming = PresetNaming.Rename }
            BracketAction(stringResource(R.string.style_remove), Palette.red) { removing = true }
        }
    }
    val status = store.setups.status?.takeIf { it.preset == current.name }
    if (!current.isDefault && status != null) {
        if (status.own) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
                BracketAction(stringResource(R.string.preset_reset), Palette.accent) { store.resetPreset() }
                BracketAction(stringResource(R.string.preset_make_default), Palette.accent) { store.makePresetDefault() }
            }
        } else {
            BasicText(
                stringResource(R.string.preset_same_as_default),
                Modifier.fillMaxWidth().padding(top = 4.dp),
                style = Mono.copy(color = Palette.muted, textAlign = TextAlignEnd),
            )
        }
    }
    naming?.let { mode -> PresetNameDialog(store, current.name, mode) { naming = null } }
    if (removing) {
        ConfirmDialog(
            stringResource(R.string.style_remove_preset_title, current.name),
            stringResource(R.string.style_remove_deleted),
            stringResource(R.string.style_remove),
            onDismiss = { removing = false },
        ) {
            removing = false
            store.remove()
        }
    }
}

@Composable
private fun PresetNameDialog(
    store: PresetStore,
    current: String,
    mode: PresetNaming,
    onDone: () -> Unit,
) {
    var problem by remember { mutableStateOf<String?>(null) }
    val invalid = stringResource(R.string.preset_name_invalid)
    val taken = stringResource(R.string.preset_name_taken)
    TextDialog(
        stringResource(if (mode == PresetNaming.Duplicate) R.string.preset_duplicate_title else R.string.preset_rename_title, current),
        if (mode == PresetNaming.Duplicate) "$current-copy" else current,
        stringResource(if (mode == PresetNaming.Duplicate) R.string.preset_duplicate else R.string.preset_rename),
        hint = problem ?: stringResource(R.string.preset_name_hint),
        onDismiss = onDone,
    ) { name ->
        problem =
            when {
                !PresetDirs.isValidName(name) -> invalid
                !store.canCreate(name) -> taken
                else -> null
            }
        if (problem != null) return@TextDialog
        onDone()
        if (mode == PresetNaming.Duplicate) store.duplicate(name) else store.rename(name)
    }
}

@Composable
private fun TerminalSection(
    font: TerminalFont,
    launcherFont: LauncherFont,
    style: StyleStore,
    agent: String?,
) {
    LaunchedEffect(Unit) { font.refreshFamilies() }
    Heading(R.string.style_terminal)
    if (TerminalLibrary.available) {
        val foot = stringResource(R.string.style_terminal_foot)
        val own = stringResource(R.string.style_terminal_built_in)
        val selected = if (style.style[Style.TERMINAL_BUILT_IN]) own else foot
        DropdownOption(
            stringResource(R.string.style_terminal_opens_in),
            value = { BasicText(selected, Modifier.weight(1f, fill = false), style = Mono.copy(color = Palette.foreground), maxLines = 1) },
        ) { close ->
            ChoicePopup(listOf(foot, own), selected, BelowAnchorStart, onDismiss = close, onPick = { pick ->
                style.update { it.with(Style.TERMINAL_BUILT_IN, pick == own) }
            }, label = { it })
        }
        OptionHint(stringResource(R.string.style_terminal_built_in_hint), Modifier.padding(bottom = 4.dp))
        if (style.style[Style.TERMINAL_BUILT_IN]) SplashOption(style, agent ?: stringResource(R.string.prompt_agent))
    }
    FontOption(font.families, font.family) { family -> style.update { it.with(Style.TERMINAL_FONT, family) } }
    OptionHint(stringResource(R.string.style_terminal_hint), Modifier.padding(bottom = 4.dp))
    NumberOption(R.string.style_text, TerminalText.entries.map { it.label to it.em.toDouble() }, Style.TERMINAL_TEXT, style, unit = " dp")
    val metrics = LocalResources.current.displayMetrics
    val columns = font.columns(minOf(metrics.widthPixels, metrics.heightPixels))
    OptionHint(pluralStringResource(R.plurals.style_terminal_size, columns, TerminalFont.format(font.size).removeSuffix(".0"), columns), Modifier.padding(top = 2.dp))
    Flag(R.string.style_keyboard_suggestions, R.string.style_on, R.string.style_off, style, Style.TERMINAL_SUGGESTIONS)
    OptionHint(stringResource(R.string.style_keyboard_suggestions_hint), Modifier.padding(bottom = 4.dp))
    Flag(R.string.style_keyboard_button, R.string.style_shown, R.string.style_hidden, style, Style.KEYBOARD_BUTTON)
    OptionHint(stringResource(R.string.style_keyboard_button_hint), Modifier.padding(bottom = 4.dp))
    LeftToRight { TerminalPreview(font, launcherFont) }
}

@Composable
private fun SplashOption(
    style: StyleStore,
    agent: String,
) {
    val picked = style.style[Style.TERMINAL_SPLASH]
    var previewing by remember { mutableStateOf<AsciiArt.Kind?>(null) }
    BasicText(stringResource(R.string.style_terminal_splash), Modifier.padding(top = 8.dp, bottom = 6.dp), style = Mono.copy(color = Palette.muted))
    LazyRow(Modifier.bleed(PanelPadding), contentPadding = PaddingValues(horizontal = PanelPadding), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(AsciiArt.ALL, key = { it.name }) { kind ->
            val on = kind.name in picked
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                SplashThumbnail(
                    kind,
                    Modifier
                        .width(120.dp)
                        .aspectRatio(4f / 3f)
                        .graphicsLayer { alpha = if (on) 1f else 0.35f }
                        .frame(2.dp, if (on) Palette.accent else Palette.border, Palette.background, radius = 12.dp)
                        .clickable {
                            style.update { s ->
                                val now = s[Style.TERMINAL_SPLASH]
                                s.with(Style.TERMINAL_SPLASH, Style.TERMINAL_SPLASH.options.filter { (it in now) != (it == kind.name) })
                            }
                        },
                )
                BracketAction(stringResource(R.string.style_preview), Palette.accent) { previewing = kind }
            }
        }
    }
    previewing?.let { SplashFullScreen(it, agent) { previewing = null } }
}

@Composable
private fun SplashFullScreen(
    kind: AsciiArt.Kind,
    agent: String,
    close: () -> Unit,
) {
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Palette.background)
                .systemBarsPadding()
                .clickable(remember { MutableInteractionSource() }, null, onClick = close),
        ) {
            SplashLoop(agent, kind)
        }
    }
}

@Composable
private fun TerminalPreview(
    font: TerminalFont,
    launcherFont: LauncherFont,
) {
    val family by produceState<FontFamily?>(null, font.family) { value = launcherFont.family(font.family) }
    val density = LocalDensity.current
    val style =
        TextStyle(
            fontFamily = family ?: FontFamily.Monospace,
            fontSize = with(density) { font.emPx.toSp() },
            color = Palette.foreground,
            fontFeatureSettings = "liga 0, calt 0",
        )
    val measurer = rememberTextMeasurer()
    PreviewLabel()
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .frame(2.dp, Palette.border, Palette.background, radius = 12.dp)
            .padding(with(density) { font.padPx.toDp() }),
    ) {
        val cell = remember(style) { measurer.measure("0".repeat(100), style).size.width / 100f }
        val columns = (constraints.maxWidth / cell).toInt().coerceAtLeast(1)
        val palette = Palette.current
        BasicText(remember(columns, palette) { previewText(columns) }, style = style, softWrap = false)
    }
}

@Composable
private fun HomePreview(runtime: Runtime) {
    val columns = runtime.style.style[Style.COLUMNS]
    val apps = familiarApps(runtime, columns + 4)
    val mono = LauncherStyle.monochromeIcons
    val bare = LauncherStyle.bareAppIcons
    PreviewScreen {
        if (LauncherStyle.promptShown && LauncherStyle.promptOnTop) Box(Modifier.fillMaxWidth().height(32.dp).promptTile())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(HomeGap)) {
            for (i in 0 until columns) {
                val app = apps.getOrNull(i)
                PreviewApp(app?.label ?: stringResource(R.string.style_preview_app), app?.icons(runtime)?.let { if (mono) it.second else it.first }, Modifier.weight(1f).aspectRatio(1f))
            }
        }
        if (LauncherStyle.recentApps) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .then(if (bare) Modifier else Modifier.tile())
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (app in apps.drop(columns)) {
                    Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                        PreviewIcon(app.label, app.icons(runtime).let { if (mono) it.second else it.first }, 30.dp, strip = true)
                    }
                }
            }
        }
        if (LauncherStyle.promptShown && !LauncherStyle.promptOnTop) Box(Modifier.fillMaxWidth().height(32.dp).promptTile())
    }
}

@Composable
private fun PromptBarSection(
    runtime: Runtime,
    onAgent: (title: String, command: (bin: String) -> String) -> Unit,
) {
    val style = runtime.style
    Heading(R.string.style_prompt_bar)
    Flag(R.string.style_bar_on_home, R.string.style_shown, R.string.style_hidden, style, Style.BAR_SHOWN)
    Flag(R.string.style_bar_drawer, R.string.style_shown, R.string.style_hidden, style, Style.BAR_IN_DRAWER)
    ChoiceOption(R.string.style_bar_position, listOf(R.string.style_bar_bottom to "bottom", R.string.style_bar_top to "top"), Style.BAR_POSITION, style)
    BarContentsOption(runtime, onAgent)
    HintOption(style)
    Stepper(R.string.style_bar_height, style, Style.BAR_HEIGHT)
    Stepper(R.string.style_text_size, style, Style.BAR_TEXT_SIZE, unit = " sp")
    Flag(R.string.style_bar_agent, R.string.style_on, R.string.style_off, style, Style.BAR_AGENT)
    SliderRow(stringResource(R.string.style_opacity), style.style.resolved(Style.BAR_OPACITY), Style.BAR_OPACITY.follows.range, { v -> style.update { it.with(Style.BAR_OPACITY, v) } }) {
        style.update { it.with(Style.BAR_OPACITY, null) }
    }
    val frost = style.style.resolved(Style.BAR_FROST)
    StyleOption(
        R.string.style_frosted_glass,
        listOf(stringResource(R.string.style_on), stringResource(R.string.style_off)),
        if (frost) 0 else 1,
        reset = unsetter(style, Style.BAR_FROST),
    ) { i -> style.update { it.with(Style.BAR_FROST, i == 0) } }
    BorderColorOption(style, Style.BAR_BORDER)
    val width = Style.BAR_BORDER_WIDTH
    StepperRow(
        stringResource(R.string.style_border_width),
        style.style.resolved(width),
        width.follows.range,
        " dp",
        set = { v -> style.update { it.with(width, v.coerceIn(width.follows.range)) } },
        reset = unsetter(style, width),
    )
    val corners = style.style.resolved(Style.BAR_CORNERS)
    StyleOption(
        R.string.style_corners,
        Corners.entries.map { stringResource(it.label) },
        Corners.entries.indexOfFirst { it.scale.toDouble() == corners },
        Toml.format(corners),
        reset = unsetter(style, Style.BAR_CORNERS),
    ) { i -> style.update { it.with(Style.BAR_CORNERS, Corners.entries[i].scale.toDouble()) } }
    OptionHint(stringResource(R.string.style_bar_follows), Modifier.padding(bottom = 4.dp))
    PreviewScreen {
        Box(Modifier.fillMaxWidth().height(LauncherStyle.promptHeight).promptTile(), contentAlignment = Alignment.CenterStart) {
            val hint = LauncherStyle.promptHint
            BasicText(
                if (hint.isEmpty()) stringResource(R.string.prompt_hint_apps) else hint,
                Modifier.padding(horizontal = 12.dp),
                style = Mono.copy(color = Palette.muted, fontSize = LauncherStyle.promptTextSize),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun BarContentsOption(
    runtime: Runtime,
    onAgent: (title: String, command: (bin: String) -> String) -> Unit,
) {
    val style = runtime.style
    val name = style.style[Style.BAR_FILE]
    val files = (runtime.widgets.specs.filter { it.kind == OwlKind.Bar }.map { it.file.name } + listOfNotNull(name)).distinct().sorted()
    val builtIn = stringResource(R.string.style_bar_built_in)
    DropdownOption(
        stringResource(R.string.style_bar_contents),
        value = { BasicText(name ?: builtIn, Modifier.weight(1f, fill = false), style = Mono, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    ) { close ->
        ChoicePopup(listOf(null) + files, name, BelowAnchorStart, onDismiss = close, onPick = { file -> style.update { it.with(Style.BAR_FILE, file) } }, label = { it ?: builtIn })
    }
    val shown = runtime.widgets.barFile()
    LocalContext.current.barProblem(shown)?.let {
        BasicText(it, Modifier.padding(start = LabelWidth), style = Mono.copy(color = Palette.red, fontSize = TextSize.Small))
    }
    Row(Modifier.padding(start = LabelWidth)) {
        shown.second?.let { spec ->
            BracketAction(stringResource(R.string.style_keybar_edit), Palette.accent) { onAgent("Edit ${spec.name}") { bin -> editWidgetCommand(bin, spec) } }
        }
        BracketAction(stringResource(R.string.home_create_with_an_agent), Palette.accent) { onAgent("New prompt bar") { bin -> newOwlCommand(bin, OwlKind.Bar) } }
    }
}

private fun <T : Any> unsetter(
    style: StyleStore,
    setting: Setting.Follows<T, *>,
): (() -> Unit)? = if (style.style[setting] == null) null else { { style.update { it.with(setting, null) } } }

@Composable
private fun HintOption(style: StyleStore) {
    val hint = style.style[Style.BAR_HINT]
    var editing by remember { mutableStateOf(false) }
    val shown = if (hint.isEmpty()) stringResource(R.string.style_bar_hint_own) else hint
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        OptionLabel(stringResource(R.string.style_bar_hint))
        BasicText(
            shown,
            Modifier
                .weight(1f, fill = false)
                .frame(1.dp, Palette.border, radius = 12.dp)
                .clickable { editing = true }
                .padding(horizontal = 14.dp, vertical = 8.dp),
            style = Mono.copy(color = if (hint.isEmpty()) Palette.muted else Palette.foreground),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (hint.isNotEmpty()) BracketAction(stringResource(R.string.style_reset), Palette.muted) { style.update { it.with(Style.BAR_HINT, "") } }
    }
    if (editing) {
        TextDialog(
            stringResource(R.string.style_bar_hint_title),
            hint,
            stringResource(R.string.editor_save),
            hint = stringResource(R.string.style_bar_hint_message),
            onDismiss = { editing = false },
        ) { text ->
            editing = false
            style.update { it.with(Style.BAR_HINT, text.trim()) }
        }
    }
}

private val BORDER_COLORS = listOf(ColorSpec.THEME, "accent", "foreground", "muted", "red", "green", "yellow", "blue", "magenta", "cyan", "orange")

@Composable
private fun BorderColorOption(
    style: StyleStore,
    setting: Setting.Follows<String, Setting.Color>,
) {
    val selected = style.style.resolved(setting)
    val theme = stringResource(R.string.style_color_theme)
    val label = { spec: String -> if (spec == ColorSpec.THEME) theme else spec }
    DropdownOption(
        stringResource(R.string.style_border),
        value = {
            Box(Modifier.padding(end = 8.dp).size(12.dp).background(LauncherStyle.promptBorder))
            BasicText(label(selected), Modifier.weight(1f, fill = false), style = Mono.copy(color = Palette.foreground), maxLines = 1)
        },
        trailing = { unsetter(style, setting)?.let { BracketAction(stringResource(R.string.style_reset), Palette.muted, onClick = it) } },
    ) { close ->
        val options = BORDER_COLORS + listOfNotNull(selected.takeIf { it !in BORDER_COLORS })
        ChoicePopup(options, selected, BelowAnchorStart, onDismiss = close, onPick = { spec -> style.update { it.with(setting, spec) } }, label = label)
    }
}

@Composable
private fun PreviewApp(
    label: String,
    icon: ImageBitmap?,
    modifier: Modifier,
) {
    BoxWithConstraints(modifier.tileFrame(focused = false).padding(4.dp)) {
        val showLabel = showsLabel()
        val iconSize = tileIconSize(showLabel)
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        ) {
            PreviewIcon(label, icon, iconSize)
            if (showLabel) TileLabel(label)
        }
    }
}

@Composable
private fun PreviewIcon(
    label: String,
    icon: ImageBitmap?,
    size: Dp,
    strip: Boolean = false,
) {
    val mono = LauncherStyle.monochromeIcons
    when {
        LauncherStyle.bareAppIcons && (mono || icon == null) ->
            IconBadge(size) {
                if (icon != null) {
                    Image(icon, null, Modifier.size(size * 0.75f), colorFilter = ColorFilter.tint(Palette.accent))
                } else {
                    BasicText(initials(label), style = Mono.copy(color = Palette.accent, fontSize = TextSize.Body))
                }
            }
        icon != null -> Image(icon, null, Modifier.size(size * if (mono && strip) 0.85f else 1f), colorFilter = if (mono) ColorFilter.tint(Palette.accent) else null)
        else -> BasicText(initials(label), style = Mono.copy(color = Palette.accent, fontSize = TextSize.Large))
    }
}

@Composable
private fun WidgetPreview() {
    PreviewScreen {
        Box(Modifier.fillMaxWidth().height(40.dp).tile())
        Row(Modifier.fillMaxWidth().height(40.dp), horizontalArrangement = Arrangement.spacedBy(HomeGap)) {
            Box(Modifier.weight(1f).fillMaxHeight().tile())
            Box(Modifier.weight(1f).fillMaxHeight().tile(focused = true))
        }
    }
}

@Composable
private fun PreviewScreen(content: @Composable ColumnScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp)) {
        OptionLabel(stringResource(R.string.style_preview))
        Column(
            Modifier
                .weight(1f)
                .clip(LauncherStyle.shape(12.dp))
                .background(Palette.surface)
                .padding(EdgeGap),
            verticalArrangement = Arrangement.spacedBy(HomeGap),
            content = content,
        )
    }
}

@Composable
private fun PreviewLabel() = BasicText(stringResource(R.string.style_preview), Modifier.padding(top = 12.dp, bottom = 4.dp), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))

private class Run(
    val text: String,
    val color: String? = null,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val background: String? = null,
)

private val PROMPT = listOf(Run("~", "green"), Run(" "), Run("❯", "blue"), Run(" "))

private val PREVIEW =
    listOf(
        PROMPT + Run("ls"),
        listOf(Run("Documents", "blue", bold = true), Run("  "), Run("Projects", "blue", bold = true), Run("  notes.md  "), Run("run.sh", "green")),
        PROMPT + Run("cat greet.py"),
        listOf(Run("def", "magenta"), Run(" "), Run("greet", "blue"), Run("(name):  "), Run("# 0O 1lI {} [] <=", "color8")),
        listOf(Run("    "), Run("\"\"\"Say hi, nicely.\"\"\"", "green", italic = true)),
        listOf(Run("    "), Run("return", "magenta"), Run(" "), Run("f\"hi {name}\"", "green")),
        PROMPT + Run("git status -s"),
        listOf(Run(" M", "red"), Run(" "), Run("greet.py", "cyan"), Run("  "), Run("??", "yellow"), Run(" "), Run("todo.txt", "cyan")),
        PROMPT + Run(" ", "background", background = "cursor"),
    )

private fun previewText(columns: Int) =
    buildAnnotatedString {
        PREVIEW.forEachIndexed { i, line ->
            if (i > 0) append('\n')
            var column = 0
            for (run in line) {
                val style =
                    SpanStyle(
                        color = run.color?.let(Palette::named) ?: Color.Unspecified,
                        fontWeight = if (run.bold) FontWeight.Bold else null,
                        fontStyle = if (run.italic) FontStyle.Italic else null,
                        background = run.background?.let(Palette::named) ?: Color.Unspecified,
                    )
                withStyle(style) {
                    for (c in run.text) {
                        if (column == columns) {
                            append('\n')
                            column = 0
                        }
                        append(c)
                        column++
                    }
                }
            }
        }
    }

@Composable
internal fun Heading(
    @StringRes text: Int,
    actions: @Composable RowScope.() -> Unit = {},
) {
    ActionsRow(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 6.dp), actions) {
        BasicText(stringResource(text), style = Mono.copy(color = Palette.accent), softWrap = false)
    }
}

@Composable
private fun IconPackOption(style: StyleStore) {
    val context = LocalContext.current
    val packs by produceState(emptyList<Pair<String, String>>()) { value = withContext(Dispatchers.IO) { IconPack.installed(context) } }
    val selected = style.style[Style.ICON_PACK]
    val none = stringResource(R.string.style_icon_pack_none)
    val names = packs.toMap()
    val options = listOf<String?>(null) + packs.map { it.first } + listOfNotNull(selected?.takeIf { it !in names })
    val label = { pkg: String? -> if (pkg == null) none else names[pkg] ?: pkg }
    DropdownOption(
        stringResource(R.string.style_icon_pack),
        value = { BasicText(label(selected), Modifier.weight(1f, fill = false), style = Mono.copy(color = Palette.foreground), maxLines = 1, overflow = TextOverflow.Ellipsis) },
    ) { close ->
        ChoicePopup(options, selected, BelowAnchorStart, onDismiss = close, onPick = { pkg -> style.update { it.with(Style.ICON_PACK, pkg) } }, label = label)
    }
}

@Composable
private fun FontOption(
    families: List<String>,
    selected: String,
    label: (String) -> String = { it },
    onSelect: (String) -> Unit,
) {
    DropdownOption(
        stringResource(R.string.style_font),
        value = { BasicText(label(selected), Modifier.weight(1f, fill = false), style = Mono.copy(color = Palette.foreground), maxLines = 1, overflow = TextOverflow.Ellipsis) },
    ) { close ->
        ChoicePopup(families, selected, BelowAnchorStart, onDismiss = close, onPick = onSelect, label = label)
    }
}

@Composable
private fun DropdownOption(
    label: String,
    value: @Composable RowScope.() -> Unit,
    trailing: @Composable RowScope.() -> Unit = {},
    popup: @Composable (close: () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        OptionLabel(label)
        Box(Modifier.weight(1f, fill = false)) {
            Row(
                Modifier
                    .frame(1.dp, Palette.border, radius = 12.dp)
                    .clickable { open = !open }
                    .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                value()
                Symbol(if (open) Glyph.ChevronUp else Glyph.ChevronDown, Palette.muted, Modifier.padding(start = 6.dp))
            }
            if (open) popup { open = false }
        }
        trailing()
    }
}

private val LabelWidth = 104.dp

@Composable
private fun OptionLabel(
    text: String,
    modifier: Modifier = Modifier,
) = BasicText(text, modifier.width(LabelWidth).padding(end = 8.dp), style = Mono.copy(color = Palette.muted))

@Composable
private fun OptionHint(
    text: String,
    modifier: Modifier = Modifier,
) = BasicText(text, modifier.padding(start = LabelWidth), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))

@Composable
private fun Stepper(
    @StringRes label: Int,
    style: StyleStore,
    vararg settings: Setting.Number,
    unit: String = " dp",
) {
    val all = settings.toList()
    val setting = all.first()
    StepperRow(
        stringResource(label),
        style.style[setting],
        setting.range,
        unit,
        set = { v -> style.update { it.with(all) { s -> v.coerceIn(s.range) } } },
        reset = if (all.any { style.style[it] != it.default }) ({ style.update { it.with(all) { s -> s.default } } }) else null,
    )
    if (style.style.common(all) == null) OptionHint(stringResource(R.string.style_differ_step), Modifier.padding(bottom = 4.dp))
}

@Composable
private fun StepperRow(
    label: String,
    value: Double,
    range: ClosedFloatingPointRange<Double>,
    unit: String,
    set: (Double) -> Unit,
    reset: (() -> Unit)?,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        OptionLabel(label)
        val minus = remember { FocusRequester() }
        val plus = remember { FocusRequester() }
        LeftToRight {
            Row(Modifier.frame(1.dp, Palette.border, radius = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                val down = value > range.start
                val up = value < range.endInclusive
                BasicText(
                    "−",
                    Modifier
                        .focusRequester(minus)
                        .passesKeys(plus)
                        .clickable(enabled = down) { set(ceil(value - 1)) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    style = Mono.copy(color = if (down) Palette.foreground else Palette.muted),
                )
                BasicText(Toml.format(value) + unit, Modifier.widthIn(min = 64.dp), style = Mono.copy(textAlign = TextAlign.Center), softWrap = false)
                BasicText(
                    "+",
                    Modifier
                        .focusRequester(plus)
                        .passesKeys(minus)
                        .clickable(enabled = up) { set(floor(value + 1)) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    style = Mono.copy(color = if (up) Palette.foreground else Palette.muted),
                )
            }
        }
        if (reset != null) {
            BracketAction(stringResource(R.string.style_reset), Palette.muted, Modifier.passesKeys(minus, plus), onClick = reset)
        }
    }
}

@Composable
private fun NumberSlider(
    @StringRes label: Int,
    style: StyleStore,
    setting: Setting.Number,
) = SliderRow(stringResource(label), style.style[setting], setting.range, { v -> style.update { it.with(setting, v) } }) {
    style.update { it.with(setting, setting.default) }
}

@Composable
private fun SliderRow(
    label: String,
    value: Double,
    range: ClosedFloatingPointRange<Double>,
    onChange: (Double) -> Unit,
    onReset: () -> Unit,
) {
    val update by rememberUpdatedState(onChange)
    fun set(
        x: Float,
        width: Int,
    ) {
        val f = (x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
        update(Math.round((range.start + f * (range.endInclusive - range.start)) * 100) / 100.0)
    }
    val accent = Palette.accent
    val track = Palette.surface
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        OptionLabel(label)
        Spacer(
            Modifier
                .weight(1f)
                .height(40.dp)
                .keyStepped(vertical = false) { by, fine ->
                    val span = range.endInclusive - range.start
                    val v = Math.round((value + by * span / (if (fine) 100 else 20)).coerceIn(range.start, range.endInclusive) * 100) / 100.0
                    if (v == value) return@keyStepped false
                    update(v)
                    true
                }.pointerInput(label) { detectTapGestures { set(it.x, size.width) } }
                .pointerInput(label) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        set(change.position.x, size.width)
                    }
                }.drawBehind {
                    val f = ((value - range.start) / (range.endInclusive - range.start)).toFloat().coerceIn(0f, 1f)
                    val line = 4.dp.toPx()
                    val thumbW = 10.dp.toPx()
                    val thumbH = 20.dp.toPx()
                    val cy = size.height / 2
                    drawRect(track, Offset(0f, cy - line / 2), Size(size.width, line))
                    drawRect(accent, Offset(0f, cy - line / 2), Size(size.width * f, line))
                    drawRoundRect(accent, Offset((size.width - thumbW) * f, cy - thumbH / 2), Size(thumbW, thumbH), CornerRadius(3.dp.toPx() * LauncherStyle.cornerScale))
                },
        )
        BasicText(Toml.format(value), Modifier.widthIn(min = 56.dp).padding(start = 12.dp), style = Mono.copy(textAlign = TextAlignEnd), softWrap = false)
        BracketAction(stringResource(R.string.style_reset), Palette.muted, onClick = onReset)
    }
}

@Composable
private fun Flag(
    @StringRes label: Int,
    @StringRes on: Int,
    @StringRes off: Int,
    style: StyleStore,
    vararg settings: Setting.Flag,
) {
    val all = settings.toList()
    val selected =
        when (style.style.common(all)) {
            true -> 0
            false -> 1
            null -> -1
        }
    StyleOption(label, listOf(stringResource(on), stringResource(off)), selected, stringResource(R.string.style_differ)) { i -> style.update { it.with(all) { i == 0 } } }
}

@Composable
private fun ChoiceOption(
    @StringRes label: Int,
    presets: List<Pair<Int, String>>,
    setting: Setting.Choice,
    style: StyleStore,
) {
    val value = style.style[setting]
    StyleOption(label, presets.map { stringResource(it.first) }, presets.indexOfFirst { it.second == value }, value) { i ->
        style.update { it.with(setting, presets[i].second) }
    }
}

@Composable
private fun NumberOption(
    @StringRes label: Int,
    presets: List<Pair<Int, Double>>,
    setting: Setting.Number,
    style: StyleStore,
    unit: String = "",
) {
    val value = style.style[setting]
    StyleOption(label, presets.map { stringResource(it.first) }, presets.indexOfFirst { it.second == value }, Toml.format(value) + unit) { i ->
        style.update { it.with(setting, presets[i].second) }
    }
}

@Composable
private fun CountOption(
    @StringRes label: Int,
    setting: Setting.Count,
    style: StyleStore,
) {
    val counts = setting.range.toList()
    StyleOption(label, counts.map(Int::toString), counts.indexOf(style.style[setting])) { i -> style.update { it.with(setting, counts[i]) } }
}

@Composable
private fun StyleOption(
    @StringRes label: Int,
    options: List<String>,
    selected: Int,
    custom: String? = null,
    reset: (() -> Unit)? = null,
    onSelect: (Int) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        OptionLabel(stringResource(label))
        if (reset == null) {
            Segments(options, selected, onSelect)
        } else {
            Box(Modifier.weight(1f, fill = false)) { Segments(options, selected, onSelect) }
            BracketAction(stringResource(R.string.style_reset), Palette.muted, onClick = reset)
        }
    }
    if (selected < 0 && custom != null) OptionHint(stringResource(R.string.style_custom, custom), Modifier.padding(bottom = 4.dp))
}

@Composable
internal fun Segments(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    Box(Modifier.horizontalScroll(rememberScrollState())) {
        Row(Modifier.frame(1.dp, Palette.border, radius = 12.dp)) {
            options.forEachIndexed { i, option ->
                val active = i == selected
                BasicText(
                    option,
                    Modifier
                        .background(if (active) Palette.accent else Color.Transparent)
                        .clickable { onSelect(i) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    style = Mono.copy(color = if (active) Palette.background else Palette.foreground),
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun PresetCard(
    preset: Preset,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val bg = preset.colors["background"].toColor()
    Column(
        modifier
            .frame(2.dp, if (selected) Palette.accent else Palette.border, bg, radius = 12.dp)
            .clickable(onClick = onClick),
    ) {
        Thumbnail(preset.preview, selected = false, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 10f), onClick = null)
        Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicText(preset.title, Modifier.weight(1f), style = Mono.copy(color = preset.colors["foreground"].toColor(), fontSize = TextSize.Small), maxLines = 1)
            for (key in listOf("accent", "red", "green", "yellow")) {
                Box(Modifier.padding(start = 2.dp).size(8.dp).background(preset.colors[key].toColor()))
            }
        }
    }
}

@Composable
internal fun Thumbnail(
    file: File,
    selected: Boolean,
    modifier: Modifier,
    onClick: (() -> Unit)?,
    onLongClick: (() -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    Box(
        modifier
            .frame(2.dp, if (selected) Palette.accent else Color.Transparent, Palette.surface, radius = 12.dp)
            .then(
                if (onClick == null) {
                    Modifier
                } else {
                    Modifier.then(onLongClick?.let { Modifier.menuLongPresses(it) } ?: Modifier).combinedClickable(
                        onClick = onClick,
                        onLongClick =
                            onLongClick?.let {
                                {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    it()
                                }
                            },
                    )
                },
            ),
    ) {
        FileImage(file, Modifier.fillMaxSize())
    }
}

@Composable
internal fun FileImage(
    file: File,
    modifier: Modifier,
) {
    val image by produceState<ImageBitmap?>(null, file) {
        value = withContext(Dispatchers.IO) { decodeSampled(file, 480, 0)?.asImageBitmap() }
    }
    image?.let { Image(it, null, modifier, contentScale = ContentScale.Crop) }
}

private fun String?.toColor(): Color = hexColor(this) ?: Color.Gray
