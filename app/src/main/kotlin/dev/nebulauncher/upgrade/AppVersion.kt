package dev.nebulauncher.upgrade

import android.content.Context

private var cached: String? = null

fun appStamp(context: Context): String =
    cached ?: context.packageManager.getPackageInfo(context.packageName, 0).let { "${it.longVersionCode}-${it.lastUpdateTime}" }.also { cached = it }
