package dev.icode.mobile.capture

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.view.PixelCopy
import android.view.View
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.annotation.RequiresApi
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A page as iCode itself draws it, its menus too. What other apps show over it — a pear, a notification — is never in a
 * picture that everyone can see. tools/capture-screens.py asks for it ([ACTION]; only the shell may) and then reads [FILE]:
 * width and height, then the pixels.
 */
internal object CapturePicture {
    private const val ACTION = "dev.icode.mobile.PICTURE"
    private const val FILE = "picture"

    fun offer(activity: ComponentActivity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        val asked = object : BroadcastReceiver() {
            @SuppressLint("NewApi")
            override fun onReceive(context: Context, intent: Intent) {
                val done = goAsync()
                take(activity, done::finish)
            }
        }
        activity.registerReceiver(asked, IntentFilter(ACTION), Manifest.permission.DUMP, null, Context.RECEIVER_EXPORTED)
        activity.lifecycle.addObserver(LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_DESTROY) activity.unregisterReceiver(asked) })
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun take(activity: ComponentActivity, done: () -> Unit) {
        val windows = WindowInspector.getGlobalWindowViews().filter { it.isShown && it.windowVisibility == View.VISIBLE && it.window.type < WindowManager.LayoutParams.FIRST_SYSTEM_WINDOW }
        val page = activity.window.decorView
        val whole = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
        add(windows.iterator(), Canvas(whole), activity) {
            val pixels = ByteBuffer.allocate(8 + whole.byteCount).order(ByteOrder.LITTLE_ENDIAN).putInt(whole.width).putInt(whole.height)
            whole.copyPixelsToBuffer(pixels)
            File(activity.cacheDir, FILE).writeBytes(pixels.array())
            done()
        }
    }

    /** One window over the other, each where it stands and as dark around it as it asks for. */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun add(windows: Iterator<View>, onto: Canvas, activity: ComponentActivity, done: () -> Unit) {
        if (!windows.hasNext()) return done()
        val view = windows.next()
        PixelCopy.request(PixelCopy.Request.Builder.ofWindow(view).build(), activity.mainExecutor) { copied ->
            if (copied.status == PixelCopy.SUCCESS) {
                if (view.window.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0) onto.drawColor(Color.argb(view.window.dimAmount, 0f, 0f, 0f))
                val at = IntArray(2).also(view::getLocationOnScreen)
                onto.drawBitmap(copied.bitmap, at[0].toFloat(), at[1].toFloat(), null)
            }
            add(windows, onto, activity, done)
        }
    }

    private val View.window get() = layoutParams as WindowManager.LayoutParams
}
