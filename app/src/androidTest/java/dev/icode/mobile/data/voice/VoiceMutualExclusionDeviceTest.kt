package dev.icode.mobile.data.voice

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.voice.VoiceFrom
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Live on-device verification for Issue #68: TTS playback and STT listening are strictly mutually
 * exclusive inside [VoiceCoordinator] on real Android 14 audio/TTS.
 */
@RunWith(AndroidJUnit4::class)
class VoiceMutualExclusionDeviceTest {

    @Test
    fun automaticListenIsBlockedDuringPlaybackAndReadStopsActiveListening(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val stateHolder = ICodeStateHolder()
        val coordinator = VoiceCoordinator(context, stateHolder, scope)
        try {
            coordinator.start()
            delay(150)

            // 1. Start reading a long answer aloud via Android TTS.
            coordinator.handle(
                VoiceIntent.Read(
                    key = "test-reply-1",
                    text = "This is a long spoken assistant reply used to verify that listening never opens while speech playback is active.",
                ),
            )
            withTimeout(3_000) {
                while (!stateHolder.current.voice.playbackActive) delay(20)
            }
            Log.i(TAG, "After Read: ttsActive=${stateHolder.current.voice.ttsActive} speaking=${stateHolder.current.voice.speaking}")
            assertTrue("playbackActive must be true while TTS session is active (#68)", stateHolder.current.voice.playbackActive)

            // 2. Non-interrupting Listen (as when floating panel opens) MUST NOT start STT or silence TTS.
            coordinator.handle(VoiceIntent.Listen(VoiceFrom.Bubble, interrupt = false))
            delay(250)
            assertFalse(
                "Non-interrupting Listen must NOT start microphone while TTS is active (#68)",
                stateHolder.current.voice.listening(VoiceFrom.Bubble),
            )
            assertTrue(
                "Non-interrupting Listen must leave active TTS playback untouched (#68)",
                stateHolder.current.voice.playbackActive,
            )
            Log.i(TAG, "Non-interrupting Listen preserved playback")

            // 3. Explicit Silence stops playback cleanly.
            coordinator.handle(VoiceIntent.Silence)
            withTimeout(3_000) {
                while (stateHolder.current.voice.playbackActive) delay(20)
            }
            Log.i(TAG, "Silence cleared playback")
            assertFalse("playbackActive must clear after Silence", stateHolder.current.voice.playbackActive)

            // 4. Starting Read while a listening request is active immediately cancels listening.
            coordinator.handle(VoiceIntent.Listen(VoiceFrom.Bubble, interrupt = true))
            delay(100)
            Log.i(TAG, "Listening before second Read: ${stateHolder.current.voice.listening(VoiceFrom.Bubble)}")
            coordinator.handle(VoiceIntent.Read(key = "test-reply-2", text = "Interrupting active listening."))
            Log.i(TAG, "Second Read requested: playback=${stateHolder.current.voice.playbackActive}")
            withTimeout(3_000) {
                while (!stateHolder.current.voice.playbackActive) delay(20)
            }
            delay(150)
            assertFalse(
                "Starting TTS must cancel any active listening session (#68)",
                stateHolder.current.voice.listening(VoiceFrom.Bubble),
            )
            coordinator.handle(VoiceIntent.Silence)
            withTimeout(3_000) {
                while (stateHolder.current.voice.playbackActive) delay(20)
            }
            Log.i(TAG, "VoiceMutualExclusionDeviceTest passed cleanly.")
        } finally {
            coordinator.handle(VoiceIntent.Silence)
            coordinator.handle(VoiceIntent.CancelListening)
            scope.cancel()
        }
    }

    private companion object {
        const val TAG = "VoiceMutexTest"
    }
}
