package dev.icode.mobile.bench

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.net.toUri
import dev.icode.mobile.data.agents.AgentdClient
import dev.icode.mobile.data.agents.OpenCodeDriver
import dev.icode.mobile.data.assistant.SharedPreferencesAssistantProviderStore
import dev.icode.mobile.data.assistant.engine.NativeAssistantEngine
import dev.icode.mobile.data.assistant.tools.AssistantWorkspace
import dev.icode.mobile.data.assistant.tools.PhoneToolChoice
import dev.icode.mobile.data.phone.AndroidPhoneControl
import dev.icode.mobile.data.phone.PhoneLauncher
import dev.icode.mobile.data.phone.PhoneService
import dev.icode.mobile.data.phone.PhoneSnapshotObserver
import dev.icode.mobile.data.phone.shizuku.ShizukuShell
import dev.icode.mobile.data.runtime.RuntimeLayout
import dev.icode.mobile.data.workspace.AndroidICodeGateway
import dev.icode.mobile.data.workspace.ICodeProcess
import dev.icode.mobile.domain.AssistantRules
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Starts the proof runs from the computer, in the debug app as the user has it installed: no test install,
 * so nothing is wiped (docs/phone-control-steps.md, 2.2). The manifest lets only the computer's shell in.
 *
 * `adb shell am broadcast -n dev.icode.mobile.debug/dev.icode.mobile.bench.PhoneProofReceiver`, with
 * `--es jobs growing,form` (all without), `--es way single` or `batch` (both without), `--ei runs 5`
 * (1 without), or `--ez stop true`. `--es tools few` or `old` chooses the phone tools, for these runs and for
 * every turn of the assistant until iCode is closed ([PhoneToolChoice]). `--es model name` says which model the
 * user's chats go to; `--es model ask` has it do the `jobs` with both sets of tools and spends its tokens, `--ei
 * tokens 300000` at most, `--es first few` with those before the old ones, `--es only few` or `old` with one set alone
 * ([PhoneModelRunner]). The answers go to the log as `PhoneProof` and, run by run, to `files/phone-proof/<when>.jsonl`.
 */
class PhoneProofReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        resultData = when {
            intent.getBooleanExtra("stop", false) -> if (work?.isActive == true) "Stopping".also { work?.cancel() } else "Nothing runs"
            work?.isActive == true -> "Runs are under way already"
            intent.hasExtra("tools") -> when (val tools = intent.getStringExtra("tools")) {
                "few", "old" -> "The phone tools are the $tools ones".also { PhoneToolChoice.few = tools == "few" }
                else -> "tools is few or old"
            }
            PhoneService.current.value == null -> "Phone control is off in iCode"
            intent.hasExtra("model") -> withGateway(app) { gateway ->
                when (intent.getStringExtra("model")) {
                    "name" -> model(app, gateway).toString()
                    "ask" -> {
                        val jobs = ProofOrder.of(intent.getStringExtra("jobs"), way = "batch", runs = intent.getIntExtra("runs", 1)).map { it.job }
                        check(gateway.snapshot.value.assistant.turn == null) { "iCode is answering a chat" }
                        asks(app, model(app, gateway), jobs, ProofBudget(intent.getIntExtra("tokens", TOKENS).toLong()), sets(intent.getStringExtra("only"), fewFirst = intent.getStringExtra("first") == "few"))
                    }
                    else -> "model is name or ask"
                }
            }
            else -> runCatching { ProofOrder.of(intent.getStringExtra("jobs"), intent.getStringExtra("way"), intent.getIntExtra("runs", 1)) }.fold(
                onSuccess = { order ->
                    val file = File(app.filesDir, "phone-proof").apply { mkdirs() }.resolve("${System.currentTimeMillis()}.jsonl")
                    work = scope.launch { withPhone(app, file) { runAll(it, order) } }
                    "Started ${order.size} runs: ${file.path}"
                },
                onFailure = { it.message },
            )
        }
    }

    /** [use] of the app's own backend, which is kept for as long as it takes; what is wrong is said. */
    private inline fun withGateway(app: Context, use: (AndroidICodeGateway) -> String): String =
        try { use(ICodeProcess.attach(app)) } catch (wrong: IllegalStateException) { wrong.message.orEmpty() } catch (wrong: IllegalArgumentException) { wrong.message.orEmpty() } finally { ICodeProcess.detach() }

    /** The model the user's chats go to, asked as they ask it: the chosen coding agent's, else the assistant's own. */
    private fun model(app: Context, gateway: AndroidICodeGateway): ProofModel {
        val layout = RuntimeLayout(app)
        val agents = gateway.snapshot.value.codingAgents
        agents.activeAgent?.let { kind ->
            check(kind.capabilities.isOpenCodeProtocol) { "${kind.displayName} cannot be asked by the runs yet" }
            val client = AgentdClient()
            val choice = PhoneAgentModel.Choice(agents.selectedModel[kind], agents.selectedMode[kind], agents.selectedEffort[kind])
            val agent = PhoneAgentModel(OpenCodeDriver(client, kind), client, gateway.execution.agentd::ensureRunning, layout.home, File(layout.home, FOLDER), "${RuntimeLayout.GUEST_HOME}/$FOLDER", choice)
            return ProofModel("${kind.displayName} · ${choice.model ?: "its own model"} · effort ${choice.effort ?: "its own"}", agent::ask)
        }
        val store = SharedPreferencesAssistantProviderStore(app)
        val settings = store.settings()
        val provider = checkNotNull(settings.providers.firstOrNull { it.id == settings.choice?.provider }) { NO_MODEL }
        val spec = checkNotNull(provider.models.firstOrNull { it.id == settings.choice?.model }) { NO_MODEL }
        val engine = NativeAssistantEngine.create()
        val model = engine.model(provider.kind, spec)
        return ProofModel.of(engine, checkNotNull(store.connection(provider.id)) { NO_MODEL }, model, AssistantRules.effortFor(settings.effort, model), AssistantWorkspace(null, layout.paths))
    }

    /** The sets of tools a job is done with, in this order: true for the few. */
    private fun sets(only: String?, fewFirst: Boolean): List<Boolean> = when (only) {
        null -> listOf(fewFirst, !fewFirst)
        "few", "old" -> listOf(only == "few")
        else -> throw IllegalArgumentException("only is few or old")
    }

    /** Has [asked] do each of [jobs] with each of [sets], in turns; spends its tokens. */
    private fun asks(app: Context, asked: ProofModel, jobs: List<ProofJob>, budget: ProofBudget, sets: List<Boolean>): String {
        val file = File(app.filesDir, "phone-proof").apply { mkdirs() }.resolve("${System.currentTimeMillis()}-model.jsonl")
        // Kept past the last screen: a coding agent runs in it.
        ICodeProcess.attach(app)
        work = scope.launch {
            try {
                withPhone(app, file) { bench ->
                    val runner = PhoneModelRunner(bench.phone, PhoneProofScreen.reports, bench.show, asked, budget, clock = SystemClock::elapsedRealtime)
                    jobs.forEachIndexed { index, job ->
                        // Each goes first as often as the other: what the provider still has of the one before helps both alike.
                        (if (index % 2 == 0) sets else sets.reversed()).forEach { few ->
                            if (budget.left <= 0) throw ProofStopped(PhoneModelRunner.SPENT)
                            val result = runner.run(job, ++runs, few)
                            bench.file.appendText("${result.json()}\n")
                            Log.i(TAG, "$result")
                            // A provider that refuses is not asked over and over.
                            if (result.calls.isEmpty() || result.broken == PhoneAgentModel.NEW_ADDRESS) throw ProofStopped(result.broken ?: "The model did nothing")
                        }
                    }
                }
            } finally {
                ICodeProcess.detach()
            }
        }
        return "Started ${jobs.size * sets.size} jobs with $asked: ${file.path}"
    }

    /** What the work has while it lasts: iCode's phone control, the pages, and where its answers go. */
    private class Bench(val app: Context, val phone: AndroidPhoneControl, val show: suspend (ProofCase, Int) -> String, val file: File)

    private suspend fun runAll(bench: Bench, order: List<ProofOrder>) {
        val results = mutableListOf<ProofResult>()
        val runner = PhoneProofRunner(bench.phone, PhoneProofScreen.reports, bench.show, clock = SystemClock::elapsedRealtime, few = PhoneToolChoice.few)
        try {
            order.forEach { (job, batch) ->
                val result = runner.run(job, run = ++runs, batch)
                results += result
                bench.file.appendText("${result.json()}\n")
            }
        } finally {
            "${PhoneProofTally.of(results)}\n${results.size} of ${order.size} runs".trim().lines().forEach { Log.i(TAG, it) }
        }
    }

    /** Does [work] with the phone made ready for it, as in a turn of the assistant, and given back whatever happens. */
    private suspend fun withPhone(app: Context, file: File, work: suspend (Bench) -> Unit) {
        val launcher = PhoneLauncher(app)
        val shizuku = ShizukuShell(app)
        val keyguard = app.getSystemService(KeyguardManager::class.java)
        // As PhoneCoordinator wires it, the "screen changed" check included.
        val phone = AndroidPhoneControl(
            launcher = launcher,
            shizuku = shizuku,
            own = app.packageName,
            observer = PhoneSnapshotObserver(app, launcher, shizuku),
            lockedCheck = { keyguard?.isKeyguardLocked == true },
        )
        // Nobody touches the phone while it works, so it would go dark.
        @Suppress("DEPRECATION")
        val awake = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, "icode:phone-proof")
        awake.acquire(LONGEST_MILLIS)
        // The keyboard stays away from start to end.
        PhoneService.current.value?.setTurnKeyboardSuppressed(true)
        var end = "All done"
        try {
            PhoneProofServer(app.assets.open(PAGE).use { it.readBytes() }, PhoneProofScreen.reports).start().use { server ->
                var tab = false
                work(Bench(app, phone, { case, run -> show(app, phone, launcher, server, case, run, tab).also { if (!case.native) tab = true } }, file))
            }
        } catch (stopped: ProofStopped) {
            end = "Stopped: ${stopped.message}"
        } catch (cancelled: CancellationException) {
            end = "Stopped from the computer"
            throw cancelled
        } catch (broken: Exception) {
            // Said, not thrown: nobody is above to catch it, and iCode would go down with it.
            Log.e(TAG, "Broken", broken)
            end = "Broken: $broken"
        } finally {
            PhoneService.current.value?.setTurnKeyboardSuppressed(false)
            if (awake.isHeld) awake.release()
            Log.i(TAG, "$end: ${file.path}")
        }
    }

    /** Brings [case] to the front; the package that then is. With a [tab] open already, the page in it goes to the next run by itself. */
    private suspend fun show(app: Context, phone: AndroidPhoneControl, launcher: PhoneLauncher, server: PhoneProofServer, case: ProofCase, run: Int, tab: Boolean): String {
        if (case.native) {
            PhoneProofScreen.reports.open(run)
            app.startActivity(PhoneProofScreen.intent(app, case, run))
        } else {
            val address = server.open(case, run)
            if (tab) launcher.openPackage(CHROME) else app.startActivity(Intent(Intent.ACTION_VIEW, address.toUri()).setPackage(CHROME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        // The screen before may still be the one that is read, and its fields take a text that then is gone.
        val name = "$TITLE $run"
        withTimeoutOrNull(SHOWN_MILLIS) {
            while (phone.peekScreen()?.let { it.title == name || it.elements.any { element -> element.inWeb && element.label == name } } != true) delay(LOOK_MILLIS)
        } ?: throw ProofStopped("The screen of run $run does not show")
        return if (case.native) app.packageName else CHROME
    }

    internal companion object {
        /** What each test screen is called, with the number of its run behind it. */
        const val TITLE = "iCode phone proof"
        private const val TAG = "PhoneProof"
        private const val PAGE = "phone-proof.html"
        private const val CHROME = "com.android.chrome"
        private const val SHOWN_MILLIS = 10_000L
        private const val LOOK_MILLIS = 50L
        private const val NO_MODEL = "No model is set up: neither a coding agent nor one of the assistant's own"

        /** Where a coding agent's chats for the runs are, in its home: empty, and gone after. */
        private const val FOLDER = ".icode-phone-proof"
        private const val TOKENS = 300_000
        private const val LONGEST_MILLIS = 60 * 60 * 1000L
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        @Volatile private var work: Job? = null

        /** Counted on for as long as the process lives: no run ever has another's number, nor its texts. */
        @Volatile private var runs = 0
    }
}
