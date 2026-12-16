package dev.nebulauncher.ui.settings

import dev.nebulauncher.ui.LocalPanelScrollEnd
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.nebulauncher.Runtime
import dev.nebulauncher.R
import dev.nebulauncher.linux.JobState
import dev.nebulauncher.linux.Package
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import dev.nebulauncher.ui.BracketAction
import dev.nebulauncher.ui.JobLog
import dev.nebulauncher.ui.Mono
import dev.nebulauncher.ui.OverlayPanel
import dev.nebulauncher.ui.Palette
import dev.nebulauncher.ui.ReadingWidth
import dev.nebulauncher.ui.TextSize
import dev.nebulauncher.ui.card
import dev.nebulauncher.linux.PROTECTED_PACKAGES
import dev.nebulauncher.ui.home.SearchField
import dev.nebulauncher.ui.passesKeys
import dev.nebulauncher.ui.takesPassedKeys

@Composable
fun PackagesScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
) {
    val pacman = runtime.pacman
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    val revision = pacman.revision.intValue
    val loaded by produceState<Pair<String, List<Package>>?>(null, query, revision) {
        val q = query.trim()
        if (q.isNotEmpty()) delay(350)
        value = q to (if (q.isEmpty()) pacman.installed() else pacman.search(q))
    }
    val searching = loaded?.first != query.trim()

    fun act(block: suspend () -> Boolean) {
        scope.launch { if (block()) runtime.refreshApps() }
    }

    OverlayPanel(stringResource(R.string.packages_title), onDismiss, contentWidth = ReadingWidth, scrollsUnderBars = true) {
        SearchField(query, onChange = { query = it }, onGo = {}, placeholder = stringResource(R.string.packages_search))
        BasicText(
            stringResource(R.string.packages_intro),
            Modifier.padding(vertical = 8.dp),
            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
        )
        val list = loaded?.second.orEmpty()
        val status =
            when {
                searching -> stringResource(if (query.isBlank()) R.string.packages_loading else R.string.packages_searching)
                query.isBlank() -> stringResource(R.string.packages_installed, list.size)
                list.isEmpty() -> stringResource(R.string.packages_none)
                else -> pluralStringResource(R.plurals.packages_results, list.size, list.size)
            }
        BasicText(status, Modifier.padding(bottom = 6.dp), style = Mono.copy(color = Palette.muted))
        LazyColumn(contentPadding = LocalPanelScrollEnd.current, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // pacman lists a package in two repos (one the user added) twice.
            items(list, key = { "${it.repo}/${it.name}" }) { pkg ->
                PackageRow(
                    pkg = pkg,
                    core = pkg.name in PROTECTED_PACKAGES,
                    state = pacman.states[pkg.name] ?: JobState.Idle,
                    onInstall = { act { pacman.install(pkg) } },
                    onRemove = { act { pacman.remove(pkg.name) } },
                )
            }
        }
    }
}

@Composable
private fun PackageRow(
    pkg: Package,
    core: Boolean,
    state: JobState,
    onInstall: () -> Unit,
    onRemove: () -> Unit,
) {
    var confirming by remember(pkg.name, pkg.installed) { mutableStateOf(false) }
    Column(
        Modifier.card(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    BasicText(pkg.name, style = Mono.copy(fontSize = TextSize.Item))
                    Spacer(Modifier.padding(start = 8.dp))
                    BasicText(
                        listOfNotNull(pkg.repo, pkg.version).joinToString(" "),
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                        maxLines = 1,
                    )
                }
                if (pkg.description.isNotEmpty()) {
                    BasicText(pkg.description, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 2)
                }
            }
            val confirm = remember { FocusRequester() }
            when {
                state is JobState.Working -> BasicText(stringResource(R.string.linux_job_working, stringResource(state.action)), style = Mono.copy(color = Palette.accent))
                pkg.installed && core -> BasicText(stringResource(R.string.packages_required), Modifier.padding(horizontal = 8.dp), style = Mono.copy(color = Palette.muted))
                pkg.installed && confirming -> BracketAction(stringResource(R.string.packages_confirm), Palette.red, Modifier.focusRequester(confirm).passesKeys(), onRemove)
                pkg.installed -> BracketAction(stringResource(R.string.packages_remove), Palette.red, Modifier.takesPassedKeys().passesKeys(confirm)) { confirming = true }
                else -> BracketAction(stringResource(R.string.packages_install), Palette.accent, Modifier.takesPassedKeys().passesKeys(), onInstall)
            }
        }
        JobLog(state)
    }
}
