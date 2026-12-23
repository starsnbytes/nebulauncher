package dev.nebulauncher.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.PopupPositionProvider
import dev.nebulauncher.R
import dev.nebulauncher.Runtime
import dev.nebulauncher.linux.Agent
import dev.nebulauncher.linux.agentInvocation
import androidx.compose.foundation.gestures.detectTapGestures
import dev.nebulauncher.ui.ChoicePopup
import dev.nebulauncher.ui.ClearTextButton
import dev.nebulauncher.ui.EdgeGap
import dev.nebulauncher.ui.Glyph
import dev.nebulauncher.ui.HomeGap
import dev.nebulauncher.ui.LauncherStyle
import dev.nebulauncher.ui.Mono
import dev.nebulauncher.ui.Palette
import dev.nebulauncher.ui.Symbol
import dev.nebulauncher.ui.TextSize
import dev.nebulauncher.ui.promptTile
import dev.nebulauncher.apps.recentApps
import dev.nebulauncher.ui.settings.SettingsPage
import dev.nebulauncher.widgets.agentValue
import dev.nebulauncher.widgets.lang.Null
import dev.nebulauncher.widgets.lang.Num
import dev.nebulauncher.widgets.lang.Obj
import dev.nebulauncher.widgets.lang.Str
import dev.nebulauncher.widgets.lang.Value
import dev.nebulauncher.widgets.lang.bool
import dev.nebulauncher.widgets.lang.text
import dev.nebulauncher.widgets.render.BarField
import dev.nebulauncher.widgets.render.LocalBarField
import dev.nebulauncher.widgets.render.WidgetBar
import dev.nebulauncher.widgets.runtime.BarHost
import dev.nebulauncher.widgets.runtime.WidgetInstance
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.platform.LocalConfiguration

enum class PromptRequest { Type, Release }

internal fun promptInset(height: Dp): Dp = ((height - 24.dp) / 2).coerceAtLeast(0.dp)

@Composable
internal fun PromptBar(
    runtime: Runtime,
    state: LauncherState,
    top: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val text = state.query
    var focused by remember { mutableStateOf(false) }
    val panelShown by remember(state) { derivedStateOf { state.drawer.value > 0.01f } }
    val agent = runtime.agents.default
    val linux = linuxPhase(runtime) == LinuxPhase.Installed
    val asks = LauncherStyle.promptAgent
    val height = LauncherStyle.promptHeight
    val inset = promptInset(height)
    val textSize = LauncherStyle.promptTextSize
    val owl = runtime.widgets.barInstance()
    val field = remember { BarField() }
    val fieldFocused = if (owl != null) field.focused else focused

    fun focusField() {
        if (owl != null) field.focus() else focus.requestFocus()
    }

    fun offerLinux() {
        focusManager.clearFocus()
        keyboard?.hide()
        state.closeNow()
        state.show(SettingsPage.Linux)
    }

    fun send(prompt: String) {
        val p = prompt.trim()
        if (p.isEmpty() || !asks) return
        if (!linux) return offerLinux()
        val target = runtime.agents.default
        if (target == null) {
            state.query = p
            state.show(SettingsPage.Agents)
            return
        }
        runtime.terminal("${agentInvocation(target.bin, p)}; exec bash", target.name, target)
        val staysUntilCovered = runtime.builtInTerminal && panelShown
        if (!staysUntilCovered) state.query = ""
        focusManager.clearFocus()
        keyboard?.hide()
        if (!staysUntilCovered) state.closeNow()
    }

    fun drawer() = if (panelShown) runtime.widgets.drawerPanel()?.let { runtime.widgets.panelInstance(it)?.second } else null

    fun submit() {
        val typed = state.query
        val panel = drawer()
        when {
            !asks -> panel?.submit(typed)
            panel?.submit(typed) == true -> state.query = ""
            else -> send(typed)
        }
    }

    fun drawerKey(key: String) = drawer()?.key(key) == true

    var agentsOpen by remember { mutableStateOf(false) }

    fun manageAgents() = if (linux) state.show(SettingsPage.Agents) else offerLinux()

    val askEnter = stringResource(R.string.prompt_enter_ask)
    val custom = LauncherStyle.promptHint
    val hint =
        when {
            custom.isNotEmpty() -> custom
            !asks || !linux || agent == null -> stringResource(R.string.prompt_hint_apps)
            else -> stringResource(R.string.prompt_hint_ask, agent.bin)
        }
    val valueNow by rememberUpdatedState {
        barValue(
            open = panelShown,
            focused = field.focused,
            top = top,
            height = height.value.toDouble(),
            textSize = textSize.value.toDouble(),
            hint = hint,
            enter = drawer()?.enterHint() ?: if (asks) askEnter else "",
            asks = asks,
            agent = runtime.agents.default?.takeIf { asks }?.let { agentValue(context, it) } ?: Null,
            menu = agentsOpen,
        )
    }
    val actNow by rememberUpdatedState<(String, Value?) -> Unit> { word, value ->
        when (word) {
            "set" -> state.query = value?.text().orEmpty()
            "clear" -> state.query = ""
            "submit" -> submit()
            "focus" -> {
                focusField()
                keyboard?.show()
            }
            "agents" -> if (asks) if (runtime.agents.default == null) manageAgents() else agentsOpen = !agentsOpen
        }
    }
    val host =
        remember {
            object : BarHost {
                override fun value() = valueNow()

                override fun act(
                    word: String,
                    value: Value?,
                ) = actNow(word, value)
            }
        }
    if (owl != null) {
        val query = remember(state) { { state.query } }
        if (owl.query !== query) owl.query = query
        if (owl.bar !== host) owl.bar = host
        DisposableEffect(owl) {
            runtime.widgets.barShown(true)
            onDispose { runtime.widgets.barShown(false) }
        }
        DisposableEffect(owl, query) {
            onDispose {
                if (owl.query === query) owl.query = { "" }
                if (owl.bar === host) owl.bar = null
            }
        }
    }
    LaunchedEffect(field.focused) { if (field.focused && !panelShown) state.open() }

    LaunchedEffect(state.promptRequest) {
        when (state.promptRequest) {
            PromptRequest.Type -> {
                focusField()
                keyboard?.show()
            }
            PromptRequest.Release -> {
                focusManager.clearFocus()
                keyboard?.hide()
            }
            null -> {}
        }
        state.promptRequest = null
    }
    val keyboardWaits = drawer()?.program?.keyboard == false
    LaunchedEffect(panelShown) {
        if (panelShown) {
            withFrameNanos {}
            focusField()
            if (keyboardWaits) keyboard?.hide() else keyboard?.show()
        } else {
            field.cancel()
            if (fieldFocused) {
                focusManager.clearFocus()
                keyboard?.hide()
            }
        }
    }
    fun escape(e: KeyEvent): Boolean {
        if (e.key != Key.Escape || !panelShown) return false
        if (e.type == KeyEventType.KeyUp) {
            focusManager.clearFocus()
            state.close()
        }
        return true
    }

    fun barKey(
        e: KeyEvent,
        enter: Boolean,
    ): Boolean {
        if (e.type != KeyEventType.KeyDown) return false
        val typed = state.query
        val oneLine = '\n' !in typed
        when {
            enter && e.key == Key.Enter && !e.isShiftPressed -> submit()
            typed.isEmpty() && panelShown && (e.key == Key.Tab || e.key == Key.DirectionUp) ->
                focusManager.moveFocus(if (e.key == Key.Tab && e.isShiftPressed) FocusDirection.Previous else FocusDirection.Up)
            typed.isEmpty() && e.key == Key.DirectionRight -> focusManager.moveFocus(FocusDirection.Right)
            e.key == Key.Tab -> return drawerKey(if (e.isShiftPressed) "shift-tab" else "tab")
            e.key == Key.DirectionUp && oneLine -> return drawerKey("up")
            e.key == Key.DirectionDown && oneLine -> return drawerKey("down")
            else -> return false
        }
        return true
    }

    var frame by remember { mutableIntStateOf(0) }
    val gap = with(LocalDensity.current) { HomeGap.roundToPx() }
    val edge = with(LocalDensity.current) { EdgeGap.roundToPx() }
    LaunchedEffect(frame, panelShown, gap, edge) { if (frame > 0 && !panelShown) state.barHeight = frame + gap + edge }
    Column(
        modifier
            .fillMaxWidth()
            // Compose's focus search passes over home's tiles from the bar: the pages span the whole screen, under the bar too.
            .focusProperties {
                when {
                    panelShown -> {}
                    top -> down = state.homeEntry
                    !(LauncherStyle.recentApps && recentApps(runtime, 1).isNotEmpty()) -> up = state.homeEntry
                }
            }.pointerInput(owl != null) {
                detectTapGestures {
                    focusField()
                    keyboard?.show()
                }
            }.padding(start = EdgeGap, top = if (top) EdgeGap else HomeGap, end = EdgeGap, bottom = if (top) HomeGap else EdgeGap),
    ) {
        Box(Modifier.onSizeChanged { frame = it.height }) {
            if (owl != null) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = height, max = LocalConfiguration.current.screenHeightDp.dp / 3)
                        .promptTile(field.focused)
                        .onInterceptKeyBeforeSoftKeyboard { field.focused && escape(it) }
                        .onPreviewKeyEvent { field.focused && barKey(it, enter = false) },
                    contentAlignment = Alignment.CenterStart,
                ) {
                    CompositionLocalProvider(LocalBarField provides field) { WidgetBar(owl, Modifier.fillMaxWidth()) }
                }
            } else {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = height)
                        .promptTile(focused)
                        .padding(start = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (asks) AgentName(runtime, agentsOpen, inset, onToggle = { agentsOpen = !agentsOpen }, onManage = ::manageAgents) else Spacer(Modifier.width(10.dp))
                    BasicTextField(
                        value = text,
                        onValueChange = { state.query = it },
                        maxLines = 5,
                        textStyle = Mono.copy(fontSize = textSize, color = Palette.foreground),
                        cursorBrush = SolidColor(Palette.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { submit() }),
                        modifier =
                            Modifier
                                .weight(1f)
                                .focusRequester(focus)
                                .onFocusChanged {
                                    focused = it.isFocused
                                    if (it.isFocused && !panelShown) state.open()
                                }
                                .onInterceptKeyBeforeSoftKeyboard(::escape)
                                .onPreviewKeyEvent { barKey(it, enter = true) },
                        decorationBox = { inner ->
                            Box(Modifier.padding(vertical = inset)) {
                            if (text.isEmpty()) {
                                BasicText(hint, style = Mono.copy(color = Palette.muted, fontSize = textSize), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            inner()
                            }
                        },
                    )
                    if (text.isNotEmpty()) ClearTextButton { state.query = "" }
                    val enter = drawer()?.enterHint() ?: if (asks) askEnter else ""
                    if (text.isNotBlank() && enter.isNotEmpty()) {
                        Box(
                            Modifier.clickable(onClick = ::submit).padding(horizontal = 10.dp, vertical = inset),
                        ) { BasicText(enter, style = Mono.copy(color = Palette.accent)) }
                    }
                    Spacer(Modifier.width(10.dp))
                }
            }
            if (agentsOpen && asks) AgentsMenu(runtime, below = top, onDismiss = { agentsOpen = false }, onManage = ::manageAgents)
        }
    }
}

@Composable
private fun AgentName(
    runtime: Runtime,
    open: Boolean,
    inset: Dp,
    onToggle: () -> Unit,
    onManage: () -> Unit,
) {
    val agent = runtime.agents.default
    Row(
        Modifier
            .clickable { if (agent == null) onManage() else onToggle() }
            .padding(start = 10.dp, end = 8.dp, top = inset, bottom = inset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(agent?.bin ?: stringResource(R.string.prompt_agent), style = Mono.copy(color = if (agent == null) Palette.muted else Palette.accent))
        Symbol(if (open) Glyph.ChevronUp else Glyph.ChevronDown, Palette.muted, Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun AgentsMenu(
    runtime: Runtime,
    below: Boolean,
    onDismiss: () -> Unit,
    onManage: () -> Unit,
) {
    val store = runtime.agents
    val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
    ChoicePopup(
        store.installed,
        store.installed.firstOrNull { it.bin == store.default?.bin },
        remember(gap, below) { BarAnchor(gap, below) },
        onDismiss = onDismiss,
        onPick = store::choose,
        label = { it.name },
        minWidth = 200.dp,
        sublabel = { it.bin },
    ) {
        Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(Palette.border))
        Box(
            Modifier
                .fillMaxWidth()
                .clickable {
                    onDismiss()
                    onManage()
                }.padding(horizontal = 10.dp, vertical = 10.dp),
        ) { BasicText(stringResource(R.string.prompt_manage_agents), style = Mono.copy(color = Palette.muted)) }
    }
}

private class BarAnchor(
    private val gap: Int,
    private val below: Boolean,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ) = IntOffset(
        (if (layoutDirection == LayoutDirection.Ltr) anchorBounds.left else anchorBounds.right - popupContentSize.width).coerceAtMost(windowSize.width - popupContentSize.width).coerceAtLeast(0),
        (if (below) (anchorBounds.bottom + gap).coerceAtMost(windowSize.height - popupContentSize.height) else anchorBounds.top - popupContentSize.height - gap).coerceAtLeast(0),
    )
}

internal fun barValue(
    open: Boolean,
    focused: Boolean,
    top: Boolean,
    height: Double,
    textSize: Double,
    hint: String,
    enter: String,
    asks: Boolean,
    agent: Value,
    menu: Boolean,
): Value =
    Obj(
        mapOf(
            "open" to bool(open),
            "focused" to bool(focused),
            "top" to bool(top),
            "height" to Num(height),
            "textSize" to Num(textSize),
            "hint" to Str(hint),
            "enter" to Str(enter),
            "asks" to bool(asks),
            "agent" to agent,
            "menu" to bool(menu),
        ),
    )

@Composable
internal fun BarPreview(inst: WidgetInstance) {
    val hint = LauncherStyle.promptHint.ifEmpty { stringResource(R.string.prompt_hint_apps) }
    val asks = LauncherStyle.promptAgent
    val enter = if (asks) stringResource(R.string.prompt_enter_ask) else ""
    val height = LauncherStyle.promptHeight
    val textSize = LauncherStyle.promptTextSize
    val host =
        remember(hint, asks, enter, height, textSize) {
            object : BarHost {
                override fun value() = barValue(false, false, false, height.value.toDouble(), textSize.value.toDouble(), hint, enter, asks, Null, false)

                override fun act(
                    word: String,
                    value: Value?,
                ) {}
            }
        }
    if (inst.bar == null) inst.bar = host
    DisposableEffect(inst, host) { onDispose { if (inst.bar === host) inst.bar = null } }
    Box(
        Modifier.fillMaxSize().background(Palette.background).safeDrawingPadding().padding(start = EdgeGap, end = EdgeGap, bottom = EdgeGap),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(
            Modifier.fillMaxWidth().heightIn(min = height, max = LocalConfiguration.current.screenHeightDp.dp / 3).promptTile(),
            contentAlignment = Alignment.CenterStart,
        ) { WidgetBar(inst, Modifier.fillMaxWidth()) }
    }
}
