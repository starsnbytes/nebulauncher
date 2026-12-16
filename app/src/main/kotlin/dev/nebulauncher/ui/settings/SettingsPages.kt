package dev.nebulauncher.ui.settings

import dev.nebulauncher.widgets.lang.OwlKind
import dev.nebulauncher.widgets.checkSecretsCommand
import dev.nebulauncher.widgets.publishWidgetCommand
import dev.nebulauncher.widgets.WidgetSpec
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Modifier
import dev.nebulauncher.Runtime
import dev.nebulauncher.linux.LinuxState
import dev.nebulauncher.ui.LocalPanelBack
import dev.nebulauncher.ui.Palette
import dev.nebulauncher.ui.home.GesturesScreen
import dev.nebulauncher.ui.home.PagesScreen
import dev.nebulauncher.ui.store.ShareWidgetScreen
import dev.nebulauncher.ui.store.StoreScreen

enum class SettingsPage {
    Settings,
    Style,

    Pages,

    Agents,
    Store,

    FaceStore,

    AppStore,
    Packages,

    Linux,
    Licenses,
    Gestures,

    Permissions,

    Computers,

    PanelStore,
}

fun SnapshotStateList<SettingsPage>.push(page: SettingsPage) {
    val at = indexOf(page)
    if (at >= 0) removeRange(at + 1, size) else add(page)
}

fun SnapshotStateList<SettingsPage>.pop(page: SettingsPage) {
    val at = indexOf(page)
    if (at >= 0) removeRange(at, size)
}

@Composable
fun SettingsPages(
    runtime: Runtime,
    stack: SnapshotStateList<SettingsPage>,
    homePage: Int,
    onClose: () -> Unit,
) {
    val close = { page: SettingsPage -> if (stack.indexOf(page) == 0) onClose() else stack.pop(page) }
    // Compose runs the back handlers added later first: the screens' own (a store page, a license).
    BackHandler(enabled = stack.isNotEmpty()) { close(stack.last()) }
    Box(Modifier.fillMaxSize().background(Palette.background)) {
        stack.toList().forEachIndexed { i, page ->
            key(page) {
                CompositionLocalProvider(LocalPanelBack provides if (i == 0) null else ({ close(page) })) {
                    SettingsPage(runtime, page, stack, homePage, onDismiss = { close(page) })
                }
            }
        }
    }
}

@Composable
private fun SettingsPage(
    runtime: Runtime,
    page: SettingsPage,
    stack: SnapshotStateList<SettingsPage>,
    homePage: Int,
    onDismiss: () -> Unit,
) {
    val close = onDismiss
    val linuxInstalled = runtime.bootstrap.state.collectAsState().value == LinuxState.Installed && !runtime.linuxStopped

    fun agent(
        title: String,
        command: (String) -> String,
    ) {
        val agent = runtime.agents.default ?: return stack.push(SettingsPage.Agents)
        runtime.terminal(command(agent.bin), title, agent)
    }

    when (page) {
        SettingsPage.Settings ->
            SettingsScreen(
                runtime,
                onDismiss = close,
                onStyle = { stack.push(SettingsPage.Style) },
                onPages = { stack.push(SettingsPage.Pages) },
                onAgents = { stack.push(SettingsPage.Agents) },
                onPackages = { stack.push(SettingsPage.Packages) },
                onLinux = { stack.push(SettingsPage.Linux) },
                onLicenses = { stack.push(SettingsPage.Licenses) },
                onGestures = { stack.push(SettingsPage.Gestures) },
                onPermissions = { stack.push(SettingsPage.Permissions) },
                onComputers = { stack.push(SettingsPage.Computers) },
            )
        SettingsPage.Style -> StyleScreen(runtime, onDismiss = close, onAgent = ::agent)
        SettingsPage.Pages -> {
            var sharing by remember { mutableStateOf<WidgetSpec?>(null) }
            PagesScreen(runtime, onDismiss = close, onAgent = ::agent, onShare = { sharing = it })
            sharing?.let { spec -> ShareOwl(runtime, spec, ::agent) { sharing = null } }
        }
        SettingsPage.Agents ->
            if (!linuxInstalled) {
                LinuxScreen(runtime, onDismiss = close)
            } else {
                AgentsScreen(
                    runtime,
                    onDismiss = close,
                    onOpen = { agent ->
                        close()
                        runtime.terminal(agent.command, agent.name, agent)
                    },
                )
            }
        SettingsPage.Store -> StoreScreen(runtime.widgets, runtime.agents.installed, homePage, runtime.presets.picked, onDismiss = close, onOpenApp = runtime::openOwlApp, gestures = runtime.gestures)
        SettingsPage.FaceStore -> StoreScreen(runtime.widgets, runtime.agents.installed, homePage, runtime.presets.picked, onDismiss = close, initialKind = OwlKind.Face, onOpenApp = runtime::openOwlApp, gestures = runtime.gestures)
        SettingsPage.AppStore -> StoreScreen(runtime.widgets, runtime.agents.installed, homePage, runtime.presets.picked, onDismiss = close, initialKind = OwlKind.App, onOpenApp = runtime::openOwlApp, gestures = runtime.gestures)
        SettingsPage.PanelStore -> StoreScreen(runtime.widgets, runtime.agents.installed, homePage, runtime.presets.picked, onDismiss = close, initialKind = OwlKind.Panel, onOpenApp = runtime::openOwlApp, gestures = runtime.gestures)
        SettingsPage.Packages -> PackagesScreen(runtime, onDismiss = close)
        SettingsPage.Linux -> LinuxScreen(runtime, onDismiss = close)
        SettingsPage.Licenses -> LicensesScreen(onDismiss = close)
        SettingsPage.Gestures -> {
            var sharing by remember { mutableStateOf<WidgetSpec?>(null) }
            GesturesScreen(runtime, onDismiss = close, onAgent = ::agent, onStore = { stack.push(SettingsPage.PanelStore) }, onShare = { sharing = it })
            sharing?.let { spec -> ShareOwl(runtime, spec, ::agent) { sharing = null } }
        }
        SettingsPage.Permissions -> PermissionsScreen(runtime, onDismiss = close)
        SettingsPage.Computers -> LinkedComputersScreen(runtime, onDismiss = close, onLinux = { stack.push(SettingsPage.Linux) })
    }
}

@Composable
private fun ShareOwl(
    runtime: Runtime,
    spec: WidgetSpec,
    agent: (title: String, command: (String) -> String) -> Unit,
    onDone: () -> Unit,
) {
    ShareWidgetScreen(
        spec,
        onPublish =
            if (runtime.widgets.isOwnWidget(spec)) {
                {
                    onDone()
                    agent("Publish ${spec.name}") { publishWidgetCommand(it, spec) }
                }
            } else {
                null
            },
        onCheck = {
            onDone()
            agent("Check ${spec.name}") { checkSecretsCommand(it, spec) }
        },
        onDismiss = onDone,
    )
}
