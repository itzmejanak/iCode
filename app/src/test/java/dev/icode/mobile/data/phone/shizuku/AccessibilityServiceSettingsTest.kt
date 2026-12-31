package dev.icode.mobile.data.phone.shizuku

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityServiceSettingsTest {
    private class Shell {
        val events = mutableListOf<String>()
        private val replies = ArrayDeque<ShizukuShell.Result?>()

        fun reply(vararg results: ShizukuShell.Result?) {
            results.forEach { replies.addLast(it) }
        }

        suspend fun run(command: String): ShizukuShell.Result? {
            events += "run:$command"
            return replies.removeFirstOrNull()
        }

        suspend fun pause(millis: Long) {
            events += "pause:$millis"
        }

        fun settings() = AccessibilityServiceSettings({ run(it) }, { pause(it) })
    }

    @Test
    fun `new service is added and enabled without removing it first`() = runBlocking {
        val shell = Shell()
        shell.reply(ok("com.example/.Other"), ok())

        assertTrue(shell.settings().turnOn(TARGET))

        assertEquals(
            listOf(
                "run:$GET",
                "run:${put("com.example/.Other:$TARGET")}",
            ),
            shell.events,
        )
    }

    @Test
    fun `listed service is removed, waits, then added back`() = runBlocking {
        val shell = Shell()
        shell.reply(ok("com.example/.Other:$TARGET:com.example/.Third"), ok(), ok())

        assertTrue(shell.settings().turnOn(TARGET))

        assertEquals(
            listOf(
                "run:$GET",
                "run:${put("com.example/.Other:com.example/.Third", enable = false)}",
                "pause:2000",
                "run:${put("com.example/.Other:com.example/.Third:$TARGET")}",
            ),
            shell.events,
        )
    }

    @Test
    fun `short-form component is recognized and replaced with its full name`() = runBlocking {
        val shell = Shell()
        shell.reply(ok("com.example/.Other:$TARGET_SHORT"), ok(), ok())

        assertTrue(shell.settings().turnOn(TARGET))

        assertEquals(
            listOf(
                "run:$GET",
                "run:${put("com.example/.Other", enable = false)}",
                "pause:2000",
                "run:${put("com.example/.Other:$TARGET")}",
            ),
            shell.events,
        )
    }

    @Test
    fun `service alone is removed with an empty list and added back`() = runBlocking {
        val shell = Shell()
        shell.reply(ok(TARGET), ok(), ok())

        assertTrue(shell.settings().turnOn(TARGET))

        assertEquals(
            listOf(
                "run:$GET",
                "run:${put("", enable = false)}",
                "pause:2000",
                "run:${put(TARGET)}",
            ),
            shell.events,
        )
    }

    @Test
    fun `null setting is treated as no enabled services`() = runBlocking {
        val shell = Shell()
        shell.reply(ok(" null "), ok())

        assertTrue(shell.settings().turnOn(TARGET))

        assertEquals(listOf("run:$GET", "run:${put(TARGET)}"), shell.events)
    }

    @Test
    fun `failed read leaves settings untouched`() = runBlocking {
        val shell = Shell()
        shell.reply(failed())

        assertFalse(shell.settings().turnOn(TARGET))

        assertEquals(listOf("run:$GET"), shell.events)
    }

    @Test
    fun `failed removal does not pause or add the service back`() = runBlocking {
        val shell = Shell()
        shell.reply(ok(TARGET), failed())

        assertFalse(shell.settings().turnOn(TARGET))

        assertEquals(
            listOf(
                "run:$GET",
                "run:${put("", enable = false)}",
            ),
            shell.events,
        )
    }

    @Test
    fun `failed final write returns false`() = runBlocking {
        val shell = Shell()
        shell.reply(ok(TARGET), ok(), failed())

        assertFalse(shell.settings().turnOn(TARGET))

        assertEquals(
            listOf(
                "run:$GET",
                "run:${put("", enable = false)}",
                "pause:2000",
                "run:${put(TARGET)}",
            ),
            shell.events,
        )
    }

    @Test
    fun `cancellation while waiting restores the service before rethrowing`() = runBlocking {
        val events = mutableListOf<String>()
        val settings = AccessibilityServiceSettings(
            run = { command ->
                events += "run:$command"
                when (command) {
                    GET -> ok(TARGET)
                    else -> ok()
                }
            },
            pause = {
                events += "pause:$it"
                throw CancellationException("cancelled")
            },
        )

        var cancelled = false
        try {
            settings.turnOn(TARGET)
        } catch (_: CancellationException) {
            cancelled = true
        }

        assertTrue(cancelled)
        assertEquals(
            listOf(
                "run:$GET",
                "run:${put("", enable = false)}",
                "pause:2000",
                "run:${put(TARGET)}",
            ),
            events,
        )
    }

    private companion object {
        const val TARGET = "dev.icode.mobile/dev.icode.mobile.data.phone.PhoneService"
        const val TARGET_SHORT = "dev.icode.mobile/.data.phone.PhoneService"
        const val GET = "settings get secure enabled_accessibility_services"
        const val PUT = "settings put secure enabled_accessibility_services"
        const val ENABLE = "settings put secure accessibility_enabled 1"

        fun ok(text: String = "") = ShizukuShell.Result(0, text.toByteArray(), "")
        fun failed() = ShizukuShell.Result(1, ByteArray(0), "failed")

        fun put(list: String, enable: Boolean = true): String {
            val quoted = list.replace("'", "'\\''")
            return "$PUT '$quoted'" + if (enable) " && $ENABLE" else ""
        }
    }
}
