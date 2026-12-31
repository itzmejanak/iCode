package dev.icode.mobile.ui.screens.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

// What a settings page shares with others: Android's own pages it opens and comes back from.

/** iCode's own App info: restricted settings, and permissions asked for too often to ask again. */
internal fun Context.openAppInfo() =
    openFirst(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)), Intent(Settings.ACTION_SETTINGS))

/** Starts the first of [pages] this phone has. */
internal fun Context.openFirst(vararg pages: Intent) {
    for (page in pages) {
        try {
            startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: ActivityNotFoundException) {
            // This phone lacks the page; try the next.
        }
    }
}

/** [refresh] each time the page comes back to the front: from Android's settings, or Shizuku. */
@Composable
internal fun RefreshOnResume(refresh: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
}
