package dev.icode.mobile.data.voice.live

import java.io.IOException
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedCaptureTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val microphone = MutableSharedFlow<LiveAudioFrame>()
    private val opened = AtomicInteger()
    private val closed = AtomicInteger()
    private var clock = 0L
    private val capture = SharedCapture(
        scope,
        microphone.onStart { opened.incrementAndGet() }.onCompletion { closed.incrementAndGet() },
        leadFrames = 3,
        now = { clock },
    )

    @After
    fun tearDown() = scope.cancel()

    private fun heard(from: Flow<LiveAudioFrame>) = Collections.synchronizedList(mutableListOf<Long>()).let { times ->
        times to scope.launch { from.collect { times += it.timestampNs } }
    }

    private suspend fun frame() {
        clock++
        microphone.emit(LiveAudioFrame(FloatArray(512), 0f, 0f, 0f, aecActive = true, timestampNs = clock))
    }

    private suspend fun until(what: () -> Boolean) = withTimeout(5_000) { while (!what()) delay(5) }

    @Test
    fun `one microphone serves everyone, opened by the first and closed by the last`() = runBlocking {
        val (first, one) = heard(capture.frames())
        until { microphone.subscriptionCount.value == 1 }
        repeat(5) { frame() }
        clock++
        val (second, two) = heard(capture.frames())
        val (lead, three) = heard(capture.frames(lead = true))
        frame()
        until { first.size == 6 && second.size == 1 && lead.size == 4 }
        assertEquals("Only what is heard from now on", listOf(7L), second.toList())
        assertEquals("With what was heard just before", listOf(3L, 4L, 5L, 7L), lead.toList())
        assertEquals(1, opened.get())
        one.cancelAndJoin()
        two.cancelAndJoin()
        assertEquals(0, closed.get())
        three.cancelAndJoin()
        until { closed.get() == 1 }
    }

    @Test
    fun `a microphone that fails says so to who listens`() = runBlocking {
        val broken = SharedCapture(scope, flow { throw IOException("The microphone could not be opened") })
        val failure = runCatching { withTimeout(5_000) { broken.frames().collect() } }.exceptionOrNull()
        assertTrue("$failure", failure is IOException)
    }
}
