package dev.icode.mobile.ui.phone

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Non-exported translucent host activity for `phone_media` SAF document selection (persisting read
 * URI grants) and API-scoped runtime media permission requests.
 */
class PhoneDocumentPickActivity : ComponentActivity() {
    private val openDoc = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        deliverUri(uri)
        finish()
    }

    private val requestPerms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        deliverPerms(result)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        when (intent.getStringExtra(EXTRA_MODE)) {
            MODE_PICK_DOC -> openDoc.launch(arrayOf(intent.getStringExtra(EXTRA_MIME).orEmpty().ifBlank { "*/*" }))
            MODE_PERMS -> {
                val perms: Array<String> = intent.getStringArrayExtra(EXTRA_PERMS)?.filterNotNull()?.toTypedArray() ?: emptyArray()
                if (perms.isEmpty()) { deliverPerms(emptyMap()); finish() } else requestPerms.launch(perms)
            }
            else -> { deliverUri(null); deliverPerms(emptyMap()); finish() }
        }
    }

    override fun onDestroy() {
        if (isFinishing) { deliverUri(null); deliverPerms(emptyMap()) }
        super.onDestroy()
    }

    internal companion object {
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_MIME = "mime"
        private const val EXTRA_PERMS = "perms"
        private const val MODE_PICK_DOC = "pick_doc"
        private const val MODE_PERMS = "perms"

        private var waitingUri: ((Uri?) -> Unit)? = null
        private var waitingPerms: ((Map<String, Boolean>) -> Unit)? = null

        suspend fun pickDocument(context: Context, mimeType: String): Uri? = suspendCancellableCoroutine { cont ->
            waitingUri = { uri -> if (cont.isActive) cont.resume(uri) }
            cont.invokeOnCancellation { waitingUri = null }
            val intent = Intent(context, PhoneDocumentPickActivity::class.java)
                .putExtra(EXTRA_MODE, MODE_PICK_DOC)
                .putExtra(EXTRA_MIME, mimeType)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }.onFailure { deliverUri(null) }
        }

        suspend fun requestPermissions(context: Context, permissions: Array<String>): Map<String, Boolean> =
            suspendCancellableCoroutine { cont ->
                waitingPerms = { map -> if (cont.isActive) cont.resume(map) }
                cont.invokeOnCancellation { waitingPerms = null }
                val intent = Intent(context, PhoneDocumentPickActivity::class.java)
                    .putExtra(EXTRA_MODE, MODE_PERMS)
                    .putExtra(EXTRA_PERMS, permissions)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(intent) }.onFailure { deliverPerms(emptyMap()) }
            }

        private fun deliverUri(uri: Uri?) { val cb = waitingUri; waitingUri = null; cb?.invoke(uri) }
        private fun deliverPerms(result: Map<String, Boolean>) { val cb = waitingPerms; waitingPerms = null; cb?.invoke(result) }
    }
}
