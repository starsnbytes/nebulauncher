package dev.nebulauncher.linux

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.InputStream

fun openFifoOrRemove(file: File): InputStream? {
    val fd =
        try {
            Os.open(file.path, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW, 0)
        } catch (e: ErrnoException) {
            if (e.errno != OsConstants.ELOOP) throw e
            null
        }
    try {
        if (fd != null && OsConstants.S_ISFIFO(Os.fstat(fd).st_mode)) return ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(fd))
    } finally {
        fd?.let(Os::close)
    }
    deleteWithoutFollowing(file)
    return null
}
