package dev.nebulauncher.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.nebulauncher.R
import dev.nebulauncher.linux.AppRemoval
import dev.nebulauncher.linux.LinuxApp
import dev.nebulauncher.ui.ConfirmDialog

@Composable
internal fun UninstallLinuxDialog(
    app: LinuxApp,
    removal: AppRemoval,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val entryOnly = removal is AppRemoval.Entry
    ConfirmDialog(
        stringResource(if (entryOnly) R.string.shared_remove_confirm else R.string.shared_uninstall_confirm, app.name),
        when (removal) {
            is AppRemoval.Package -> stringResource(R.string.linux_app_removes_package, removal.name)
            is AppRemoval.Program -> stringResource(R.string.linux_app_deletes_file, removal.guestPath)
            is AppRemoval.Entry -> stringResource(R.string.linux_app_deletes_file, "~/.local/share/applications/${removal.file.name}")
        },
        stringResource(if (entryOnly) R.string.shared_remove else R.string.shared_uninstall),
        onDismiss,
        onConfirm = onConfirm,
    )
}
