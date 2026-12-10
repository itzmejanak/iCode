package dev.icode.mobile.ui.phone

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.icode.mobile.data.workspace.ICodeProcess
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.screens.tools.DraftFile
import dev.icode.mobile.ui.screens.tools.rememberAssistantPickers

/**
 * Where the floating panel's photos, files and camera are picked (docs/voice-and-phone-control.md): the
 * phone's pickers answer only an activity, so this one, with no view of its own, runs the chat page's
 * own pickers ([rememberAssistantPickers]) and hands what was picked — or nothing — to the panel. In a
 * task of its own, so iCode does not come forward under it.
 */
class PhonePickActivity : ComponentActivity() {
    /** The pickers it runs. */
    internal enum class Pick { Photos, Files, Camera }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val gateway = ICodeProcess.attach(this)
        val pick = Pick.entries.firstOrNull { it.name == intent.getStringExtra(PICK) }
        if (pick == null) return done(emptyList())
        setContent {
            CompositionLocalProvider(LocalICodeGateway provides gateway) {
                val pickers = rememberAssistantPickers(onPicked = ::done, onNone = { done(emptyList()) })
                // Opened once: brought back after a configuration change, its picker is still open.
                var opened by rememberSaveable { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    if (opened) return@LaunchedEffect
                    opened = true
                    when (pick) {
                        Pick.Photos -> pickers.photos()
                        Pick.Files -> pickers.files()
                        Pick.Camera -> pickers.camera?.invoke() ?: done(emptyList())
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) answer(emptyList())
        super.onDestroy()
        ICodeProcess.detach()
    }

    private fun done(files: List<DraftFile>) {
        answer(files)
        finish()
    }

    internal companion object {
        private const val PICK = "pick"

        /** What the panel waits on: one pick at a time, on the main thread. */
        private var waiting: ((List<DraftFile>) -> Unit)? = null

        /** [pick] started over the panel, from the phone service; [then] has what was picked, empty for nothing. */
        fun start(context: Context, pick: Pick, then: (List<DraftFile>) -> Unit) {
            waiting = then
            val intent = Intent(context, PhonePickActivity::class.java).putExtra(PICK, pick.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }.onFailure { answer(emptyList()) }
        }

        private fun answer(files: List<DraftFile>) {
            waiting?.invoke(files)
            waiting = null
        }
    }
}
