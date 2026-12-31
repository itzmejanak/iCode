package dev.icode.mobile.data.voice.local

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import dev.icode.mobile.data.voice.live.FullDuplexAudioSession
import dev.icode.mobile.data.voice.speech.SpeechEngine
import dev.icode.mobile.data.voice.speech.Synthesis
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.LocalModelIntent
import kotlinx.coroutines.CoroutineScope

/** Everything the voice on this phone needs (#80): its models, and what runs them. */
internal class LocalVoice(
    private val context: Context,
    stateHolder: ICodeStateHolder,
    scope: CoroutineScope,
    private val microphone: FullDuplexAudioSession,
) {
    private val store = LocalModelStore(context)
    private val listener = LocalSpeechRuntime(store) { SileroVadDetector.bytes(context.assets) }
    private val speaker = LocalTtsRuntime(store)
    private val models = LocalModelManager(store, listener, speaker, stateHolder, scope)

    val synthesis: Synthesis = LocalSynthesis(store, scope, speaker::backendFor)

    fun engine(): SpeechEngine = LocalSpeechEngine(store, microphone::frames, listener::backendFor, listener::smartTurnProbability)

    fun handle(intent: LocalModelIntent) = models.handle(intent)

    fun start() {
        models.start()
        context.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) free()
            }

            override fun onConfigurationChanged(newConfig: Configuration) = Unit

            @Deprecated("Android's own, still called by some phones")
            override fun onLowMemory() = free()
        })
    }

    /** Android needs the memory: loaded models go, and come back with the next words. */
    private fun free() {
        listener.releaseSoon()
        speaker.releaseSoon()
    }
}
