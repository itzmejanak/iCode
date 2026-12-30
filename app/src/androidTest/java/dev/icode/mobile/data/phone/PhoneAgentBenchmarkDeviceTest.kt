package dev.icode.mobile.data.phone

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.icode.mobile.data.assistant.AssistantChatStore
import dev.icode.mobile.data.assistant.AssistantChats
import dev.icode.mobile.data.phone.shizuku.ShizukuShell
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.phone.PhoneAct
import dev.icode.mobile.domain.phone.PhoneDiff
import dev.icode.mobile.domain.phone.PhoneDirection
import dev.icode.mobile.domain.phone.PhoneFieldEntry
import dev.icode.mobile.domain.phone.PhoneKey
import dev.icode.mobile.domain.phone.PhonePromptCompactor
import dev.icode.mobile.domain.phone.PhoneReading
import dev.icode.mobile.domain.phone.PhoneScreen
import dev.icode.mobile.domain.phone.PhoneStep
import dev.icode.mobile.domain.phone.PhoneWeb
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real-device benchmark suite measuring all 7 workflow categories on Android hardware:
 * 1) Simple ops, 2) 6-field form completion, 3) Multi-screen navigation,
 * 4) Multi-app workflow (Chrome + Termux + Settings), 5) Unexpected modal interruption,
 * 6) Failed/no-op action detection & recovery, 7) Long-running autonomous run + persistence & prompt tokens.
 */
@RunWith(AndroidJUnit4::class)
class PhoneAgentBenchmarkDeviceTest {
    private val report = StringBuilder("\n=== ICODE PHONE AGENT BENCHMARK ===\n")
    private val promptCharsHistory = mutableListOf<Int>()
    private val screenTexts = mutableListOf<String>()

    @Test
    fun runAllSevenRealWorldBenchmarks(): Unit = runBlocking {
        val service = withTimeoutOrNull(5_000L) { PhoneService.current.first { it != null } }
        assumeTrue("PhoneService must be enabled on device", service != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val launcher = PhoneLauncher(context)
        val control = AndroidPhoneControl(launcher, ShizukuShell(context), context.packageName)
        val server = PhoneBenchmarkServer()
        try {
            benchInfra(launcher)
            val openBench = Intent(Intent.ACTION_VIEW, Uri.parse(server.url))
                .setPackage(CHROME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            assumeTrue("Benchmark page did not load in Chrome", openAndWaitChrome(context, control, openBench))
            var cur = benchSimple(control)
            cur = benchForm(control, cur)
            cur = benchNav(context, control, openBench)
            cur = benchMultiApp(context, control, openBench)
            cur = benchModal(control, cur)
            cur = benchFailure(control, cur)
            benchLong(context, control, cur)
            logLine("=== END BENCHMARK ===")
            File(context.getExternalFilesDir(null) ?: context.cacheDir, "benchmark_report.txt").writeText(report.toString())
        } finally {
            server.close()
            runCatching { control.key(PhoneKey.Home) }
        }
    }

    private fun benchInfra(launcher: PhoneLauncher) {
        val (pm1, count) = measureMs { launcher.apps().size }
        val (pm2, _) = measureMs { launcher.apps().size }
        logLine("INFRA.launcherScan: first=${pm1}ms second=${pm2}ms apps=$count")
    }

    private suspend fun openAndWaitChrome(context: Context, control: AndroidPhoneControl, intent: Intent): Boolean {
        context.startActivity(intent)
        repeat(8) { attempt ->
            control.waitFor(1)
            val probe = control.screen()
            if (probe.elements.any { it.label == "Quick Ping" }) return true
            if (attempt == 2 && probe.app == CHROME && probe.elements.none { it.role == "web page" }) {
                control.key(PhoneKey.Back)
                context.startActivity(intent)
            }
        }
        return false
    }

    private suspend fun benchSimple(control: AndroidPhoneControl): PhoneScreen {
        val (peekMs, peeked) = measureSuspendMs { control.peekScreen() }
        val (readMs, s0) = measureSuspendMs { control.screen() }
        val s0Txt = recordScreen(s0)
        val sysuiNoise = s0.elements.count { it.app == "com.android.systemui" }
        val pingBtn = s0.elements.first { it.label == "Quick Ping" }
        val (tapMs, _) = measureSuspendMs { control.act(pingBtn.number, PhoneAct.Tap()) }
        val (afterTapReadMs, s1) = measureSuspendMs { control.screen(settle = false) }
        recordScreen(s1)
        val tapOk = s1.elements.any { it.label.contains("state: ping:1") }
        val (lookMs, shot) = measureSuspendMs { control.picture(marked = true) }
        logLine(
            "1_SIMPLE: peek=${peekMs}ms(ok=${peeked?.app == CHROME}) screen=${readMs}ms tap=${tapMs}ms postTapScreen=${afterTapReadMs}ms " +
                "look=${lookMs}ms(${shot?.jpeg?.size ?: 0}B) ok=$tapOk elements=${s0.elements.size} sysuiNoise=$sysuiNoise screenChars=${s0Txt.length}",
        )
        return s1
    }

    private suspend fun benchForm(control: AndroidPhoneControl, initial: PhoneScreen): PhoneScreen {
        val t0 = SystemClock.elapsedRealtime()
        var cur = initial
        var steps = 0
        var err = ""
        var tName = -1L; var tEmail = -1L; var tCity = -1L; var tRole = -1L; var tNotes = -1L
        var submitted = false
        var submitHiddenByIme = false
        runCatching {
            val nameEl = cur.elements.first { it.role == "field" && (it.label.contains("Full Name", true) || it.label.contains("f name", true)) }
            tName = measureSuspendMs { control.act(nameEl.number, PhoneAct.Type("Alex Rivera", replace = true, submit = false)) }.first
            cur = control.screen().also(::recordScreen); steps++

            val emailEl = cur.elements.first { it.role == "field" && (it.label.contains("Work Email", true) || it.label.contains("f email", true)) }
            tEmail = measureSuspendMs { control.act(emailEl.number, PhoneAct.Type("alex@icode.dev", replace = true, submit = false)) }.first
            cur = control.screen().also(::recordScreen); steps++

            val cityEl = cur.elements.first { it.role == "field" && (it.label.contains("City", true) || it.label.contains("f city", true)) }
            tCity = measureSuspendMs { control.act(cityEl.number, PhoneAct.Type("Kathmandu", replace = true, submit = false)) }.first
            cur = control.screen().also(::recordScreen); steps++

            val roleEl = cur.elements.first { it.label == "Developer" }
            val (tOpen, _) = measureSuspendMs { control.act(roleEl.number, PhoneAct.Tap()) }
            cur = control.screen().also(::recordScreen); steps++
            val leadOpt = cur.elements.first { it.label == "Tech Lead" }
            val (tPick, _) = measureSuspendMs { control.act(leadOpt.number, PhoneAct.Tap()) }
            tRole = tOpen + tPick
            cur = control.screen().also(::recordScreen); steps++

            val prioBtn = cur.elements.first { it.label.contains("Priority:") }
            control.act(prioBtn.number, PhoneAct.Tap())
            cur = control.screen().also(::recordScreen); steps++
            val highOpt = cur.elements.first { it.label == "High Priority" }
            control.act(highOpt.number, PhoneAct.Tap())
            cur = control.screen().also(::recordScreen); steps++

            val agreeEl = cur.elements.first { it.role == "checkbox" || it.label.contains("Accept Terms", true) }
            control.act(agreeEl.number, PhoneAct.Tap())
            cur = control.screen().also(::recordScreen); steps++

            val notesEl = cur.elements.firstOrNull { it.role == "field" && (it.label.contains("notes", true) || it.states.any { st -> st.contains("Initial note") }) }
            if (notesEl != null) {
                tNotes = measureSuspendMs { control.act(notesEl.number, PhoneAct.Type("Ship fast", replace = true, submit = false)) }.first
                cur = control.screen().also(::recordScreen); steps++
            }

            if (cur.elements.none { it.label == "Submit Form" } && cur.keyboard) {
                submitHiddenByIme = true
                control.key(PhoneKey.Back)
                cur = control.screen().also(::recordScreen); steps++
            }
            val submitBtn = cur.elements.firstOrNull { it.label == "Submit Form" }
            if (submitBtn != null) {
                control.act(submitBtn.number, PhoneAct.Tap())
                cur = control.screen().also(::recordScreen); steps++
                submitted = cur.elements.any { it.label.contains("submitted:Alex Rivera|alex@icode.dev|Kathmandu|lead|High|true") }
                if (!submitted) err = "status=" + cur.elements.firstOrNull { it.label.startsWith("state:") }?.label.orEmpty()
            }
        }.onFailure { err = "${it.javaClass.simpleName}:${it.message}" }
        val total = SystemClock.elapsedRealtime() - t0
        logLine(
            "2_FORM_6FIELD: total=${total}ms steps=$steps ok=$submitted imeBlocked=$submitHiddenByIme err=$err " +
                "tName=${tName}ms tEmail=${tEmail}ms tCity=${tCity}ms tRole=${tRole}ms tNotes=${tNotes}ms",
        )
        // Phase 2: Adaptive single-call phone_fill for 4 visible fields + Submit button (1 LLM turn vs 5).
        val bStart = SystemClock.elapsedRealtime()
        val fName = cur.elements.firstOrNull { it.role == "field" && (it.label.contains("Full Name", true) || it.label.contains("f name", true)) }
        val fEmail = cur.elements.firstOrNull { it.role == "field" && (it.label.contains("Work Email", true) || it.label.contains("f email", true)) }
        val fCity = cur.elements.firstOrNull { it.role == "field" && (it.label.contains("City", true) || it.label.contains("f city", true)) }
        val fNotes = cur.elements.firstOrNull { it.role == "field" && (it.label.contains("notes", true) || it.states.any { st -> st.contains("Ship fast") }) }
        val fSubmit = cur.elements.firstOrNull { it.label == "Submit Form" }
        if (fName != null && fEmail != null && fCity != null && fNotes != null && fSubmit != null) {
            val beforeBatch = cur
            val report = control.fill(
                listOf(
                    PhoneFieldEntry(fName.number, "Maya Lin"),
                    PhoneFieldEntry(fEmail.number, "maya@icode.dev"),
                    PhoneFieldEntry(fCity.number, "Pokhara"),
                    PhoneFieldEntry(fNotes.number, "Batched fast"),
                ),
                tapAfter = fSubmit.number,
            )
            cur = control.screen(settle = false).also(::recordScreen)
            val batchOk = !report.aborted && cur.elements.any { it.label.contains("submitted:Maya Lin|maya@icode.dev|Pokhara|lead|High|true|Batched fast") }
            val diff = PhoneDiff.summarize(beforeBatch, cur)
            logLine("2B_FORM_BATCH_FILL: total=${SystemClock.elapsedRealtime() - bStart}ms done=${report.completed}/${report.total} ok=$batchOk diff=${diff.line}")
        }
        return cur
    }

    private suspend fun benchNav(context: Context, control: AndroidPhoneControl, openBench: Intent): PhoneScreen {
        val t0 = SystemClock.elapsedRealtime()
        control.openSettings("Display", null)
        val sDisp = control.screen().also(::recordScreen)
        val dispOk = sDisp.app == "com.android.settings"
        control.key(PhoneKey.Back)
        var sBack = control.screen().also(::recordScreen)
        if (sBack.app == "com.android.settings") {
            control.key(PhoneKey.Back)
            sBack = control.screen().also(::recordScreen)
        }
        val backOk = sBack.app == CHROME
        if (!backOk) {
            context.startActivity(openBench)
            control.waitFor(1)
            sBack = control.screen().also(::recordScreen)
        }
        sBack.elements.firstOrNull { it.role == "web page" }?.let { control.act(it.number, PhoneAct.Scroll(PhoneDirection.Down)) }
        val sDown = control.screen().also(::recordScreen)
        val scrolledOk = sDown.elements.any { it.label.contains("Bottom Feed Section") }
        sDown.elements.firstOrNull { it.role == "web page" }?.let { control.act(it.number, PhoneAct.Scroll(PhoneDirection.Up)) }
        val cur = control.screen().also(::recordScreen)
        logLine("3_NAV_MULTISCREEN: total=${SystemClock.elapsedRealtime() - t0}ms dispOk=$dispOk backOk=$backOk scrollOk=$scrolledOk")
        return cur
    }

    private suspend fun benchMultiApp(context: Context, control: AndroidPhoneControl, openBench: Intent): PhoneScreen {
        val t0 = SystemClock.elapsedRealtime()
        val termLaunch = context.packageManager.getLaunchIntentForPackage(TERMUX)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        var termOk = false
        if (termLaunch != null) {
            context.startActivity(termLaunch)
            control.waitFor(2)
            val sTerm = control.screen().also(::recordScreen)
            sTerm.elements.firstOrNull { it.terminal }?.let { termEl ->
                control.act(termEl.number, PhoneAct.Type("echo BENCH_MULTI_OK", replace = true, submit = true))
                val sAfter = control.screen().also(::recordScreen)
                termOk = PhoneReading.text(sAfter).contains("BENCH_MULTI_OK")
            }
        }
        control.openSettings("Display", null)
        control.screen().also(::recordScreen)
        context.startActivity(openBench)
        control.waitFor(2)
        val cur = control.screen().also(::recordScreen)
        logLine("4_MULTI_APP: total=${SystemClock.elapsedRealtime() - t0}ms termuxReadbackOk=$termOk returnedToChrome=${cur.app == CHROME}")
        return cur
    }

    private suspend fun benchModal(control: AndroidPhoneControl, initial: PhoneScreen): PhoneScreen {
        val t0 = SystemClock.elapsedRealtime()
        var cur = initial
        var detected = false
        var recovered = false
        cur.elements.firstOrNull { it.label == "Trigger Popup" }?.let { trig ->
            control.act(trig.number, PhoneAct.Tap())
            val sModal = control.screen().also(::recordScreen)
            detected = sModal.elements.any { it.label.contains("Unexpected Security Notice") }
            sModal.elements.firstOrNull { it.label == "Dismiss Notice" }?.let { ok ->
                control.act(ok.number, PhoneAct.Tap())
                cur = control.screen().also(::recordScreen)
                recovered = cur.elements.any { it.label.contains("state: modal:closed") }
            }
        }
        logLine("5_UNEXPECTED_MODAL: total=${SystemClock.elapsedRealtime() - t0}ms detected=$detected recovered=$recovered")
        // Phase 2: Adaptive phone_actions surprise abort test (Step 1 opens modal -> MUST abort before Step 2).
        val trig2 = cur.elements.firstOrNull { it.label == "Trigger Popup" }
        val ping2 = cur.elements.firstOrNull { it.label == "Quick Ping" }
        if (trig2 != null && ping2 != null) {
            val sStart = SystemClock.elapsedRealtime()
            val beforeSeq = cur
            val seq = control.runSteps(listOf(PhoneStep.Tap(trig2.number), PhoneStep.Tap(ping2.number)))
            val sAfterSeq = control.screen(settle = false).also(::recordScreen)
            val diff = PhoneDiff.summarize(beforeSeq, sAfterSeq)
            val abortedCleanly = seq.aborted && seq.completed == 1
            sAfterSeq.elements.firstOrNull { it.label == "Dismiss Notice" }?.let { ok ->
                control.act(ok.number, PhoneAct.Tap())
                cur = control.screen(settle = false).also(::recordScreen)
            }
            logLine("5B_ADAPTIVE_ABORT: total=${SystemClock.elapsedRealtime() - sStart}ms completed=${seq.completed}/${seq.total} aborted=$abortedCleanly modalDiff=${diff.modalAppeared} diff=${diff.line}")
        }
        return cur
    }

    private suspend fun benchFailure(control: AndroidPhoneControl, initial: PhoneScreen): PhoneScreen {
        val t0 = SystemClock.elapsedRealtime()
        var cur = initial
        var noopFlagged = false
        cur.elements.firstOrNull { it.label == "Dead Decoy" }?.let { decoy ->
            val before = cur
            control.act(decoy.number, PhoneAct.Tap())
            val after = control.screen().also(::recordScreen)
            noopFlagged = !PhoneWeb.changed(before, after)
            cur = after
        }
        val staleRefused = try {
            control.act(999, PhoneAct.Tap())
            false
        } catch (_: Exception) {
            true
        }
        logLine("6_FAILURE_RECOVERY: total=${SystemClock.elapsedRealtime() - t0}ms noopFlaggedUnchanged=$noopFlagged staleRefused=$staleRefused")
        return cur
    }

    private suspend fun benchLong(context: Context, control: AndroidPhoneControl, initial: PhoneScreen) {
        val t0 = SystemClock.elapsedRealtime()
        var cur = initial
        val stepTimes = mutableListOf<Long>()
        repeat(6) {
            val p = cur.elements.firstOrNull { it.label == "Quick Ping" } ?: return@repeat
            stepTimes += measureSuspendMs {
                control.act(p.number, PhoneAct.Tap())
                cur = control.screen().also(::recordScreen)
            }.first
        }
        val longTotal = SystemClock.elapsedRealtime() - t0
        val avgStep = if (stepTimes.isEmpty()) 0L else stepTimes.sum() / stepTimes.size

        val benchDir = File(context.cacheDir, "bench-chats").apply { deleteRecursively(); mkdirs() }
        val chats = AssistantChats(AssistantChatStore(benchDir))
        val sid = chats.newSession()
        val bigScreenText = PhoneReading.text(cur)
        val (persistMs, _) = measureMs {
            chats.append(null, sid, AssistantMessage.User("Fill form"))
            repeat(15) { i ->
                val cid = "c$i"
                chats.append(null, sid, AssistantMessage.Reply("", listOf(AssistantCall(cid, "phone_tap", "{\"element\":1}", "Tap", AssistantToolKind.Change))))
                chats.answer(null, sid, AssistantResult(cid, "phone_tap", "Tapped\n\n$bigScreenText", failed = false))
            }
        }
        val (flushMs, _) = measureMs { chats.close(null, sid, began = null) }
        val storedBytes = benchDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        benchDir.deleteRecursively()

        val cumChars = promptCharsHistory.sum()
        val syntheticHistory = buildList {
            add(AssistantMessage.User("Run phone workflow"))
            screenTexts.forEachIndexed { idx, txt ->
                add(AssistantMessage.Results(listOf(AssistantResult("s$idx", "phone_tap", "Tapped\n\n$txt", failed = false))))
            }
        }
        val compactedChars = PhonePromptCompactor.compactHistory(syntheticHistory)
            .filterIsInstance<AssistantMessage.Results>()
            .sumOf { r -> r.results.sumOf { it.output.length } }
        val heapMb = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024 * 1024)
        logLine(
            "7_LONG_AUTONOMOUS: 6steps=${longTotal}ms avgStep=${avgStep}ms persist31writes=${persistMs}ms+flush=${flushMs}ms(${storedBytes}B) " +
                "screensRead=${promptCharsHistory.size} rawChars=$cumChars(~${cumChars / 4}tok) compactedChars=$compactedChars(~${compactedChars / 4}tok) heapMB=$heapMb",
        )
    }

    private fun <T> measureMs(block: () -> T): Pair<Long, T> =
        SystemClock.elapsedRealtime().let { t0 -> val v = block(); (SystemClock.elapsedRealtime() - t0) to v }

    private suspend fun <T> measureSuspendMs(block: suspend () -> T): Pair<Long, T> =
        SystemClock.elapsedRealtime().let { t0 -> val v = block(); (SystemClock.elapsedRealtime() - t0) to v }

    private fun recordScreen(s: PhoneScreen): String = PhoneReading.text(s).also { promptCharsHistory += it.length; screenTexts += it }

    private fun logLine(line: String) {
        report.appendLine(line)
        Log.i(TAG, line)
    }

    private companion object {
        const val TAG = "PhoneBenchmark"
        const val CHROME = "com.android.chrome"
        const val TERMUX = "com.termux"
    }
}
