package dev.icode.mobile.ui.terminal

import android.content.Context
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import com.termux.view.TerminalView

/**
 * Focus and IME host wrapping Termux's `final` [TerminalView] so iCode can advertise rich-content
 * MIME types (`EditorInfoCompat.setContentMimeTypes`) and wrap `InputConnectionCompat` without
 * forking Termux (#57). Delegates every key event and `InputConnection` call straight to [terminal]
 * while keeping [terminal] focusable for Termux's own long-press text selection mode.
 */
internal class TerminalInputHost(context: Context) : FrameLayout(context) {
    val terminal: TerminalView = TerminalView(context, null)

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        terminal.isFocusable = true
        terminal.isFocusableInTouchMode = true
        addView(terminal, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun onCheckIsTextEditor(): Boolean = terminal.onCheckIsTextEditor()

    /** Registers [onClip] for keyboard `commitContent`, drag-and-drop, and rich-content paste (#57). */
    fun installPasteReceiver(onClip: (android.content.ClipData) -> Boolean) {
        ViewCompat.setOnReceiveContentListener(this, PASTE_MIME_TYPES) { _, payload ->
            if (onClip(payload.clip)) null else payload
        }
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val base = terminal.onCreateInputConnection(outAttrs) ?: return null
        val mimeTypes = ViewCompat.getOnReceiveContentMimeTypes(this) ?: return base
        // Termux uses TYPE_TEXT_VARIATION_VISIBLE_PASSWORD to suppress suggestions, which makes Gboard
        // load PasswordIme and reject image pasting ("does not support image pasting here") even when
        // contentMimeTypes advertises image/* (#57). Keep no-suggestions and no-learning without password flag.
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            InputType.TYPE_TEXT_VARIATION_FILTER
        outAttrs.imeOptions = outAttrs.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        EditorInfoCompat.setContentMimeTypes(outAttrs, mimeTypes)
        return InputConnectionCompat.createWrapper(this, base, outAttrs)
    }

    override fun onKeyPreIme(keyCode: Int, event: KeyEvent): Boolean =
        terminal.onKeyPreIme(keyCode, event) || super.onKeyPreIme(keyCode, event)

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        terminal.onKeyDown(keyCode, event) || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        terminal.onKeyUp(keyCode, event) || super.onKeyUp(keyCode, event)

    @Suppress("DEPRECATION")
    override fun onKeyMultiple(keyCode: Int, repeatCount: Int, event: KeyEvent): Boolean =
        terminal.onKeyMultiple(keyCode, repeatCount, event) || super.onKeyMultiple(keyCode, repeatCount, event)

    internal companion object {
        val PASTE_MIME_TYPES = arrayOf("image/*", "video/*", "audio/*", "application/*", "text/*")
    }
}
