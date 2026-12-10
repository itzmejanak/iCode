package dev.icode.mobile.data.phone

import dev.icode.mobile.domain.phone.PhoneBounds
import dev.icode.mobile.domain.phone.PhoneCue
import dev.icode.mobile.domain.phone.PhoneDirection
import dev.icode.mobile.domain.phone.PhoneKey
import dev.icode.mobile.domain.phone.PhonePoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneActionStageTest {
    private class RecordingStage(private val approachBlock: suspend (PhonePoint, PhoneBounds?) -> Unit = { _, _ -> }) : PhoneStage {
        val events = mutableListOf<String>()
        val cues = mutableListOf<PhoneCue>()

        override suspend fun approach(target: PhonePoint, bounds: PhoneBounds?) {
            events += "approach:${target.x.toInt()},${target.y.toInt()}"
            approachBlock(target, bounds)
        }

        override fun cue(cue: PhoneCue) {
            events += "cue:${cue::class.simpleName}"
            cues += cue
        }

        override suspend fun hideForCapture() {
            events += "hideForCapture"
        }

        override suspend fun showAfterCapture() {
            events += "showAfterCapture"
        }
    }

    @Test
    fun `beforeTap completes approach before emitting tap cue`() = runBlocking {
        val fake = RecordingStage()
        val stage = PhoneActionStage({ fake })
        val point = PhonePoint(320f, 640f)
        val bounds = PhoneBounds(280, 600, 360, 680)

        stage.beforeTap(point, bounds, holdMillis = 600L)

        assertEquals(listOf("approach:320,640", "cue:Tap"), fake.events)
        assertEquals(PhoneCue.Tap(point, bounds, 600L), fake.cues.single())
    }

    @Test
    fun `beforeSwipe and beforeScroll glide to stroke start before swiping`() = runBlocking {
        val fake = RecordingStage()
        val stage = PhoneActionStage({ fake })

        stage.beforeSwipe(PhonePoint(500f, 1400f), PhonePoint(500f, 400f), 300L)
        assertEquals(listOf("approach:500,1400", "cue:Swipe"), fake.events)

        fake.events.clear()
        fake.cues.clear()
        stage.beforeScroll(PhoneBounds(0, 0, 0, 0), PhoneDirection.Down)
        assertTrue(fake.events.isEmpty())

        stage.beforeScroll(PhoneBounds(100, 200, 900, 1000), PhoneDirection.Down)
        assertEquals("cue:Swipe", fake.events.last())
        assertTrue(fake.events.first().startsWith("approach:500,"))
    }

    @Test
    fun `system keys emit bubble navigation cue without moving cursor`() {
        val fake = RecordingStage()
        val stage = PhoneActionStage({ fake })

        stage.onSystemKey(PhoneKey.Back)
        stage.onSystemKey(PhoneKey.Home)
        stage.onSystemKey(PhoneKey.Recents)

        assertEquals(
            listOf(PhoneCue.SystemKey(PhoneKey.Back), PhoneCue.SystemKey(PhoneKey.Home), PhoneCue.SystemKey(PhoneKey.Recents)),
            fake.cues,
        )
        assertTrue(fake.events.none { it.startsWith("approach:") })
    }

    @Test
    fun `stalled approach times out cleanly and still emits cue`() = runBlocking {
        val fake = RecordingStage { _, _ -> awaitCancellation() }
        val stage = PhoneActionStage({ fake }, approachTimeoutMillis = 25L)

        stage.beforeTap(PhonePoint(100f, 200f), bounds = null, holdMillis = 0L)

        assertEquals(listOf("approach:100,200", "cue:Tap"), fake.events)
    }

    @Test
    fun `forCapture hides before capture and always restores on error or cancellation`() = runBlocking {
        val fake = RecordingStage()
        val stage = PhoneActionStage({ fake })

        val value = stage.forCapture {
            fake.events += "capture"
            "ok"
        }
        assertEquals("ok", value)
        assertEquals(listOf("hideForCapture", "capture", "showAfterCapture"), fake.events)

        fake.events.clear()
        val failed = runCatching {
            stage.forCapture<Unit> {
                fake.events += "capture-fail"
                error("boom")
            }
        }
        assertTrue(failed.isFailure)
        assertEquals(listOf("hideForCapture", "capture-fail", "showAfterCapture"), fake.events)

        fake.events.clear()
        val started = CompletableDeferred<Unit>()
        val job = launch {
            stage.forCapture {
                started.complete(Unit)
                awaitCancellation()
            }
        }
        started.await()
        job.cancel(CancellationException("stop"))
        job.join()
        assertEquals(listOf("hideForCapture", "showAfterCapture"), fake.events)
    }
}
