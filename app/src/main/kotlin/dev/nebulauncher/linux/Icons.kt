package dev.nebulauncher.linux

import android.content.Context
import dev.nebulauncher.upgrade.Managed
import dev.nebulauncher.upgrade.Policy
import java.io.File

fun bundledIcon(name: String) = "nebulauncher-$name"

fun bundledIcons(
    context: Context,
    home: File,
): List<Managed> {
    val dir = File(home, ".local/share/icons/hicolor/256x256/apps")
    return context.assets.list("icons").orEmpty().filter { it.endsWith(".png") }.map { asset ->
        Managed.asset(context, "icons/$asset", File(dir, "${bundledIcon(asset.removeSuffix(".png"))}.png"), Policy.Owned)
    }
}
