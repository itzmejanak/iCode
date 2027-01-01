package dev.icode.mobile.ui.screens.entry

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.IcodeActionBar
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodePageColumn
import dev.icode.mobile.designsystem.IcodeSetupPage
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeTopBar
import dev.icode.mobile.designsystem.PageHeading
import dev.icode.mobile.designsystem.PrimaryButton
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.RuntimeToolAction
import dev.icode.mobile.domain.RuntimeToolPlan
import dev.icode.mobile.domain.RuntimeToolRules
import dev.icode.mobile.domain.RuntimeToolStep
import dev.icode.mobile.domain.RuntimeToolTree
import dev.icode.mobile.domain.RuntimeToolWork
import dev.icode.mobile.domain.RuntimeTools
import dev.icode.mobile.domain.RuntimeToolsState
import dev.icode.mobile.domain.percentOf
import dev.icode.mobile.domain.setup.SetupTools
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.TerminalOutputBar
import dev.icode.mobile.ui.TerminalOutputSheet

/**
 * Runtime tools wizard (Set Up Tools during onboarding) and SDK Manager (from Settings).
 *
 * Installs progress one by one, each tool a row that fills as on Getting ready, and the
 * full live output in the slide-up [TerminalOutputSheet].
 */
@Composable
fun RuntimeToolsScreen(actions: NavigationActions) {
    val state = LocalICodeSnapshot.current
    val gateway = LocalICodeGateway.current
    val tools = state.runtimeTools
    val installed = tools.installed
    val setup by rememberSaveable { mutableStateOf(tools.offerPending) }
    var custom by rememberSaveable { mutableStateOf(false) }
    var chosen by rememberSaveable(stateSaver = ChoiceSaver) { mutableStateOf<Set<String>?>(null) }
    var open by rememberSaveable(stateSaver = ChoiceSaver) { mutableStateOf<Set<String>?>(null) }
    var accepted by rememberSaveable(stateSaver = ChoiceSaver) { mutableStateOf<Set<String>?>(null) }
    var stepIndex by rememberSaveable { mutableStateOf(0) }
    var applied by rememberSaveable(stateSaver = AppliedSaver) { mutableStateOf<Applied?>(null) }
    var showTerminal by rememberSaveable { mutableStateOf(false) }

    val initial = installed?.let(RuntimeToolRules::initialChoice).orEmpty()
    val choice = if (setup && !custom) initial else chosen ?: initial
    val plan = installed?.let { RuntimeToolRules.plan(choice, it) }
    val work = SetupTools.work(state)
    val steps = RuntimeToolRules.steps(setup, custom, licences = plan?.licences?.isNotEmpty() == true)
    val step = steps[stepIndex.coerceIn(steps.indices)]
    val done = applied != null && work == null && plan?.isEmpty == true
    val atStep = work == null && applied == null

    fun leave() {
        if (actions.canGoBack) actions.back() else actions.replace(Route.LauncherHome)
    }
    fun apply(plan: RuntimeToolPlan) {
        applied = Applied(plan.install.map { it.name }, plan.remove.map { it.name })
        gateway.dispatch(ICodeIntent.ApplyRuntimeTools(choice, accepted.orEmpty()))
    }
    fun finish() {
        gateway.dispatch(ICodeIntent.SkipRuntimeTools)
        leave()
    }
    fun back() = if (stepIndex > 0) stepIndex-- else leave()

    LaunchedEffect(installed) {
        if (installed == null) return@LaunchedEffect
        if (chosen == null) chosen = initial
        if (open == null) open = RuntimeToolTree.opened(initial)
        gateway.dispatch(ICodeIntent.MeasureRuntimeTools)
        gateway.dispatch(ICodeIntent.RefreshStorage)
    }
    BackHandler(enabled = atStep && stepIndex > 0) { back() }

    val page: @Composable ColumnScope.() -> Unit = {
        IcodePageColumn(Modifier.weight(1f)) {
            when {
                work != null -> ToolProgressQueue(work, state) { showTerminal = true }
                done -> applied?.let { ToolsApplied(it) }
                applied != null -> ToolsStarting(tools.measuring)
                else -> {
                    val heading = headingOf(step, setup)
                    PageHeading(heading.first, description = heading.second)
                    when (step) {
                        RuntimeToolStep.InstallType -> InstallTypeChoice(custom, tools, initial) { custom = it }
                        RuntimeToolStep.Select -> ToolList(tools, choice, open.orEmpty(), onChoice = { chosen = it }, onOpen = { open = it })
                        RuntimeToolStep.Verify -> VerifyChanges(plan, tools)
                        RuntimeToolStep.Licence -> plan?.let {
                            LicenceAgreement(it, tools, accepted.orEmpty()) { id, yes ->
                                accepted = if (yes) accepted.orEmpty() + id else accepted.orEmpty() - id
                            }
                        }
                    }
                }
            }
        }
    }

    val bar: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth()) {
            if (work != null) {
                TerminalOutputBar(
                    liveLine = work.failure ?: work.log.lastOrNull() ?: listOfNotNull(work.step, work.item).joinToString(" · "),
                    onClick = { showTerminal = true },
                    label = if (work.failure != null) "Logs" else "Terminal",
                    error = work.failure != null,
                )
            }
            when {
                work?.failure != null -> IcodeActionBar(title = null) {
                    SecondaryButton("Back", {
                        applied = null
                        gateway.dispatch(ICodeIntent.DismissRuntimeTools)
                    })
                    PrimaryButton("Retry", { plan?.let(::apply) }, enabled = plan?.isEmpty == false)
                }
                work != null || (applied != null && !done) -> {
                    val unstoppable = work?.takeUnless { it.cancellable }
                    IcodeActionBar(
                        title = unstoppable?.let { if (it.setup == null) "Packages being set up can't be stopped" else "This step can't be stopped" },
                        caption = unstoppable?.let { if (it.setup == null) "dpkg would be left half done." else "It would be left half done." },
                    ) {
                        if (unstoppable == null) {
                            SecondaryButton("Cancel", { gateway.dispatch(ICodeIntent.CancelRuntimeTools) }, enabled = work?.cancellable == true)
                        }
                        PrimaryButton("Run in Background", ::leave)
                    }
                }
                done -> IcodeActionBar(title = null) {
                    PrimaryButton(if (setup) "Finish" else "Done", {
                        applied = null
                        stepIndex = 0
                        if (setup) leave()
                    })
                }
                else -> StepBar(
                    step = step,
                    last = stepIndex >= steps.lastIndex,
                    setup = setup,
                    plan = plan,
                    accepted = plan?.licences.orEmpty().all { it in accepted.orEmpty() },
                    tools = tools,
                    availableBytes = state.storage?.availableBytes,
                    onBack = ::back,
                    onSkip = ::finish,
                ) {
                    when {
                        stepIndex < steps.lastIndex -> stepIndex++
                        plan == null -> Unit
                        plan.isEmpty -> finish()
                        else -> apply(plan)
                    }
                }
            }
        }
    }

    if (setup) {
        IcodeSetupPage(
            stage = "Set Up Tools",
            stepIndex = 1,
            stepError = work?.failure != null,
            bar = bar,
            content = page,
        )
    } else {
        val topTitle = work?.let { if (it.action == RuntimeToolAction.Install) "Installing Tools" else "Removing Tools" } ?: "Runtime Tools"
        val topSubtitle = work?.let(::workSubtitle) ?: "Ubuntu 24.04 · ${RuntimeTools.all.count(tools::isInstalled)} installed"
        Column(Modifier.fillMaxSize()) {
            IcodeTopBar(
                title = topTitle,
                subtitle = topSubtitle,
                onBack = { if (atStep) back() else leave() },
                actions = {
                    if (atStep) {
                        IconButton(onClick = { actions.navigate(Route.Downloads) }) {
                            Icon(Icons.Outlined.Download, contentDescription = "Downloads", tint = IcodeColors.TextSecondary)
                        }
                    }
                },
            )
            page()
            bar()
        }
    }

    if (showTerminal && work != null) {
        val logLines = work.log.ifEmpty { listOf(work.step) }
        TerminalOutputSheet(
            title = work.headline,
            words = work.failure ?: work.step,
            lines = logLines,
            onClose = { showTerminal = false },
            tone = if (work.failure != null) IcodeTone.Error else IcodeTone.Neutral,
            fraction = if (work.failure != null) 1f else work.overallFraction,
            onOpenTerminal = if (state.runtimeHealthy) {
                { gateway.dispatch(ICodeIntent.OpenOutputInTerminal("runtime-tools", work.headline, logLines)) }
            } else {
                null
            },
        )
    }
}

private fun workSubtitle(work: RuntimeToolWork): String {
    if (work.failure != null) return "Stopped · Tap Logs below"
    val parts = buildList {
        work.place?.let(::add)
        work.overallFraction?.let { add(percentOf(it)) }
        add("Safe to run in background")
    }
    return parts.joinToString(" · ")
}

private fun headingOf(step: RuntimeToolStep, setup: Boolean): Pair<String, String> = when (step) {
    RuntimeToolStep.InstallType -> "Choose your tools" to "Add or remove developer tools anytime in ${RuntimeTools.PAGE}."
    RuntimeToolStep.Select -> "Select tools" to if (setup) "Tick each tool to install." else "Ticked tools are installed. Tick to add, untick to remove."
    RuntimeToolStep.Verify -> if (setup) "Verify settings" to "This is what will be installed." else "Confirm changes" to "This is what will change."
    RuntimeToolStep.Licence -> "License Agreement" to "Read each licence, then accept it to install."
}

@Composable
private fun StepBar(
    step: RuntimeToolStep,
    last: Boolean,
    setup: Boolean,
    plan: RuntimeToolPlan?,
    accepted: Boolean,
    tools: RuntimeToolsState,
    availableBytes: Long?,
    onBack: () -> Unit,
    onSkip: () -> Unit,
    onNext: () -> Unit,
) {
    val first = step == RuntimeToolStep.InstallType || (!setup && step == RuntimeToolStep.Select)
    val forward = when {
        !last -> if (setup || step != RuntimeToolStep.Select) "Next" else "Apply"
        plan == null || plan.isEmpty -> "Finish"
        plan.remove.isEmpty() -> "Install"
        plan.install.isEmpty() -> "Remove"
        else -> "Apply"
    }
    val enabled = plan != null && (setup || step != RuntimeToolStep.Select || !plan.isEmpty) &&
        (step != RuntimeToolStep.Licence || accepted)
    IcodeActionBar(
        title = RuntimeToolRules.cost(plan, tools),
        caption = tools.measureFailure ?: availableBytes?.let { "${ByteSize.format(it)} available" },
        captionColor = if (tools.measureFailure != null) IcodeColors.Error else IcodeColors.TextSecondary,
    ) {
        when {
            setup && first -> SecondaryButton("Skip", onSkip)
            !first -> SecondaryButton("Back", onBack)
        }
        PrimaryButton(forward, onNext, enabled = enabled)
    }
}

internal data class Applied(val installed: List<String>, val removed: List<String>)

private val AppliedSaver = Saver<Applied?, ArrayList<ArrayList<String>>>(
    save = { applied -> applied?.let { arrayListOf(ArrayList(it.installed), ArrayList(it.removed)) } },
    restore = { saved -> Applied(saved[0], saved[1]) },
)

private val ChoiceSaver = Saver<Set<String>?, ArrayList<String>>(
    save = { choice -> choice?.let { ArrayList(it) } },
    restore = { saved -> saved.toSet() },
)

internal fun spoken(names: List<String>): String =
    if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString() + " and " + names.last()

internal val STANDARD_NAMES: String = spoken(RuntimeTools.all.filter { it.id in RuntimeTools.standard }.map { it.name })
