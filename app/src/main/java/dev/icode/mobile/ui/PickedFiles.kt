package dev.icode.mobile.ui

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Keeps [picked], a file the user chose in one of Android's pickers, readable after iCode was closed. A message or a
 * report that is not sent yet is kept with its files, while the picker's own grant ends with the app (#102). A file that
 * cannot be kept is still readable now.
 */
internal fun Context.keepReadable(picked: Uri) {
    runCatching { contentResolver.takePersistableUriPermission(picked, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
}
