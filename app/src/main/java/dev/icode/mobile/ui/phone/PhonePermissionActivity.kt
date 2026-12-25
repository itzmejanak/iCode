package dev.icode.mobile.ui.phone

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.icode.mobile.data.phone.PhoneForegroundService
import dev.icode.mobile.data.workspace.ICodeProcess
import dev.icode.mobile.domain.ICodeEffect
import dev.icode.mobile.domain.SystemPermission
import dev.icode.mobile.ui.rememberSystemPrompts
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Transparent host activity for on-demand Android permissions requested while iCode is in the
 * background (Issue #73). Mirrors [PhonePickActivity]: runs in its own task with no UI of its own,
 * reuses [rememberSystemPrompts] so every permission behaves identically to in-app prompts, and
 * upgrades [PhoneForegroundService] microphone eligibility while foregrounded before returning
 * straight back to the user's current app and floating panel.
 */
class PhonePermissionActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val gateway = ICodeProcess.attach(this)
        val permission = SystemPermission.entries.firstOrNull { it.name == intent.getStringExtra(PERMISSION) }
        if (permission == null) return done(false)
        val settingsOnly = intent.getBooleanExtra(SETTINGS_ONLY, false)
        setContent {
            val prompts = rememberSystemPrompts(gateway)
            var opened by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(permission, settingsOnly) {
                // Subscribe synchronously before launching so already-granted or fast answers cannot race.
                val resolved = async(start = CoroutineStart.UNDISPATCHED) {
                    gateway.effects.first {
                        it is ICodeEffect.SystemPermissionResolved && it.permission == permission
                    } as ICodeEffect.SystemPermissionResolved
                }
                if (!opened) {
                    opened = true
                    if (settingsOnly) prompts.openSettingsForResult(permission) else prompts.request(permission)
                }
                val answer = resolved.await()
                if (permission == SystemPermission.Microphone && answer.granted && gateway.snapshot.value.phone.bubble) {
                    PhoneForegroundService.start(this@PhonePermissionActivity, microphone = true)
                    withTimeoutOrNull(MIC_ACQUIRE_MILLIS) { PhoneForegroundService.microphone.first { it } }
                }
                done(answer.granted)
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) answer(false)
        super.onDestroy()
        ICodeProcess.detach()
    }

    private fun done(granted: Boolean) {
        answer(granted)
        finish()
    }

    internal companion object {
        private const val PERMISSION = "permission"
        private const val SETTINGS_ONLY = "settings_only"
        private const val MIC_ACQUIRE_MILLIS = 600L

        /** One floating permission request at a time, on the main thread. */
        private var waiting: ((Boolean) -> Unit)? = null

        fun start(context: Context, permission: SystemPermission, settingsOnly: Boolean = false, then: (Boolean) -> Unit) {
            waiting = then
            val intent = Intent(context, PhonePermissionActivity::class.java)
                .putExtra(PERMISSION, permission.name)
                .putExtra(SETTINGS_ONLY, settingsOnly)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }.onFailure { answer(false) }
        }

        private fun answer(granted: Boolean) {
            waiting?.invoke(granted)
            waiting = null
        }
    }
}
