package dev.icode.mobile.data.voice.local

import dev.icode.mobile.data.voice.live.LiveAudioFrame
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a turn ends (#80): by how it sounds and how it reads, however slow the phone. */
@OptIn(ExperimentalCoroutinesApi::class)
class LocalHearingTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val frames = Channel<LiveAudioFrame>(Channel.UNLIMITED)
    private val done = CompletableDeferred<Unit>()
    private val partials = Collections.synchronizedList(mutableListOf<String>())

    @After
    fun tearDown() = scope.cancel()

    private fun hearing(transcribe: () -> String, sounds: Float? = 0.9f, between: String? = null, clips: MutableList<Int> = mutableListOf()): Deferred<String> {
        val backend = object : LocalAsrBackend {
            override val between = between
            override fun transcribe(samples: FloatArray) = transcribe().also { clips += samples.size / 512 }
        }
        return scope.async { LocalHearing(backend, { sounds }, english = true) { partials += it }.run(frames.consumeAsFlow(), done) }
    }

    private fun speech(count: Int) = repeat(count) { frames.trySend(frame(0.95f)) }

    private fun frame(vad: Float) = LiveAudioFrame(FloatArray(512), 0.05f, 0.5f, vad, aecActive = true, timestampNs = 0L)

    /** Until the listener has the frames sent: done, said before, would leave them out. */
    private suspend fun taken() {
        while (!frames.isEmpty) delay(5)
    }

    /** Silence, a frame at a time and a little faster than it would come, for at most [millis]: how much of it passed before the turn ended. */
    private fun silence(millis: Int, until: Deferred<String>): Int = runBlocking {
        var passed = 0
        while (passed < millis && !until.isCompleted) {
            frames.trySend(frame(0.02f))
            passed += 32
            delay(4)
        }
        passed
    }

    @Test
    fun `a sentence that sounds and reads finished ends sooner than one that trails off`() = runBlocking {
        val finished = hearing({ "Open Chrome." })
        speech(20)
        val soon = silence(4_000, finished)
        assertEquals("Open Chrome.", finished.await())
        assertTrue("ended after $soon ms of silence", soon in 900..1_500)
        assertTrue("What was heard so far shows meanwhile", "Open Chrome." in partials)
    }

    @Test
    fun `mid-sentence it waits longer`() = runBlocking {
        val trailing = hearing({ "I want to" })
        speech(20)
        val passed = silence(4_000, trailing)
        assertEquals("I want to", trailing.await())
        assertTrue("ended after $passed ms of silence", passed in 2_400..3_200)
    }

    @Test
    fun `on a slow phone the turn waits for its words instead of cutting the user off`() = runBlocking {
        val decoded = CountDownLatch(1)
        val slow = hearing({ decoded.await(5, TimeUnit.SECONDS); "Open Chrome." })
        speech(20)
        silence(1_600, slow)
        assertFalse("Not over before a word of it is read", slow.isCompleted)
        decoded.countDown()
        silence(2_000, slow)
        assertEquals("Open Chrome.", withTimeout(5_000) { slow.await() })
    }

    @Test
    fun `a recognizer that hears by pieces is given each stretch between pauses once it is over, and they are joined`() = runBlocking {
        val clips = Collections.synchronizedList(mutableListOf<Int>())
        val pieces = hearing({ if (clips.size > 60) error("Read again and again") else "Piece" }, sounds = 0.1f, between = " ", clips = clips)
        repeat(3) {
            speech(40)
            silence(608, pieces)
        }
        taken()
        done.complete(Unit)
        frames.trySend(frame(0.02f))
        assertEquals("Piece Piece Piece", withTimeout(5_000) { pieces.await() })
        assertTrue("No clip holds two pieces: $clips", clips.all { it <= 40 + 10 + 16 })
    }

    @Test
    fun `a short word and a short pause part nothing`() = runBlocking {
        val clips = Collections.synchronizedList(mutableListOf<Int>())
        val whole = hearing({ "All of it" }, sounds = 0.1f, between = " ", clips = clips)
        speech(10)
        silence(608, whole)
        speech(40)
        silence(320, whole)
        speech(20)
        taken()
        done.complete(Unit)
        silence(64, whole)
        assertEquals("All of it", withTimeout(5_000) { whole.await() })
        assertTrue("The last clip holds everything: $clips", clips.last() >= 10 + 19 + 40 + 10 + 20)
    }

    @Test
    fun `nothing said is nothing heard, and the user may end it`() = runBlocking {
        val quiet = hearing({ error("Nothing to read") })
        silence(8_000, quiet)
        assertEquals("", quiet.await())
    }

    @Test
    fun `done takes what was said so far`() = runBlocking {
        val hearing = hearing({ "Hello" })
        speech(20)
        taken()
        done.complete(Unit)
        silence(200, hearing)
        assertEquals("Hello", withTimeout(5_000) { hearing.await() })
    }
}
