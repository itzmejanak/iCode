package dev.icode.mobile.data.setup

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.LocalModelIntent
import dev.icode.mobile.domain.RuntimeState
import dev.icode.mobile.domain.RuntimeToolRules
import dev.icode.mobile.domain.RuntimeToolWork
import dev.icode.mobile.domain.RuntimeTools
import dev.icode.mobile.domain.SetupIntent
import dev.icode.mobile.domain.SpeechIntent
import dev.icode.mobile.domain.setup.SetupNetwork
import dev.icode.mobile.domain.setup.SetupNews
import dev.icode.mobile.domain.setup.SetupPage
import dev.icode.mobile.domain.setup.SetupPart
import dev.icode.mobile.domain.setup.SetupRules
import dev.icode.mobile.domain.setup.SetupState
import dev.icode.mobile.domain.setup.SetupStep
import dev.icode.mobile.domain.setup.SetupWishes
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelRole
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechWay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Carries out what the user asked for while setting iCode up (docs/first-start-and-setup.md). It keeps their
 * answers and hands the next step ([SetupRules.next]) to the part of iCode that owns it, so a setup goes on
 * in the background and after a restart. What failed waits for Retry: nothing is tried again unasked.
 */
internal class SetupCoordinator(
    private val stateHolder: ICodeStateHolder,
    private val scope: CoroutineScope,
    private val store: SetupStore,
    private val network: Flow<SetupNetwork>,
    /** The recognizer on this phone is to hear with this model. */
    private val hearWith: (String) -> Unit,
    /** It listens from now on. */
    private val listenHere: () -> Unit,
    /** Hands an intent to its owner, not read here as the user's own ([heed]). */
    private val dispatch: (ICodeIntent) -> Unit,
) {
    private val setup: SetupState get() = stateHolder.current.setup

    fun start() {
        scope.launch {
            val kept = store.read() ?: begun().also(store::write)
            stateHolder.update { it.copy(setup = kept.copy(loaded = true, network = it.setup.network, ran = it.setup.ran)) }
            var before = emptySet<SetupStep>()
            stateHolder.snapshot.map(SetupRules::next).distinctUntilChanged().collect { steps ->
                (steps - before).forEach(::take)
                before = steps
            }
        }
        scope.launch { network.collect { way -> stateHolder.update { it.copy(setup = it.setup.copy(network = way)) } } }
        // A run of the tools that ends without them was stopped, or failed: it is not begun again by itself.
        scope.launch {
            var run: RuntimeToolWork? = null
            stateHolder.snapshot.map { it.runtimeTools }.distinctUntilChanged().collect { tools ->
                tools.work?.let {
                    run = it
                    if (setup.wishes.tools != null && SetupPart.Tools !in setup.ran) ran(SetupPart.Tools)
                }
                // It brought all it was to bring: what was added meanwhile has its turn.
                if (tools.work == null && run?.tools?.all(tools::isInstalled) == true) {
                    run = null
                    stateHolder.update { it.copy(setup = it.setup.copy(ran = it.setup.ran - SetupPart.Tools)) }
                }
            }
        }
    }

    /** The first start's pages, unless iCode was set up here before there were any. */
    private suspend fun begun(): SetupState {
        val seen = stateHolder.snapshot.first { it.systemAccess != null && it.workspacesLoaded && it.runtime != RuntimeState.Unknown }
        val known = !seen.web.consentPending || seen.systemAccess?.offered.orEmpty().isNotEmpty() || seen.workspaces.isNotEmpty() || seen.assistant.settings.ready
        return SetupState(answered = if (known) SetupPage.entries.toSet() else emptySet(), known = known)
    }

    private fun take(step: SetupStep) {
        when (step) {
            SetupStep.InstallLinux -> dispatch(stateHolder.current.runtimeInstallReason.intent)
            is SetupStep.InstallTools -> {
                // What is there already stays.
                val installed = stateHolder.current.runtimeTools.installed ?: return
                val here = RuntimeTools.all.filter { RuntimeToolRules.isInstalled(it, installed) }.map { it.id }
                dispatch(ICodeIntent.ApplyRuntimeTools(RuntimeToolRules.withRequirements(step.tools + here), step.licences))
            }
            is SetupStep.InstallAgent -> {
                dispatch(CodingAgentIntent.InstallAgent(step.agent, update = false))
                ran(SetupPart.Assistant)
            }
            is SetupStep.UseAgent -> dispatch(CodingAgentIntent.ChooseAgent(step.agent))
            is SetupStep.DownloadListening -> {
                dispatch(LocalModelIntent.Download(step.model))
                ran(SetupPart.Listening)
            }
            is SetupStep.UseListening -> {
                listenHere()
                wish { it.copy(listening = null) }
            }
            is SetupStep.Done -> wish {
                when (step.part) {
                    SetupPart.Linux -> it.copy(linux = false)
                    SetupPart.Tools -> it.copy(tools = null, licences = emptySet())
                    SetupPart.Assistant -> it.copy(agent = null, model = null)
                    SetupPart.Listening -> it.copy(listening = null)
                }
            }
        }
    }

    fun handle(intent: SetupIntent) {
        when (intent) {
            is SetupIntent.Answered -> keep { it.copy(answered = it.answered + intent.page) }
            is SetupIntent.SetUpAgent -> begin(SetupPart.Assistant, SetupPart.Tools) { it.copy(linux = false, tools = toolsToBring(it), agent = intent.agent, model = null) }
            is SetupIntent.SetUpModel -> begin(SetupPart.Tools) {
                it.copy(linux = !SetupRules.hasLinux(stateHolder.current), tools = toolsToBring(it), agent = null, model = intent.provider)
            }
            is SetupIntent.AddTools -> keep {
                val tools = RuntimeToolRules.withRequirements(it.wishes.tools.orEmpty() + intent.tools)
                it.copy(wishes = it.wishes.copy(tools = tools, licences = it.wishes.licences + intent.licences), ran = it.ran - SetupPart.Tools)
            }
            is SetupIntent.Later -> keep {
                it.copy(answered = if (intent.all) SetupPage.entries.toSet() else it.answered + SetupPage.Assistant, news = SetupNews.Offer)
            }
            is SetupIntent.ListenHere -> {
                hearWith(intent.model)
                keep { it.copy(wishes = it.wishes.copy(listening = intent.model), ran = it.ran - SetupPart.Listening, listeningAnswered = true) }
                // One whose download stopped is asked for again: it goes on where it was.
                if (stateHolder.current.voice.localModels.downloads.any { it.modelId == intent.model && it.error != null }) retry(SetupPart.Listening)
            }
            SetupIntent.ListenWithAndroid -> {
                keep { it.copy(wishes = it.wishes.copy(listening = null), listeningAnswered = true) }
                dispatch(SpeechIntent.Use(SpeechProvider.ANDROID, SpeechWay.Listening))
            }
            is SetupIntent.Retry -> retry(intent.part)
            SetupIntent.BarSeen -> keep { it.copy(news = null) }
        }
    }

    private fun retry(part: SetupPart) {
        val snapshot = stateHolder.current
        when (part) {
            SetupPart.Linux -> dispatch(snapshot.runtimeInstallReason.intent)
            SetupPart.Tools -> dispatch(ICodeIntent.DismissRuntimeTools)
            SetupPart.Assistant -> if (!snapshot.codingAgents.checked) dispatch(CodingAgentIntent.RefreshAgents)
            SetupPart.Listening -> snapshot.setup.wishes.listening?.let { return dispatch(LocalModelIntent.Download(it)) }
        }
        stateHolder.update { it.copy(setup = it.setup.copy(ran = it.setup.ran - part)) }
    }

    /** The user's own way with a part goes before what a setup was still to do with it. */
    fun heed(intent: ICodeIntent) {
        val wishes = setup.wishes
        when (intent) {
            is CodingAgentIntent.ChooseAgent -> if (wishes.agent != null && intent.kind != wishes.agent) wish { it.copy(agent = null) }
            is CodingAgentIntent.ChooseAgentAndModel -> if (wishes.agent != null && intent.kind != wishes.agent) wish { it.copy(agent = null) }
            is CodingAgentIntent.UninstallAgent -> if (intent.kind == wishes.agent) wish { it.copy(agent = null) }
            is CodingAgentIntent.DismissInstallJob -> if (intent.kind == wishes.agent) wish { it.copy(agent = null) }
            is ICodeIntent.ApplyRuntimeTools, ICodeIntent.SkipRuntimeTools -> if (wishes.tools != null) wish { it.copy(tools = null) }
            is SpeechIntent.Use -> if (intent.way == SpeechWay.Listening) listenerChosen()
            is SpeechIntent.UseHere -> if (LocalModelCatalog.byId(intent.modelId)?.role == LocalModelRole.Stt) listenerChosen()
            is LocalModelIntent.CancelDownload -> if (intent.modelId == wishes.listening) wish { it.copy(listening = null) }
            is LocalModelIntent.Remove -> if (intent.modelId == wishes.listening) wish { it.copy(listening = null) }
            else -> Unit
        }
    }

    private fun listenerChosen() = keep { it.copy(wishes = it.wishes.copy(listening = null), listeningAnswered = true) }

    /** The standard tools come with a Linux that is still to come, or whose tools were never chosen. */
    private fun toolsToBring(wishes: SetupWishes): Set<String>? =
        if (!SetupRules.hasLinux(stateHolder.current) || stateHolder.current.runtimeTools.offerPending) wishes.tools ?: RuntimeTools.standard else wishes.tools

    private fun begin(vararg again: SetupPart, change: (SetupWishes) -> SetupWishes) {
        keep { it.copy(wishes = change(it.wishes), ran = it.ran - again.toSet(), news = SetupNews.Ready) }
        // A Linux that failed before is tried again: the user asked for what needs it.
        if (stateHolder.current.runtime is RuntimeState.Failed) retry(SetupPart.Linux)
    }

    private fun wish(change: (SetupWishes) -> SetupWishes) = keep { it.copy(wishes = change(it.wishes)) }

    private fun keep(change: (SetupState) -> SetupState) = synchronized(store) {
        stateHolder.update { it.copy(setup = change(it.setup)) }
        store.write(setup)
    }

    private fun ran(part: SetupPart) = stateHolder.update { it.copy(setup = it.setup.copy(ran = it.setup.ran + part)) }
}
