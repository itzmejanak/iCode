package dev.icode.mobile.data.voice

import android.media.AudioManager
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.icode.mobile.data.runtime.TerminalSessionManager
import dev.icode.mobile.data.voice.live.AndroidLiveMicrophone
import dev.icode.mobile.data.voice.speech.VoicePlayer
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.LiveVoiceIntent
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.LiveVoiceTransport
import dev.icode.mobile.domain.voice.VoiceFrom
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Live on-device verification for Issue #67 on real Android 14 audio hardware:
 * - Full-duplex communication-mode [VoicePlayer] + instant [VoicePlayer.flush]
 * - Hardware [AcousticEchoCanceler] + [NoiseSuppressor] probing & live 20ms PCM capture via [AndroidLiveMicrophone]
 * - End-to-end [VoiceCoordinator] [LiveVoiceIntent] lifecycle (Start -> ToggleMute -> Interrupt -> Stop)
 */
@RunWith(AndroidJUnit4::class)
class LiveVoiceDeviceTest {

    @Test
    fun communicationPlayerFlushAndLiveCoordinatorLifecycleWorkOnRealHardware(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        Log.i(TAG, "Hardware AEC available=${AcousticEchoCanceler.isAvailable()}, NS available=${NoiseSuppressor.isAvailable()}")

        // 1. Verify VoicePlayer communication mode + instant barge-in flush on real AudioTrack.
        val player = VoicePlayer(communication = true)
        try {
            val tone = ByteArray(4800) { i -> ((i * 13) and 0x3F).toByte() }
            player.play(tone, 24_000)
            player.flush()
            player.play(tone, 24_000)
        } finally {
            player.close()
        }

        // 2. Verify LiveVoiceIntent lifecycle inside VoiceCoordinator with foreground visibility.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val stateHolder = ICodeStateHolder()
        val coordinator = VoiceCoordinator(context, stateHolder, scope)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val audioManager = context.getSystemService(AudioManager::class.java)
        val terminalSessions = TerminalSessionManager.get(context)
        instrumentation.runOnMainSync { terminalSessions.setScreenVisible(true) }
        try {
            coordinator.start()
            delay(150)

            val hasMic = stateHolder.current.voice.microphone
            Log.i(TAG, "RECORD_AUDIO granted=$hasMic")
            if (hasMic) {
                var aec16 = false
                var aec24 = false
                val mic = AndroidLiveMicrophone(muted = { false })
                val frames16 = withTimeout(3_000) {
                    mic.frames(16_000, onAec = { if (it) aec16 = true }).take(3).toList()
                }
                assertEquals(3, frames16.size)
                assertTrue("Each 20ms @ 16kHz PCM frame must be 640 bytes", frames16.all { it.size == 640 })

                val frames24 = withTimeout(3_000) {
                    mic.frames(24_000, onAec = { if (it) aec24 = true }).take(3).toList()
                }
                assertEquals(3, frames24.size)
                assertTrue("Each 20ms @ 24kHz PCM frame must be 960 bytes", frames24.all { it.size == 960 })
                Log.i(TAG, "Captured real 20ms PCM frames: 16kHz aec=$aec16, 24kHz aec=$aec24")
                if (AcousticEchoCanceler.isAvailable()) {
                    assertTrue("Hardware AEC must activate on 16kHz session", aec16)
                    assertTrue("Hardware AEC must activate on 48->24kHz session", aec24)
                }
            }

            // Exercise LiveVoiceIntent Start -> ToggleMute -> Unmute -> Interrupt -> Stop cleanly.
            coordinator.handle(LiveVoiceIntent.Start(VoiceFrom.Chat, LiveVoiceTransport.StreamingPipeline))
            withTimeout(3_000) {
                while (stateHolder.current.voice.live.phase == LiveVoicePhase.Idle || stateHolder.current.voice.live.phase == LiveVoicePhase.Connecting) delay(20)
            }
            val startedPhase = stateHolder.current.voice.live.phase
            Log.i(TAG, "LiveVoice started phase=$startedPhase audioMode=${audioManager.mode} error=${stateHolder.current.voice.live.error}")
            assertTrue("LiveVoice must be active on Start", stateHolder.current.voice.live.active)
            if (hasMic) {
                assertTrue("With mic granted in foreground, LiveVoice must hear, not $startedPhase", startedPhase == LiveVoicePhase.Awaiting || startedPhase == LiveVoicePhase.Listening)
            }

            if (startedPhase != LiveVoicePhase.Error) {
                coordinator.handle(LiveVoiceIntent.ToggleMute)
                withTimeout(2_000) {
                    while (!stateHolder.current.voice.live.muted) delay(20)
                }
                assertTrue(stateHolder.current.voice.live.muted)
                coordinator.handle(LiveVoiceIntent.ToggleMute)
                withTimeout(2_000) {
                    while (stateHolder.current.voice.live.muted) delay(20)
                }
                coordinator.handle(LiveVoiceIntent.Interrupt)
                delay(100)
            }

            coordinator.handle(LiveVoiceIntent.Stop)
            withTimeout(3_000) {
                while (stateHolder.current.voice.live.active) delay(20)
            }
            assertFalse("LiveVoice must return cleanly to Idle after Stop", stateHolder.current.voice.live.active)
            delay(100)
            Log.i(TAG, "LiveVoice stopped cleanly; audioMode=${audioManager.mode}")
        } finally {
            coordinator.handle(LiveVoiceIntent.Stop)
            instrumentation.runOnMainSync { terminalSessions.setScreenVisible(false) }
            scope.cancel()
        }
    }

    private companion object {
        const val TAG = "LiveVoiceDeviceTest"
    }
}
