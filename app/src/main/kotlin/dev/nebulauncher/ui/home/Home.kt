package dev.nebulauncher.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import android.app.WallpaperManager
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import dev.nebulauncher.ScreenAgent
import dev.nebulauncher.widgets.FACE_PAGE
import dev.nebulauncher.widgets.isFacePage
import dev.nebulauncher.widgets.lang.OwlKind
import dev.nebulauncher.widgets.Folder
import dev.nebulauncher.widgets.HomeItem
import dev.nebulauncher.widgets.Screen
import dev.nebulauncher.widgets.Shortcut
import dev.nebulauncher.widgets.NativeWidgetItem
import dev.nebulauncher.widgets.WidgetItem
import dev.nebulauncher.widgets.WidgetSpec
import dev.nebulauncher.widgets.app
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.systemBars
import dev.nebulauncher.preset.Style
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.structuralEqualityPolicy
import kotlinx.coroutines.CoroutineScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.res.stringResource
import dev.nebulauncher.R
import dev.nebulauncher.Runtime
import dev.nebulauncher.linux.LinuxState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.offset
import dev.nebulauncher.widgets.render.LocalHomeTiles
import dev.nebulauncher.widgets.editWidgetCommand
import dev.nebulauncher.widgets.fixDependenciesCommand
import dev.nebulauncher.widgets.newOwlCommand
import dev.nebulauncher.ui.LauncherDirection
import dev.nebulauncher.ui.LeftToRight
import dev.nebulauncher.ui.BracketAction
import dev.nebulauncher.ui.EdgeGap
import dev.nebulauncher.ui.ExtraKeys
import dev.nebulauncher.ui.ExtraKeysHeight
import dev.nebulauncher.ui.HomeGap
import dev.nebulauncher.ui.KeyboardSink
import dev.nebulauncher.ui.LauncherStyle
import dev.nebulauncher.ui.MenuItems
import dev.nebulauncher.ui.Mono
import dev.nebulauncher.ui.Palette
import dev.nebulauncher.ui.TextSize
import dev.nebulauncher.ui.extraKeysWanted
import dev.nebulauncher.ui.frame
import dev.nebulauncher.ui.tile
import dev.nebulauncher.ui.passesKeys
import dev.nebulauncher.ui.settings.SettingsPage
import dev.nebulauncher.ui.keyActivated
import dev.nebulauncher.apps.shortcutMenu

@Composable
fun HomeScreen(
    runtime: Runtime,
    state: LauncherState,
    modifier: Modifier = Modifier,
) {
    val engine = runtime.widgets
    val linuxState = linuxPhase(runtime)
    val arrange = remember { Arrange() }
    val screen =
        when {
            coverScreen() -> Screen.COVER
            unfoldedScreen() -> Screen.UNFOLDED
            else -> Screen.MAIN
        }
    SideEffect { engine.show(screen) }
    val per = if (showsTwoPages(windowSize())) 2 else 1
    val pageNumbers =
        pagerPages(
            engine.pages,
            lastEmpty = engine.itemsOn(engine.pages.last()).isEmpty(),
            // Compose's pager: a page added before the one on screen would shift it under the finger.
            emptyPageLeft = LauncherStyle.emptyPageLeft,
            emptyPageRight = LauncherStyle.emptyPageRight || arrange.carry != null,
        )
    fun faceOn(page: Int?) = page?.let { engine.layout.owner(engine.itemsOn(it)) as? WidgetItem }?.takeIf { it.isFace }
    fun full(page: Int?) = page != null && (isFacePage(page) || faceOn(page) != null)
    val slots = if (engine.loaded) slotsOf(pageNumbers, per, ::full) else emptyList()
    fun slotOf(page: Int) = slots.indexOfFirst { page in it }
    fun homePage() = homePageIn(engine.pages, LauncherStyle.homePage)
    val pager = key(engine.loaded) { rememberPagerState(initialPage = slotOf(homePage()).coerceAtLeast(0)) { slots.size } }
    var showPage by remember { mutableStateOf<Int?>(null) }
    val currentSlots by rememberUpdatedState(slots)
    LaunchedEffect(showPage) {
        val page = showPage ?: return@LaunchedEffect
        try {
            withTimeoutOrNull(2_000) { snapshotFlow { currentSlots.indexOfFirst { page in it } }.first { it >= 0 } }?.let { pager.scrollToPage(it) }
        } finally {
            if (showPage == page) showPage = null
        }
    }

    val terminals = runtime.terminals
    val editing = state.editing != null || arrange.folder != null
    SideEffect { terminals.editing = editing }
    BackHandler(enabled = terminals.locked) { terminals.unlock() }
    BackHandler(enabled = terminals.typing) { terminals.deactivate() }
    val page = terminals.browser
    BackHandler(enabled = page != null && page.canGoBack) { page?.back() }
    BackHandler(enabled = state.homeMenuOpen) { state.homeMenuOpen = false }
    BackHandler(enabled = arrange.folder != null && !state.homeMenuOpen) { arrange.folder = null }
    BackHandler(enabled = state.editing != null && !state.homeMenuOpen) { state.editing = null }
    LaunchedEffect(arrange.folder) {
        if (arrange.folder == null && engine.shortcuts.items.any { it.key == state.editing && it.folder != null }) state.editing = null
    }
    LaunchedEffect(engine) {
        engine.launcherAction = { action ->
            when (action) {
                "style", "themes" -> state.show(SettingsPage.Style)
                "agents" -> state.show(SettingsPage.Agents)
                "linux" -> state.show(SettingsPage.Linux)
                "drawer" -> state.open()
                "settings" -> state.show()
                "lock" -> if (runtime.gestures.canLock && !ScreenAgent.lock()) state.show(SettingsPage.Permissions)
                else ->
                    action.removePrefix("page:").takeIf { it != action }?.toIntOrNull()?.let {
                        state.close()
                        state.closePull()
                        state.closeScreens()
                        engine.openScreen = null
                        state.requestedPage = it
                    }
            }
        }
    }
    var shownPer by remember { mutableIntStateOf(per) }
    LaunchedEffect(per) {
        if (per == shownPer) return@LaunchedEffect
        val i = slotOf(engine.activePage)
        shownPer = per
        if (i >= 0) pager.scrollToPage(i)
    }
    val lastPage = remember { HashMap<Screen, Int>() }
    var shownScreen by remember { mutableStateOf(screen) }
    LaunchedEffect(screen) {
        if (screen == shownScreen) return@LaunchedEffect
        shownScreen = screen
        state.editing = null
        arrange.folder = null
        arrange.drop()
        showPage = lastPage[screen] ?: homePage()
    }
    val listed = remember { arrayOf(slots) }
    OnPage(pager, slots, engine.loaded) {
        if (!engine.loaded) return@OnPage
        if (slots != listed[0]) {
            if (listed[0].isEmpty()) engine.activePage = slots.getOrNull(pager.currentPage)?.first() ?: 1
            listed[0] = slots
            val i = slotOf(engine.activePage)
            if (showPage == null && i >= 0 && i != pager.currentPage) {
                pager.scrollToPage(i)
                return@OnPage
            }
        }
        engine.activePage = slots.getOrNull(pager.currentPage)?.first() ?: 1
        if (engine.layout.screen == shownScreen && showPage == null) lastPage[shownScreen] = engine.activePage
        state.currentPage = engine.activePage.takeIf { it >= 1 && !full(it) } ?: 1
    }
    val shown = remember(pager, engine) { derivedStateOf(structuralEqualityPolicy()) { currentSlots.getOrElse(pager.currentPage) { listOf(1) } } }
    val faceTyping = remember(shown, terminals) { derivedStateOf { shown.value.mapNotNull(::faceOn).any { f -> engine.instance(f.spec)?.let(terminals::typingIn) == true } } }
    val faceShowing by remember(shown) { derivedStateOf { shown.value.all(::full) } }
    val statusBarAway by remember(shown) { derivedStateOf { shown.value.all { faceOn(it)?.let { f -> engine.instance(f.spec) }?.showsStatusBar() == false } } }
    LaunchedEffect(engine, shown) {
        snapshotFlow {
            val showing = shown.value.flatMap(engine::itemsOn).filterIsInstance<WidgetItem>().mapNotNullTo(HashSet()) { engine.instance(it.spec) }
            showing to showing.filterTo(HashSet()) { it.holdsHome() }
        }.collect { (showing, holding) -> terminals.holdWidgets(showing, holding) }
    }
    val fullSlots by rememberUpdatedState(slots.map { it.all(::full) })
    val faceShowingNow = faceShowing
    val statusBarAwayNow = statusBarAway
    SideEffect {
        state.faceShowing = faceShowingNow
        state.statusBarAway = statusBarAwayNow
    }
    DisposableEffect(state, pager) {
        state.homeMoving = { pager.isScrollInProgress }
        state.barShift = { barShift(fullSlots, pager.currentPage + pager.currentPageOffsetFraction) }
        onDispose {}
    }
    // Android passes the wallpaper offsets on to our live wallpaper.
    val view = LocalView.current
    DisposableEffect(engine, view) {
        engine.view = view
        onDispose { if (engine.view === view) engine.view = null }
    }
    LaunchedEffect(pager, view) {
        val wallpapers = WallpaperManager.getInstance(view.context)
        snapshotFlow {
            val last = pager.pageCount - 1
            val offset = if (last <= 0 || !LauncherStyle.parallax) 0.5f else ((pager.currentPage + pager.currentPageOffsetFraction) / last).coerceIn(0f, 1f)
            offset to runtime.presets.liveWallpaperActive
        }.collect { (offset, live) ->
            state.wallpaperOffset = offset
            if (live) {
                view.windowToken?.let {
                    wallpapers.setWallpaperOffsetSteps(if (pager.pageCount > 1) 1f / (pager.pageCount - 1) else 1f, 1f)
                    wallpapers.setWallpaperOffsets(it, offset, 0.5f)
                }
            }
        }
    }
    OnPage(pager) { terminals.deactivate() }
    val typing = terminals.active != null
    LaunchedEffect(typing) { if (!typing) terminals.keyboard?.hide() }
    DisposableEffect(state) {
        state.onHomeAgain = { if (arrange.folder != null) arrange.folder = null else state.requestedPage = homePage() }
        onDispose { state.onHomeAgain = {} }
    }
    LaunchedEffect(state.requestedPage) {
        state.requestedPage?.let { slotOf(it).takeIf { i -> i >= 0 }?.let { i -> pager.animateScrollToPage(i) } }
        state.requestedPage = null
    }

    fun remove(item: HomeItem) {
        state.editing = null
        when (item) {
            is WidgetItem -> engine.removeWidget(item.spec)
            is Shortcut, is Folder -> engine.shortcuts.remove(item.key)
            is NativeWidgetItem -> engine.nativeWidgets.remove(item.slot)
        }
        engine.layout.remove(item.key)
    }

    fun edit(spec: WidgetSpec) {
        state.editing = null
        state.withAgent(runtime, "Edit ${spec.name}") { editWidgetCommand(it, spec) }
    }

    fun editByVoice(spec: WidgetSpec) {
        state.editing = null
        runtime.editByVoice(spec)
    }

    val density = LocalDensity.current
    val ime = WindowInsets.ime
    @OptIn(ExperimentalLayoutApi::class)
    val imeTarget = WindowInsets.imeAnimationTarget
    val statusBar = WindowInsets.statusBars.union(WindowInsets.displayCutout)
    // Android: Back with the soft keyboard up only reaches the keyboard app, which closes itself. Hiding it again while a
    // back swipe still drives its animation leaves home taking no touches.
    LaunchedEffect(terminals) {
        snapshotFlow { ime.getBottom(density) > 0 }.collect { shown ->
            if (!shown && (terminals.keyboard?.wanted == true || terminals.field != null)) terminals.deactivate()
        }
    }
    LaunchedEffect(terminals) {
        snapshotFlow { imeTarget.getBottom(density) == 0 && (terminals.keyboard?.wanted == true || terminals.field != null) }
            .collect { terminals.keyboardLeaving = it }
    }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val extraKeys = terminals.active != null && extraKeysWanted()
    val side = homeSide()
    val focusManager = LocalFocusManager.current
    val turned = homeTurned()
    val sideRoom = sideWidth(runtime)
    val barRoom = with(density) { state.barHeight.takeIf { it > 0 }?.toDp() ?: (LauncherStyle.promptHeight + HomeGap + EdgeGap) }
    val (barTop, barBottom) =
        if (side != null) {
            0 to 0
        } else {
            with(density) { barClearance(barRoom.roundToPx(), HomeGap.roundToPx(), EdgeGap.roundToPx(), LauncherStyle.promptShown, LauncherStyle.promptOnTop, LauncherStyle.recentApps) }
        }
    LaunchedEffect(extraKeys) { if (!extraKeys) terminals.extraKeys = null }
    Box(
        modifier
            .onGloballyPositioned { origin = it.positionInWindow() }
            .pointerInput(terminals) {
                awaitEachGesture { terminals.pressAt(origin + awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position) }
            },
    ) {
        var ownKeyboard by remember { mutableStateOf<KeyboardSink?>(null) }
        LifecycleResumeEffect(ownKeyboard) {
            terminals.keyboard = ownKeyboard
            onPauseOrDispose {}
        }
        AndroidView(
            factory = { KeyboardSink(it, runtime.keyboard).also { sink -> ownKeyboard = sink } },
            onRelease = { if (terminals.keyboard === it) terminals.keyboard = null },
            modifier = Modifier.size(1.dp),
        )
    CompositionLocalProvider(LocalHomeTiles provides terminals) {
    Column(
        Modifier
            .fillMaxSize()
            .homeSwipe(runtime, state, enabled = !terminals.typing && state.editing == null && arrange.folder == null && !terminals.locked)
            .graphicsLayer {
                val keys = if (extraKeys) terminals.extraKeysHeight.takeIf { it > 0f } ?: ExtraKeysHeight.toPx() else 0f
                translationY =
                    -terminals.liftFor(
                        imeHeight = ime.getBottom(density),
                        imeTarget = imeTarget.getBottom(density),
                        windowHeight = view.height,
                        margin = 8.dp.toPx() + keys,
                        top = statusBar.getTop(density) + EdgeGap.toPx(),
                        minHeight = 40.dp.toPx(),
                    )
            }
            .drawWithContent {
                // Reading the keyboard's inset would draw this again on each frame it slides.
                val keyboard = if (!terminals.typing || faceTyping.value) 0 else ime.getBottom(density)
                if (keyboard == 0) {
                    drawContent()
                } else {
                    val keys = if (extraKeys) terminals.extraKeysHeight.takeIf { it > 0f } ?: ExtraKeysHeight.toPx() else 0f
                    val lift = terminals.lift - origin.y
                    clipRect(
                        top = statusBar.getTop(density) + lift,
                        bottom = view.height - keyboard - keys - 8.dp.toPx() + lift,
                    ) { this@drawWithContent.drawContent() }
                }
            }
    ) {
        @OptIn(ExperimentalLayoutApi::class)
        val bars = (if (LauncherStyle.style[Style.STATUS_BAR_SHOWN]) WindowInsets.systemBarsIgnoringVisibility else WindowInsets.systemBars).union(WindowInsets.displayCutout)
        val direction = LocalLayoutDirection.current
        val keepClear =
            with(density) {
                GridPad(
                    left = bars.getLeft(density, direction) + if (side == HomeSide.Left) sideRoom.roundToPx() else 0,
                    top = bars.getTop(density) + barTop,
                    right = bars.getRight(density, direction) + if (side == HomeSide.Right) sideRoom.roundToPx() else 0,
                    bottom = bars.getBottom(density) + barBottom,
                )
            }
        val doubleTapChoice = runtime.gestures.doubleTap
        val doubleTap = remember(runtime, state, doubleTapChoice) { runtime.doubleTapAction(state) { state.show(SettingsPage.Gestures) } }
        LeftToRight {
        HomeGrid(
            pager = pager,
            keepClear = keepClear,
            slots = slots,
            full = ::full,
            itemsOn = engine::itemsOn,
            layout = engine.layout,
            arrange = arrange,
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    // Compose's focus search passes over the recent apps going Down out of the tiles.
                    .focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Down) state.stripEntry.requestFocus() } }
                    .then(
                        if (side == null) {
                            Modifier
                        } else {
                            Modifier.onKeyEvent { e ->
                                val direction =
                                    when (e.key) {
                                        Key.DirectionDown -> FocusDirection.Down
                                        Key.DirectionLeft -> FocusDirection.Left.takeIf { side == HomeSide.Left }
                                        Key.DirectionRight -> FocusDirection.Right.takeIf { side == HomeSide.Right }
                                        else -> null
                                    } ?: return@onKeyEvent false
                                e.type == KeyEventType.KeyDown && (focusManager.moveFocus(direction) || state.stripEntry.requestFocus())
                            }
                        },
                    )
                    .focusRequester(state.homeEntry)
                    .focusGroup(),
            selected = state.editing,
            locked = terminals.locked,
            onSelect = { state.editing = it },
            actions = { item ->
                val app = (item as? Shortcut)?.component?.let { runtime.androidApps.pinned(it, item.profile) }
                val (menu, offered) =
                    offeredShortcuts(item.key) {
                        app?.let { shortcutMenu(runtime, it, page = { item.page }, onOpen = { arrange.folder = null }) }
                    }
                if (offered != null) LauncherDirection { Column {
                    if (menu != null && offered.isNotEmpty()) {
                        MenuItems(emptyList(), { state.editing = null }, minWidth = 160.dp, itemPadding = 12.dp) {
                            ShortcutRows(offered, menu, { state.editing = null }, TextSize.Item, rule = false)
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                    EditBar {
                        val spec = if (item is WidgetItem) item.spec else (item as? Shortcut)?.owl?.let(engine.specs::app)
                        if (spec != null) EditAction(stringResource(R.string.home_edit)) { edit(spec) }
                        if (spec != null && LauncherStyle.promptVoice && runtime.voice.canTalk) VoiceEditAction { editByVoice(spec) }
                        if (spec != null && !engine.isAgentWidget(spec)) {
                            EditAction(stringResource(R.string.home_share)) {
                                state.editing = null
                                state.sharing = spec
                            }
                        }
                        EditAction(stringResource(R.string.home_remove), Palette.red) { remove(item) }
                    }
                } }
            },
            // Compose skips a function of its own when its tile didn't change; a lambda's body here would run for every tile.
            render = { item, placed, selected -> HomeTile(item, placed, selected, runtime, state, arrange, turned, linuxState) },
            room = if (LauncherStyle.recentApps && side == null) stripRoom(runtime, vertical = false) else 0.dp,
            turned = turned,
            side = side,
            per = per,
            onGeometry = engine::gridMeasured,
            onLongPressEmpty = { state.homeMenuOpen = true },
            onDoubleTap = doubleTap,
            feed = { page ->
                val agent = runtime.agents.default?.name
                LauncherDirection {
                PageInvite(
                    stringResource(R.string.home_face_invite_title),
                    agent?.let { stringResource(R.string.home_face_invite_text, it) } ?: stringResource(R.string.home_face_invite_text_no_agent),
                    agent,
                ) {
                    if (linuxState == LinuxPhase.Installed) {
                        state.withAgent(runtime, "New face") { newOwlCommand(it, OwlKind.Face, page) }
                    } else {
                        state.show(SettingsPage.Linux)
                    }
                }
                }
            },
            invite = {
                val agent = runtime.agents.default?.name
                LauncherDirection {
                PageInvite(
                    stringResource(R.string.home_widget_invite_title),
                    agent?.let { stringResource(R.string.home_widget_invite_text, it) } ?: stringResource(R.string.home_widget_invite_text_no_agent),
                    agent,
                ) {
                    if (linuxState == LinuxPhase.Installed) {
                        state.withAgent(runtime, "New widget") { newOwlCommand(it, OwlKind.Widget) }
                    } else {
                        state.show(SettingsPage.Linux)
                    }
                }
                }
            },
            onNoRoom = { item ->
                val turn = engine.placedOnPhone(item)
                val page = engine.moveToFreePage(item)
                if (turn) showPage = page
            },
            onMove = { item, page ->
                engine.moveToPage(item, page)
                showPage = page
            },
            onGroup = { app, target -> engine.shortcuts.group(app, target) },
            onReorder = { app, before -> engine.shortcuts.moveBefore(app.key, before) },
            onRenameFolder = { folder, name -> engine.shortcuts.rename(folder.key, name) },
        )
        }
    }
    }

    if (terminals.locked) {
        LockCue(
            face = faceShowing,
            barRoom = with(density) { barTop.toDp() },
            onUnlock = terminals::unlock,
        )
    }

    if (extraKeys) {
        ExtraKeys(
            runtime,
            Modifier
                .align(Alignment.BottomCenter)
                .imePadding()
                .onGloballyPositioned {
                    terminals.extraKeys = it.boundsInWindow()
                    terminals.extraKeysHeight = it.size.height.toFloat()
                },
        )
    }

    }
}


@Composable
private fun PageInvite(
    title: String,
    text: String,
    agent: String?,
    onCreate: () -> Unit,
) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .widthIn(max = 360.dp)
                .frame(1.dp, Palette.border, Palette.background.copy(alpha = 0.85f))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BasicText(title, style = Mono.copy(color = Palette.accent))
            BasicText(text, style = Mono)
            Column(Modifier.offset(x = (-8).dp)) {
                BracketAction(createWithLabel(agent), Palette.accent, onClick = onCreate)
            }
        }
    }
}

@Composable
internal fun createWithLabel(agent: String?): String =
    agent?.let { stringResource(R.string.home_create_with, it.lowercase()) } ?: stringResource(R.string.home_create_with_an_agent)

internal fun barClearance(
    bar: Int,
    gap: Int,
    edge: Int,
    shown: Boolean,
    top: Boolean,
    strip: Boolean,
): Pair<Int, Int> {
    val bottomEdge = if (strip) edge else edge - gap
    return when {
        !shown -> 0 to bottomEdge
        top -> bar - edge + gap to bottomEdge
        else -> 0 to bar
    }
}

internal fun pagerPages(
    pages: List<Int>,
    lastEmpty: Boolean,
    emptyPageLeft: Boolean,
    emptyPageRight: Boolean,
): List<Int> {
    val withFace = if (emptyPageLeft) listOf(minOf(pages.first(), FACE_PAGE + 1) - 1) + pages else pages
    return if (!emptyPageRight || lastEmpty) withFace else withFace + (withFace.last() + 1)
}

internal fun homePageIn(
    pages: List<Int>,
    wanted: Int,
): Int = pages.firstOrNull { it >= wanted } ?: pages.last()

internal fun slotsOf(
    pages: List<Int>,
    per: Int,
    full: (Int) -> Boolean,
): List<List<Int>> {
    if (per == 1) return pages.map { listOf(it) }
    val slots = ArrayList<List<Int>>()
    var i = 0
    while (i < pages.size) {
        val page = pages[i]
        val next = pages.getOrNull(i + 1)
        slots +=
            when {
                full(page) -> listOf(page)
                next == null -> listOf(page, page + 1)
                full(next) -> listOf(page)
                else -> listOf(page, next).also { i++ }
            }
        i++
    }
    return slots
}

internal fun barShift(
    full: List<Boolean>,
    position: Float,
): Float {
    val left = kotlin.math.floor(position).toInt()
    val f = position - left
    val leftFull = full.getOrElse(left) { false }
    val rightFull = full.getOrElse(left + 1) { leftFull }
    return when {
        !leftFull && !rightFull -> 0f
        !leftFull -> -f
        !rightFull -> 1f - f
        else -> 1f
    }
}

@Composable
private fun OnPage(
    pager: PagerState,
    vararg keys: Any?,
    block: suspend CoroutineScope.() -> Unit,
) {
    LaunchedEffect(pager.currentPage, *keys, block = block)
}

@Composable
private fun HomeTile(
    item: HomeItem,
    placed: Modifier,
    selected: Boolean,
    runtime: Runtime,
    state: LauncherState,
    arrange: Arrange,
    turned: Boolean,
    linuxState: LinuxPhase,
) {
    val engine = runtime.widgets
    val terminals = runtime.terminals
    val density = LocalDensity.current
    val activity = LocalActivity.current
    val open: () -> Unit =
        when (item) {
            is WidgetItem -> { -> engine.tap(item.spec) }
            is NativeWidgetItem -> { -> }
            is Shortcut -> { ->
                arrange.folder = null
                runtime.open(item)
            }
            is Folder -> { -> arrange.folder = item.key }
        }
    var keyed by remember(item.key) { mutableStateOf(false) }
    val dot by remember(item, runtime) {
        derivedStateOf {
            when (item) {
                is Shortcut -> runtime.hasDot(item)
                is Folder -> item.apps.any(runtime::hasDot)
                is WidgetItem -> false
                is NativeWidgetItem -> false
            }
        }
    }
    val inside = remember(item.key) { FocusRequester() }
    val keyOpen: () -> Unit = if (item is WidgetItem && item.spec.program?.onTap == null) { { inside.requestFocus() } } else open
    val tile = placed.passesKeys(state.homeEntry).keyActivated(keyOpen, { state.editing = item.key }, inside) { keyed = it.hasFocus }
    val highlighted = selected || keyed
    when (item) {
        is WidgetItem -> {
            val instance = engine.instance(item.spec)
            val typing = instance != null && terminals.typingIn(instance)
            WidgetTile(
                spec = item.spec,
                instance = engine.instance(item.spec),
                cells = (if (item.isFace) engine.layout.grid else engine.layout.cell(item.key)?.let { it.w to it.h })?.let { (w, h) -> if (turned) h to w else w to h },
                focused = if (typing && item.isFace) selected else highlighted || typing,
                keyboard = if (typing && item.isFace) terminals.cut else 0f,
                modifier =
                    if (typing && item.isFace) {
                        tile.onGloballyPositioned { terminals.tile = it.boundsInWindow().translate(0f, terminals.lift) }
                    } else if (typing) {
                        tile
                            .onGloballyPositioned { terminals.tile = it.boundsInWindow().translate(0f, terminals.lift) }
                            .padding(bottom = with(density) { terminals.cut.toDp() })
                    } else {
                        tile
                    },
                onTap = open,
                needs = engine.missing[item.spec.file.name].orEmpty(),
                install = engine.installs[item.spec.file.name],
                onInstall = { engine.installDependencies(item.spec) },
                waitsForLinux = if (engine.waitsForLinux(item.spec)) linuxState else null,
                onInstallLinux = { state.show(SettingsPage.Linux) },
                onFix = { log -> state.withAgent(runtime, "Fix ${item.spec.name}") { fixDependenciesCommand(it, item.spec, log) } },
            )
        }
        is NativeWidgetItem -> {
            val framed = LauncherStyle.style[Style.ANDROID_WIDGET_FRAME]
            val materialColors = LauncherStyle.style[Style.ANDROID_WIDGET_COLORS]
            val binding = engine.nativeWidgets.binding(item.slot)
            val info = binding?.let { engine.nativeWidgets.info(it.hostId) }
            if (activity != null && binding != null && info != null && info.provider.flattenToString() == item.provider) {
                val holder = remember(binding.hostId) { NativeWidgetHostHolder() }
                Box(
                    modifier =
                        tile
                            .nativeWidgetChrome(framed, highlighted)
                            .then(NativeWidgetLeavingElement(holder))
                            .fillMaxSize()
                            .onSizeChanged { size ->
                                engine.nativeWidgets.updateSize(binding.hostId, (size.width / density.density).toInt(), (size.height / density.density).toInt())
                            },
                ) {
                    key(binding.hostId) {
                        AndroidView(
                            factory = { context ->
                                val frame = FrameLayout(context)
                                holder.container = frame
                                engine.nativeWidgets.view(activity, binding)?.let { host ->
                                    frame.addView(host, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                                }
                                frame
                            },
                            onRelease = { frame ->
                                if (holder.container === frame) holder.container = null
                                frame.removeAllViews()
                            },
                            modifier = Modifier.fillMaxSize(),
                            update = { frame ->
                                (frame.getChildAt(0) as? android.appwidget.AppWidgetHostView)?.let {
                                    if (materialColors) engine.nativeWidgets.updateColors(it.context, it, androidWidgetColors()) else engine.nativeWidgets.clearColors(it)
                                }
                            },
                        )
                    }
                }
            } else {
                val context = LocalContext.current
                val provider = remember(item.provider) { engine.nativeWidgets.providerInfo(item.provider) }
                val label = remember(item.provider, provider) { provider?.loadLabel(context.packageManager)?.toString() }
                Column(
                    tile
                        .nativeWidgetChrome(framed, highlighted)
                        .fillMaxSize()
                        .clickable(enabled = provider != null) { state.onBindAndroidWidget(item.slot, item.provider) }
                        .padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (provider == null) {
                        BasicText(stringResource(R.string.home_android_widget_unavailable), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Item))
                    } else {
                        if (!label.isNullOrBlank()) {
                            BasicText(label, style = Mono.copy(color = Palette.foreground, fontSize = TextSize.Item), maxLines = 2)
                            Spacer(Modifier.height(4.dp))
                        }
                        BasicText(stringResource(R.string.home_android_widget_set_up), style = Mono.copy(color = Palette.accent, fontSize = TextSize.Item))
                    }
                }
            }
        }
        is Shortcut ->
            ShortcutTile(
                shortcut = item,
                label = runtime.shortcutLabel(item),
                icon = runtime.shortcutIcon(item, LauncherStyle.monochromeIcons),
                focused = highlighted,
                modifier = tile,
                onTap = open,
                paused = runtime.androidApps.paused(item.profile),
                clone = runtime.androidApps.cloned(item.profile),
                dot = dot,
            )
        is Folder ->
            FolderTile(
                folder = item,
                icons = item.apps.take(4).map { runtime.shortcutIcon(it, LauncherStyle.monochromeIcons) },
                labels = item.apps.take(4).map { runtime.shortcutLabel(it) },
                focused = highlighted,
                modifier = tile,
                onTap = open,
                dot = dot,
            )
    }
}

private class NativeWidgetHostHolder {
    var container: FrameLayout? = null

    fun clearFocus() {
        container?.let { if (it.hasFocus()) it.clearFocus() }
    }
}

private class NativeWidgetLeavingElement(
    private val holder: NativeWidgetHostHolder,
) : ModifierNodeElement<NativeWidgetLeavingNode>() {
    override fun create() = NativeWidgetLeavingNode(holder)

    override fun update(node: NativeWidgetLeavingNode) {
        node.holder = holder
    }

    override fun equals(other: Any?) = other is NativeWidgetLeavingElement && other.holder === holder

    override fun hashCode() = System.identityHashCode(holder)
}

private class NativeWidgetLeavingNode(
    var holder: NativeWidgetHostHolder,
) : Modifier.Node() {
    override fun onDetach() {
        holder.clearFocus()
    }
}

@Composable
private fun Modifier.nativeWidgetChrome(
    framed: Boolean,
    focused: Boolean,
): Modifier =
    when {
        framed -> tile(focused)
        focused -> frame(LauncherStyle.focusWidth, LauncherStyle.focusBorder)
        else -> this
    }

private fun androidWidgetColors(): Map<String, Int> {
    val tones = listOf(0, 10, 50) + (100..1000 step 100)
    val schemes =
        listOf(
            "accent1" to Palette.accent.toArgb(),
            "accent2" to Palette.surface.toArgb(),
            "accent3" to Palette.muted.toArgb(),
            "neutral1" to Palette.foreground.toArgb(),
            "neutral2" to Palette.muted.toArgb(),
        )
    val background = Palette.background.toArgb()
    val foreground = Palette.foreground.toArgb()
    val dark = ColorUtils.calculateLuminance(background) < ColorUtils.calculateLuminance(foreground)
    val low = if (dark) foreground else background
    val high = if (dark) background else foreground
    return buildMap {
        for ((scheme, middle) in schemes) {
            for (tone in tones) {
                val ratio = tone / 1000f
                val color =
                    if (ratio <= 0.5f) {
                        ColorUtils.blendARGB(low, middle, ratio * 2f)
                    } else {
                        ColorUtils.blendARGB(middle, high, (ratio - 0.5f) * 2f)
                    }
                put("system_${scheme}_$tone", color)
            }
        }
    }
}

enum class LinuxPhase {
    Checking,
    Installing,
    Installed,

    Stopped,

    Absent,
}

@Composable
fun linuxPhase(runtime: Runtime): LinuxPhase {
    val bootstrap = runtime.bootstrap
    val phases = remember(bootstrap) { bootstrap.state.phases() }
    val initial = remember(bootstrap) { linuxPhase(bootstrap.state.value) }
    return phases.collectAsState(initial).value.stopped(runtime.linuxStopped)
}

internal fun LinuxPhase.stopped(stopped: Boolean) = if (stopped && this == LinuxPhase.Installed) LinuxPhase.Stopped else this

internal fun Flow<LinuxState>.phases(): Flow<LinuxPhase> = map(::linuxPhase).distinctUntilChanged()

private fun linuxPhase(state: LinuxState) =
    when (state) {
        LinuxState.Checking -> LinuxPhase.Checking
        is LinuxState.Installing -> LinuxPhase.Installing
        LinuxState.Installed -> LinuxPhase.Installed
        LinuxState.NotInstalled, is LinuxState.Failed, LinuxState.Removing -> LinuxPhase.Absent
    }
