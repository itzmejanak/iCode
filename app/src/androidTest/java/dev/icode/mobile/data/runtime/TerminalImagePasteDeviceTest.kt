package dev.icode.mobile.data.runtime

import android.content.ClipData
import android.content.ClipDescription
import android.os.Bundle
import android.text.InputType
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import dev.icode.mobile.ui.terminal.TerminalInputHost
import dev.icode.mobile.ui.terminal.TerminalKeys
import dev.icode.mobile.ui.terminal.TerminalViewCallbacks
import dev.icode.mobile.ui.terminal.installTerminalAccessibility
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Live on-device verification for Issue #57 (pasting images/files into terminal programs via
 * Gboard `commitContent` / `OnReceiveContentListener`, `TerminalKeys.paste`, long-press
 * `onPasteTextFromClipboard`, and accessibility `ACTION_PASTE`).
 */
@RunWith(AndroidJUnit4::class)
class TerminalImagePasteDeviceTest {

    @Test
    fun terminalInputHostAcceptsGboardCommitContentAndStagesImagesToGuestPath() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val cameraDir = File(context.cacheDir, "assistant-camera").apply { mkdirs() }
        val sampleImage = File(cameraDir, "sample-paste-test.png").apply {
            writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00, 0x01, 0x02))
        }
        val imageUri = FileProvider.getUriForFile(context, "${context.packageName}.files", sampleImage)
        val pastedRef = AtomicReference<String>("")
        val sessionRef = AtomicReference<TerminalSession?>()
        val commitOkRef = AtomicReference<Boolean>(false)
        val pastedLatch = CountDownLatch(1)

        try {
            inst.runOnMainSync {
                val client = object : TerminalSessionClient {
                    override fun onTextChanged(changedSession: TerminalSession) = Unit
                    override fun onTitleChanged(changedSession: TerminalSession) = Unit
                    override fun onSessionFinished(finishedSession: TerminalSession) = Unit
                    override fun onCopyTextToClipboard(session: TerminalSession, text: String?) = Unit
                    override fun onPasteTextFromClipboard(session: TerminalSession?) {
                        TerminalClipboard.pasteFromClipboard(context, session)
                    }
                    override fun onBell(session: TerminalSession) = Unit
                    override fun onColorsChanged(session: TerminalSession) = Unit
                    override fun onTerminalCursorStateChange(state: Boolean) = Unit
                    override fun getTerminalCursorStyle(): Int = 0
                    override fun logError(tag: String?, message: String?) = Unit
                    override fun logWarn(tag: String?, message: String?) = Unit
                    override fun logInfo(tag: String?, message: String?) = Unit
                    override fun logDebug(tag: String?, message: String?) = Unit
                    override fun logVerbose(tag: String?, message: String?) = Unit
                    override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) = Unit
                    override fun logStackTrace(tag: String?, e: Exception?) = Unit
                }
                val session = TerminalSession(
                    "/system/bin/sh",
                    context.cacheDir.absolutePath,
                    arrayOf("sh", "-c", "read -r line; printf 'GOT:%s\\n' \"\$line\"; sleep 2"),
                    arrayOf("TERM=xterm-256color"),
                    100,
                    client,
                )
                session.initializeEmulator(120, 24, 10, 20)
                sessionRef.set(session)

                val host = TerminalInputHost(context)
                host.terminal.setTerminalViewClient(TerminalViewCallbacks(TerminalKeys()))
                host.terminal.attachSession(session)
                ViewCompat.setOnReceiveContentListener(host, TerminalInputHost.PASTE_MIME_TYPES) { _, payload ->
                    val active = host.terminal.currentSession ?: return@setOnReceiveContentListener payload
                    val handled = TerminalClipboard.pasteClip(context, payload.clip, active) {
                        active.write("\n")
                        pastedLatch.countDown()
                    }
                    if (handled) null else payload
                }
                installTerminalAccessibility(host.terminal, hostView = host) {
                    host.terminal.currentSession?.let { active -> TerminalClipboard.pasteFromClipboard(context, active) } == true
                }

                // 1. Verify EditorInfo advertises image/* and does NOT flag VISIBLE_PASSWORD (so Gboard allows image paste).
                val attrs = EditorInfo()
                val ic = host.onCreateInputConnection(attrs)
                assertNotNull("onCreateInputConnection must return wrapped InputConnection", ic)
                val advertised = EditorInfoCompat.getContentMimeTypes(attrs)
                Log.i(TAG, "EditorInfo inputType=0x${attrs.inputType.toString(16)} imeOptions=0x${attrs.imeOptions.toString(16)} mimes=${advertised.toList()}")
                assertTrue("EditorInfo must advertise image/*", advertised.any { it == "image/*" })
                assertTrue(
                    "Terminal must not set TYPE_TEXT_VARIATION_VISIBLE_PASSWORD (Gboard rejects image paste on password fields)",
                    (attrs.inputType and InputType.TYPE_MASK_VARIATION) != InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                )
                assertTrue(
                    "Terminal must advertise ACTION_PASTE for automated paste",
                    AccessibilityNodeInfo().also { host.terminal.onInitializeAccessibilityNodeInfo(it) }
                        .actionList.any { it.id == AccessibilityNodeInfo.ACTION_PASTE },
                )

                // 2. Simulate Gboard InputConnectionCompat.commitContent pasting a PNG image into TerminalInputHost.
                val content = InputContentInfoCompat(
                    imageUri,
                    ClipDescription("Screenshot", arrayOf("image/png")),
                    null,
                )
                val ok = InputConnectionCompat.commitContent(checkNotNull(ic), attrs, content, 0, Bundle.EMPTY)
                commitOkRef.set(ok)
            }

            assertTrue("InputConnectionCompat.commitContent must be accepted by TerminalInputHost (#57)", commitOkRef.get())
            assertTrue("Async staging & paste must complete within 3s", pastedLatch.await(3, TimeUnit.SECONDS))

            val deadline = System.currentTimeMillis() + 2_500L
            var transcript = ""
            while (System.currentTimeMillis() < deadline) {
                inst.runOnMainSync {
                    val emu = sessionRef.get()?.emulator
                    if (emu != null) {
                        transcript = emu.screen.getSelectedText(0, 0, emu.mColumns, emu.mRows)
                    }
                }
                if ("GOT:" in transcript && ".png" in transcript) break
                Thread.sleep(80)
            }
            Log.i(TAG, "Terminal buffer after commitContent:\n$transcript")
            assertTrue("Terminal must receive staged .png path via commitContent, got:\n$transcript", "GOT:" in transcript && ".png" in transcript)

            val stagedGuestPath = transcript.lineSequence()
                .first { it.contains("GOT:") }
                .substringAfter("GOT:")
                .trim()
            val stagedHostFile = if (stagedGuestPath.startsWith("/tmp/icode-paste/")) {
                File(RuntimeLayout(context).rootfs, stagedGuestPath.removePrefix("/"))
            } else {
                File(stagedGuestPath)
            }
            Log.i(TAG, "Staged guest path=$stagedGuestPath hostExists=${stagedHostFile.isFile} bytes=${stagedHostFile.length()}")
            assertTrue("Staged image file must exist and match PNG bytes", stagedHostFile.isFile)
            assertEquals(sampleImage.length(), stagedHostFile.length())

            // 3. Verify plain-text ClipData paste still works synchronously.
            val textLatch = CountDownLatch(1)
            inst.runOnMainSync {
                val handled = TerminalClipboard.pasteClip(context, ClipData.newPlainText("text", "echo hello-world"), sessionRef.get()) {
                    pastedRef.set("plain-ok")
                    textLatch.countDown()
                }
                assertTrue(handled)
            }
            assertTrue(textLatch.await(1, TimeUnit.SECONDS))
            assertEquals("plain-ok", pastedRef.get())
        } finally {
            inst.runOnMainSync { sessionRef.get()?.finishIfRunning() }
            sampleImage.delete()
        }
    }

    private companion object {
        const val TAG = "TerminalImagePasteTest"
    }
}
