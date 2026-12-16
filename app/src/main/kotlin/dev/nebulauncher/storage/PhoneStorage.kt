package dev.nebulauncher.storage

import android.annotation.SuppressLint
import android.os.Build
import android.os.Environment
import java.io.File

/**
 * Android shows an app without the storage permission only the files it made in shared storage itself, and lets it
 * make them only where they belong (any file in Download and Documents, pictures in Pictures and DCIM, …). Android 10
 * gives it no path into it at all.
 */
object PhoneStorage {
    @SuppressLint("SdCardPath")
    const val GUEST = "/sdcard"

    fun supported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    val root: File get() = Environment.getExternalStorageDirectory()
}
