package dev.icode.mobile.ui.phone

import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.designsystem.IcodeTheme
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.ICodeGateway
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.voice.VoiceState
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.screens.tools.AssistantPickers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Verifies on-device that [FloatingChatBody] opens long current and previous sessions directly at
 * the latest message without composing/scrolling through earlier history, and preserves visual
 * top-to-bottom order on short chats.
 */
@RunWith(AndroidJUnit4::class)
class FloatingChatScrollDeviceTest {
    @get:Rule
    val rule = createComposeRule()

    private val fakeGateway = object : ICodeGateway {
        override val snapshot = MutableStateFlow(ICodeStateHolder.emptySnapshot())
        override fun dispatch(intent: ICodeIntent) = Unit
    }

    private val presence = PhonePresence()

    private val actions = PanelActions(
        dispatch = {},
        send = {},
        retry = {},
        editMessage = {},
        listen = {},
        type = {},
        talk = {},
        stop = {},
        close = {},
        showApp = {},
        open = {},
        toggleAdd = {},
        openModel = {},
        openChats = {},
        openInICode = {},
        openFileInEditor = {},
        openDiffInICode = {},
        openTerminalSession = {},
        providers = {},
        agents = {},
        settings = {},
        persistDraft = {},
        allow = {},
        dismissPermission = {},
        turnOnPhone = {},
        answer = {}, helpVoice = { _, _ -> },
        pickers = AssistantPickers({}, {}, null, null),
    )

    private fun longRows(prefix: String, pairs: Int): List<AssistantEntry> = buildList(pairs * 2) {
        repeat(pairs) { i ->
            add(AssistantEntry.Said("m${i * 2}", "$prefix user message #$i"))
            add(AssistantEntry.Answer("m${i * 2 + 1}", "$prefix assistant reply #$i with enough detail to span lines cleanly."))
        }
    }

    @Test
    fun longCurrentAndSwitchedPreviousChatsOpenDirectlyAtLatestMessage() {
        var currentState by mutableStateOf(AssistantState(opened = true, session = "chat-current"))
        var currentRows by mutableStateOf(longRows("Current", pairs = 150))

        rule.setContent {
            IcodeTheme {
                CompositionLocalProvider(LocalICodeGateway provides fakeGateway) {
                    FloatingChatBody(
                        state = currentState,
                        voice = VoiceState(),
                        mcpQuestion = null,
                        agents = CodingAgentsState(),
                        lastAppLabel = null,
                        rows = currentRows,
                        lookingWhileWorking = false,
                        presence = presence,
                        actions = actions,
                        modifier = Modifier.heightIn(max = 360.dp),
                    )
                }
            }
        }
        rule.waitForIdle()

        // Latest reply is immediately visible; message #0 is never composed or scrolled past.
        rule.onNodeWithText("Current assistant reply #149", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Current user message #0", substring = true).assertDoesNotExist()

        // Switching to a 200-turn previous chat opens immediately at its latest message too.
        rule.runOnUiThread {
            currentState = AssistantState(opened = true, session = "chat-previous")
            currentRows = longRows("Previous", pairs = 200)
        }
        rule.waitForIdle()

        rule.onNodeWithText("Previous assistant reply #199", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Previous user message #0", substring = true).assertDoesNotExist()
    }

    @Test
    fun shortChatPreservesChronologicalTopToBottomVisualOrder() {
        val rows = listOf(
            AssistantEntry.Said("m0", "Short user prompt"),
            AssistantEntry.Answer("m1", "Short assistant reply"),
        )
        rule.setContent {
            IcodeTheme {
                CompositionLocalProvider(LocalICodeGateway provides fakeGateway) {
                    FloatingChatBody(
                        state = AssistantState(opened = true, session = "chat-short"),
                        voice = VoiceState(),
                        mcpQuestion = null,
                        agents = CodingAgentsState(),
                        lastAppLabel = null,
                        rows = rows,
                        lookingWhileWorking = false,
                        presence = presence,
                        actions = actions,
                        modifier = Modifier.heightIn(max = 360.dp),
                    )
                }
            }
        }
        rule.waitForIdle()

        val userBounds = rule.onNodeWithText("Short user prompt").assertIsDisplayed().getUnclippedBoundsInRoot()
        val replyBounds = rule.onNodeWithText("Short assistant reply").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("User bubble ($userBounds) must sit above assistant reply ($replyBounds)", userBounds.top < replyBounds.top)
    }
}
