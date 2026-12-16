package dev.icode.mobile.data.phone.shizuku

import android.content.ComponentName
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.icode.mobile.data.phone.PhoneService
import dev.icode.mobile.domain.phone.ShizukuState
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import rikka.shizuku.Shizuku

/**
 * Live on-device verification of [ShizukuShell] on real hardware (fixes #61):
 * verifies shell execution, one-tap accessibility enabling, and screenshot fallback
 * even on OEM Android 14+ ROMs where Shizuku's UserService starter crashes in LoadedApk.
 */
@RunWith(AndroidJUnit4::class)
class ShizukuShellDeviceTest {
    @Test
    fun shizukuShellRunsCommandsTurnsOnServiceAndCapturesScreenshot() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val shell = ShizukuShell(context)
        // Wait briefly for ShizukuProvider to receive the binder in instrumentation process.
        repeat(15) {
            if (shell.state() == ShizukuState.Ready) return@repeat
            delay(200L)
        }
        val state = shell.state()
        Log.i(TAG, "Shizuku state=$state uid=${runCatching { Shizuku.getUid() }.getOrNull()}")
        assumeTrue("Shizuku must be running and granted for dev.icode.mobile.debug (was $state)", state == ShizukuState.Ready)

        val idRes = shell.run("id")
        Log.i(TAG, "id exit=${idRes?.exit} out=${idRes?.text?.trim()} err=${idRes?.error}")
        assertNotNull("ShizukuShell.run(id) returned null", idRes)
        assertTrue("Expected uid=0 or uid=2000, got ${idRes!!.text}", idRes.ok && (idRes.text.contains("uid=0") || idRes.text.contains("uid=2000")))

        val component = ComponentName(context, PhoneService::class.java).flattenToString()
        val turnedOn = shell.turnOnService(component)
        Log.i(TAG, "turnOnService($component) = $turnedOn")
        assertTrue("turnOnService must succeed via Shizuku", turnedOn)

        val shot = shell.screenshot()
        Log.i(TAG, "screenshot=${shot?.width}x${shot?.height} bytes=${shot?.jpeg?.size}")
        assertNotNull("ShizukuShell.screenshot() returned null", shot)
        assertTrue("Expected valid JPEG screenshot", shot!!.jpeg.size > 1000 && shot.jpeg[0] == 0xFF.toByte() && shot.jpeg[1] == 0xD8.toByte())
    }

    private companion object {
        const val TAG = "ShizukuShellDeviceTest"
    }
}
