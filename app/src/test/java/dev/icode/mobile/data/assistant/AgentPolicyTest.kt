package dev.icode.mobile.data.assistant

import dev.icode.mobile.data.assistant.tools.AssistantWorkspace
import dev.icode.mobile.data.assistant.tools.PhoneBatchTools
import dev.icode.mobile.data.assistant.tools.TestRuntime
import dev.icode.mobile.data.git.CliGitService
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.data.workspace.WorkspaceRoot
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.AgentPolicyIntent
import dev.icode.mobile.domain.AssistantMode
import dev.icode.mobile.domain.HandOverBoundary
import dev.icode.mobile.domain.PhoneBatchCapacity
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantModel
import dev.icode.mobile.domain.AssistantModelSpec
import dev.icode.mobile.domain.AssistantPause
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.phone.ControlTier
import dev.icode.mobile.domain.phone.PhonePolicyCategory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AgentPolicyTest {
    @get:Rule val temp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun `check-in steps persist across restarts and clamp within bounds`() {
        val prefs = InMemoryPreferences()
        val stateHolder = ICodeStateHolder()
        val first = AgentPolicyCoordinator(prefs, stateHolder).also { it.start() }
        assertEquals(AgentPolicy.DEFAULT_CHECK_IN_STEPS, stateHolder.current.agentPolicy.checkInSteps)

        first.handle(AgentPolicyIntent.SetCheckInSteps(65))
        assertEquals(65, first.current.checkInSteps)
        assertEquals(65, stateHolder.current.agentPolicy.checkInSteps)

        first.handle(AgentPolicyIntent.SetCheckInSteps(999))
        assertEquals(AgentPolicy.MAX_CHECK_IN_STEPS, first.current.checkInSteps)

        first.handle(AgentPolicyIntent.SetCheckInSteps(1))
        assertEquals(AgentPolicy.MIN_CHECK_IN_STEPS, first.current.checkInSteps)

        first.handle(AgentPolicyIntent.SetCheckInSteps(55))
        val secondState = ICodeStateHolder()
        val reopened = AgentPolicyCoordinator(prefs, secondState).also { it.start() }
        assertEquals(55, reopened.current.checkInSteps)
        assertEquals(55, secondState.current.agentPolicy.checkInSteps)
    }

    @Test
    fun `shared policy capability reads and updates the exact same owner with approval required`() = runBlocking {
        val stateHolder = ICodeStateHolder()
        val coordinator = AgentPolicyCoordinator(InMemoryPreferences(), stateHolder).also { it.start() }
        val getTool = GetAgentPolicyTool(coordinator)
        val setTool = SetAgentPolicyTool(coordinator)

        assertTrue(setTool.asksAlways)
        assertTrue(getTool.run(JSONObject()).contains("check_in_steps: 40"))

        val updatedText = setTool.run(JSONObject().put("check_in_steps", 75))
        assertEquals(75, coordinator.current.checkInSteps)
        assertEquals(75, stateHolder.current.agentPolicy.checkInSteps)
        assertTrue(updatedText.contains("check_in_steps: 75"))
    }

    @Test
    fun `smart batching policy persists, updates tool schemas, and toggles cleanly via UI or agent tool`() = runBlocking {
        val prefs = InMemoryPreferences()
        val stateHolder = ICodeStateHolder()
        val policy = AgentPolicyCoordinator(prefs, stateHolder).also { it.start() }

        assertTrue(policy.current.smartBatching)
        assertEquals(PhoneBatchCapacity.AUTO_MAX_FIELDS, policy.current.phoneBatch.maxFields)
        assertEquals(PhoneBatchCapacity.AUTO_MAX_STEPS, policy.current.phoneBatch.maxSteps)
        assertTrue(PhoneBatchTools.fillParams(policy.current.phoneBatch).first().description.contains("${PhoneBatchCapacity.AUTO_MAX_FIELDS}"))

        val setTool = SetAgentPolicyTool(policy)
        val out = setTool.run(JSONObject().put("smart_batching", false))
        assertFalse(policy.current.smartBatching)
        assertEquals(1, policy.current.phoneBatch.maxFields)
        assertEquals(1, policy.current.phoneBatch.maxSteps)
        assertTrue(out.contains("step-by-step"))
        assertTrue(PhoneBatchTools.actionsParams(policy.current.phoneBatch).first().description.contains("1 step"))

        val reopened = AgentPolicyCoordinator(prefs, ICodeStateHolder()).also { it.start() }
        assertFalse(reopened.current.smartBatching)

        reopened.handle(AgentPolicyIntent.SetSmartBatching(true))
        assertTrue(reopened.current.smartBatching)
    }

    @Test
    fun `operating guidance and hand-over boundaries persist, render into instructions, and share one capability`() = runBlocking {
        val prefs = InMemoryPreferences()
        val stateHolder = ICodeStateHolder()
        val coordinator = AgentPolicyCoordinator(prefs, stateHolder).also { it.start() }
        val capability = agentPolicyCapability(coordinator)

        assertTrue("core_security_hand_over" in capability.userOnlyBoundaries)
        assertTrue("auto_compact_safety" in capability.userOnlyBoundaries)

        coordinator.handle(AgentPolicyIntent.ToggleHandOverBoundary(HandOverBoundary.SendingMessages))
        coordinator.handle(AgentPolicyIntent.ToggleHandOverBoundary(HandOverBoundary.DeletingData))
        coordinator.handle(AgentPolicyIntent.SetCustomInstructions("  Run tests after edits.  "))

        assertEquals(setOf(HandOverBoundary.SendingMessages, HandOverBoundary.DeletingData), coordinator.current.extraHandOvers)
        assertEquals("Run tests after edits.", coordinator.current.customInstructions)

        val reopened = AgentPolicyCoordinator(prefs, ICodeStateHolder()).also { it.start() }
        assertEquals(coordinator.current, reopened.current)

        val getTool = GetAgentPolicyTool(reopened)
        val setTool = SetAgentPolicyTool(reopened)
        val report = getTool.run(JSONObject())
        assertTrue(report.contains("security_hand_over: ALWAYS"))
        assertTrue(report.contains("sending_messages"))
        assertTrue(report.contains("Run tests after edits."))

        val prompt = AssistantInstructions.of(
            workspace = AssistantWorkspace(workspace = null, paths = TestRuntime(temp.newFolder("guidance-runtime")).paths),
            mode = AssistantMode.Code,
            permission = AssistantPermission.AskFirst,
            summary = null,
            phoneTools = true,
            policy = reopened.current,
        )
        assertTrue(prompt.contains("Security hand-over (always): Passwords, Payments, CAPTCHAs"))
        assertTrue(prompt.contains("sending messages, emails, or public posts"))
        assertTrue(prompt.contains("deleting accounts, messages, or user data"))
        assertTrue(prompt.contains("Run tests after edits."))

        // Tool can update & clear optional fields while invalid boundary IDs fail cleanly.
        val invalid = runCatching { setTool.run(JSONObject().put("extra_hand_overs", "unknown_rule")) }
        assertTrue(invalid.isFailure)

        setTool.run(JSONObject().put("extra_hand_overs", "submitting_forms").put("custom_instructions", ""))
        assertEquals(setOf(HandOverBoundary.SubmittingForms), reopened.current.extraHandOvers)
        assertEquals("", reopened.current.customInstructions)
    }

    @Test
    fun `assistant turns honor shared check-in budget and include it in instructions`() = runBlocking {
        val stateHolder = ICodeStateHolder()
        val policy = AgentPolicyCoordinator(InMemoryPreferences(), stateHolder).also {
            it.start()
            it.setCheckInSteps(15)
        }
        val providers = SharedPreferencesAssistantProviderStore(InMemoryPreferences(), { it }, { it })
        providers.saveProvider("", AssistantProviderKind.OpenAI, "OpenAI", null, "sk-test", listOf(AssistantModelSpec("gpt-5")))
        providers.setPermission(AssistantPermission.FullAccess)
        val runtime = TestRuntime(temp.newFolder("runtime"))
        var seenMaxSteps = -1
        var seenInstructions = ""
        var firstPass = true

        val engine = object : AssistantEngine {
            override val catalogue = mapOf(AssistantProviderKind.OpenAI to listOf(AssistantModel("gpt-5", 100_000, known = true)))
            override fun model(kind: AssistantProviderKind, spec: AssistantModelSpec) = AssistantModel(spec.id, 100_000)
            override suspend fun available(connection: AssistantConnection) = emptyList<AssistantModel>()
            override suspend fun run(turn: AssistantTurnRequest, events: AssistantEvents) {
                seenMaxSteps = turn.maxSteps
                seenInstructions = turn.instructions
                if (firstPass) {
                    firstPass = false
                    throw AssistantStepLimitException()
                }
                events.replied(AssistantMessage.Reply("Done"))
            }
            override suspend fun compact(connection: AssistantConnection, model: AssistantModel, instructions: String, history: List<AssistantMessage>) = ""
            override suspend fun answer(connection: AssistantConnection, model: AssistantModel, instructions: String, request: String) = ""
        }

        val assistant = AssistantCoordinator(
            stateHolder = stateHolder,
            scope = scope,
            engine = engine,
            providers = providers,
            chats = AssistantChats(AssistantChatStore(temp.newFolder("chats"))),
            tools = { _, _, _ -> emptyList() },
            activeRoot = { runtime.root.path },
            describe = { WorkspaceRoot("app", it, "/workspace/app") },
            paths = runtime.paths,
            attachments = { openText -> AssistantAttachments({ error("unused") }, { it }, openText, readText = { error("unused") }) },
            git = { _, _ -> CliGitService.CommandResult(0, "", "") },
            storageAccess = { true },
            policy = policy::current,
        )
        assistant.start()
        withTimeout(5_000) { while (!stateHolder.current.assistant.settings.ready) delay(10) }
        assistant.handle(ICodeIntent.OpenAssistant(inWorkspace = true))
        withTimeout(5_000) { while (!stateHolder.current.assistant.opened) delay(10) }

        assistant.handle(ICodeIntent.SendAssistantMessage("Do long work"))
        withTimeout(5_000) { while (stateHolder.current.assistant.pause == null) delay(10) }

        assertEquals(15, seenMaxSteps)
        assertTrue(seenInstructions.contains("up to 15 tool steps"))
        assertEquals(AssistantPause.Kind.StepLimit, stateHolder.current.assistant.pause!!.kind)
        assertTrue(stateHolder.current.assistant.pause!!.detail.contains("15 steps"))

        assistant.handle(ICodeIntent.ContinueAssistant)
        withTimeout(5_000) { while (stateHolder.current.assistant.running) delay(10) }
    }

    @Test
    fun `phone capability tiers persist in AgentPolicyCoordinator and round-trip via shared policy tools`() = runBlocking {
        val prefs = InMemoryPreferences()
        val stateHolder = ICodeStateHolder()
        val coordinator = AgentPolicyCoordinator(prefs, stateHolder).also { it.start() }
        val getTool = GetAgentPolicyTool(coordinator)
        val setTool = SetAgentPolicyTool(coordinator)

        assertEquals(ControlTier.Confirm, coordinator.current.tierFor(PhonePolicyCategory.ClipboardRead))
        assertTrue(getTool.run(JSONObject()).contains("clipboard_read: confirm"))

        coordinator.handle(AgentPolicyIntent.SetPhoneCapabilityTier(PhonePolicyCategory.PackageCatalog, ControlTier.Never))
        val reopened = AgentPolicyCoordinator(prefs, ICodeStateHolder()).also { it.start() }
        assertEquals(ControlTier.Never, reopened.current.tierFor(PhonePolicyCategory.PackageCatalog))

        val bad = runCatching { setTool.run(JSONObject().put("phone_tiers", "nope=confirm")) }
        assertTrue(bad.isFailure)
        val updated = setTool.run(JSONObject().put("phone_tiers", "package_catalog=confirm,clipboard_read=free"))
        assertEquals(ControlTier.Confirm, coordinator.current.tierFor(PhonePolicyCategory.PackageCatalog))
        assertEquals(ControlTier.Free, coordinator.current.tierFor(PhonePolicyCategory.ClipboardRead))
        assertTrue(updated.contains("clipboard_read: free"))

        coordinator.handle(AgentPolicyIntent.ResetPhoneCapabilityTiers)
        assertEquals(ControlTier.Confirm, coordinator.current.tierFor(PhonePolicyCategory.ClipboardRead))
        assertEquals(ControlTier.Notify, coordinator.current.tierFor(PhonePolicyCategory.PackageCatalog))
    }

    @Test
    fun `ApplyPhonePolicyPreset persists Strict and Reset restores Balanced`() {
        val prefs = InMemoryPreferences()
        val coordinator = AgentPolicyCoordinator(prefs, ICodeStateHolder()).also { it.start() }

        coordinator.handle(AgentPolicyIntent.ApplyPhonePolicyPreset(dev.icode.mobile.domain.phone.PhonePolicyPreset.Strict))
        val reopened = AgentPolicyCoordinator(prefs, ICodeStateHolder()).also { it.start() }
        assertEquals(
            dev.icode.mobile.domain.phone.PhonePolicyPreset.Strict,
            dev.icode.mobile.domain.phone.PhonePolicyPresets.activePreset(reopened.current),
        )
        assertEquals(ControlTier.Never, reopened.current.tierFor(PhonePolicyCategory.PackageManagement))
        assertEquals(ControlTier.Notify, reopened.current.tierFor(PhonePolicyCategory.UiObservation))

        reopened.handle(AgentPolicyIntent.ResetPhoneCapabilityTiers)
        assertTrue(dev.icode.mobile.domain.phone.PhonePolicyPresets.isDefault(reopened.current))
    }
}
