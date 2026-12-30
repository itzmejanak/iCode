package dev.icode.mobile.ui.phone

import android.app.Activity
import android.content.Context
import android.view.WindowManager
import dev.icode.mobile.data.phone.PhoneService

/**
 * Who holds the pear's windows — the bubble, its words, the panel, the target it is dragged to
 * (docs/voice-and-phone-control.md). While phone control is on it is [phone], the accessibility service:
 * over every app, with the glow, the cursor and pictures of the screen. Else it is iCode's own screen, over
 * iCode alone, with none of those and no permission to ask for. The windows themselves are the same.
 */
internal class PearHost private constructor(val context: Context, val phone: PhoneService?, val windowType: Int) {
    constructor(service: PhoneService) : this(service, service, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)

    /** A window of an activity's own type stands over it, takes the keyboard and goes with it. */
    constructor(screen: Activity) : this(screen, null, WindowManager.LayoutParams.TYPE_APPLICATION)

    /** The context's own: an activity's gives its windows its token. */
    val windows: WindowManager = context.getSystemService(WindowManager::class.java)
}
