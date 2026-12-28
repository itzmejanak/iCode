package dev.icode.mobile.ui.phone

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.icode.mobile.designsystem.IcodeTheme
import dev.icode.mobile.domain.AssistantPause
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.phone.PhoneOverlay
import dev.icode.mobile.ui.screens.tools.AssistantPickers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Verifies Issue #54 on the actual device screen: [DoneNote] never clips its "Chat" or "Dismiss"
 * controls even with long summaries and enlarged UI text scale, supports swipe dismissal,
 * [AskingCard] toggles cleanly between bottom and top edges without clipping actions, and
 * [PhoneBubble]'s working pill fits cleanly inside the viewport.
 */
@RunWith(AndroidJUnit4::class)
class PhoneStatusDeviceTest {
    @get:Rule
    val rule = createComposeRule()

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
        dismissPermission = {},
        pickers = AssistantPickers({}, {}, null, null),
    )

    @Test
    fun doneNoteNeverClipsChatOrDismissAtNormalAndLargeTextScale() {
        var scale by mutableStateOf(100)
        var chatClicks = 0
        var dismissClicks = 0
        val longSummary = "Opened Termux, created the release build folder, exported all diagnostics, and verified the package output on your device."

        rule.setContent {
            IcodeTheme(uiTextScalePercent = scale) {
                Box(Modifier.fillMaxWidth().testTag("root"), contentAlignment = Alignment.TopCenter) {
                    DoneNote(
                        note = longSummary,
                        onChat = { chatClicks++ },
                        onDismiss = { dismissClicks++ },
                    )
                }
            }
        }
        rule.waitForIdle()

        listOf(100, 135).forEach { percent ->
            rule.runOnUiThread { scale = percent }
            rule.waitForIdle()

            val rootBounds = rule.onNodeWithTag("root").getUnclippedBoundsInRoot()
            val chatBounds = rule.onNodeWithText("Chat").assertIsDisplayed().getUnclippedBoundsInRoot()
            val dismissBounds = rule.onNodeWithContentDescription("Dismiss").assertIsDisplayed().getUnclippedBoundsInRoot()

            assertTrue("Chat left (${chatBounds.left}) must be >= 0 at $percent%", chatBounds.left >= 0.dp)
            assertTrue("Chat right (${chatBounds.right}) must fit within root (${rootBounds.right}) at $percent%", chatBounds.right <= rootBounds.right)
            assertTrue("Chat width (${chatBounds.width}) must stay legible at $percent%", chatBounds.width >= 30.dp)
            assertTrue("Dismiss right (${dismissBounds.right}) must fit within root (${rootBounds.right}) at $percent%", dismissBounds.right <= rootBounds.right)
            assertTrue("Dismiss (${dismissBounds.left}) must sit to the right of Chat (${chatBounds.right}) at $percent%", dismissBounds.left >= chatBounds.right)
        }

        rule.onNodeWithText("Chat").performClick()
        rule.onNodeWithContentDescription("Dismiss").performClick()
        assertEquals(1, chatClicks)
        assertEquals(1, dismissClicks)
    }

    @Test
    fun doneNoteDismissesOnSwipeUp() {
        var dismissed = 0
        rule.setContent {
            IcodeTheme {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    DoneNote(
                        note = "Finished updating settings in Chrome.",
                        onChat = {},
                        onDismiss = { dismissed++ },
                    )
                }
            }
        }
        rule.waitForIdle()

        rule.onNodeWithText("Done", substring = true).performTouchInput { swipeUp(endY = top - 160f) }
        rule.waitForIdle()
        assertEquals(1, dismissed)
    }

    @Test
    fun askingCardTogglesEdgeAndKeepsActionsUnclipped() {
        var atTop by mutableStateOf(false)
        val pause = AssistantPause(
            kind = AssistantPause.Kind.HandOver,
            detail = "Sign in to your account in the browser, then tap Done so the assistant can continue cleanly.",
        )

        rule.setContent {
            IcodeTheme {
                Box(Modifier.fillMaxWidth().testTag("root")) {
                    AskingCard(
                        state = AssistantState(opened = true, pause = pause),
                        mcpQuestion = null,
                        atTop = atTop,
                        onToggleEdge = { atTop = !atTop },
                        actions = actions,
                    )
                }
            }
        }
        rule.waitForIdle()

        val rootBounds = rule.onNodeWithTag("root").getUnclippedBoundsInRoot()
        val stopBounds = rule.onNodeWithText("Stop").assertIsDisplayed().getUnclippedBoundsInRoot()
        val doneBounds = rule.onNodeWithText("Done").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("Stop must stay inside root", stopBounds.right <= rootBounds.right && stopBounds.height >= 36.dp)
        assertTrue("Done must stay inside root", doneBounds.right <= rootBounds.right && doneBounds.height >= 36.dp)

        rule.onNodeWithContentDescription("Move card to top").assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertTrue("Expected askingAtTop to flip true", atTop)
        rule.onNodeWithContentDescription("Move card to bottom").assertIsDisplayed()
    }

    @Test
    fun handsOffStepPillFitsWithinViewportOnSideDock() {
        val overlay = PhoneOverlay(
            bubble = true,
            glow = PhoneOverlay.Glow.On,
            look = PhoneOverlay.Look.Acting,
            working = true,
            asking = false,
            step = "Waiting for the browser page to finish loading search results",
        )
        rule.setContent {
            IcodeTheme {
                Box(Modifier.fillMaxWidth().testTag("root"), contentAlignment = Alignment.CenterEnd) {
                    PhoneBubble(
                        view = BubbleView(
                            overlay = overlay,
                            open = false,
                            tucked = false,
                            handsOffStep = overlay.step,
                            dockedEdge = BubbleEdge.Right,
                        ),
                        actions = BubbleActions({}, {}, {}),
                    )
                }
            }
        }
        rule.waitForIdle()

        val rootBounds = rule.onNodeWithTag("root").getUnclippedBoundsInRoot()
        val stepBounds = rule.onNodeWithText("Waiting for the browser", substring = true).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("Step pill (${stepBounds.left}..${stepBounds.right}) must fit inside root (${rootBounds.left}..${rootBounds.right})", stepBounds.left >= 0.dp && stepBounds.right <= rootBounds.right)
    }
}
