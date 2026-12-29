package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.AssistantPermissionNeededException
import dev.icode.mobile.data.assistant.AssistantPicture
import dev.icode.mobile.data.assistant.AssistantStep
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.phone.PhoneCaptureResult
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.domain.phone.PhoneErrorCode
import dev.icode.mobile.domain.phone.PhoneReading
import dev.icode.mobile.domain.phone.PhoneScreen
import dev.icode.mobile.domain.phone.PhoneShot
import kotlin.coroutines.cancellation.CancellationException

/** What every phone tool that acts builds on ([dev.icode.mobile.data.assistant.AssistantTool.buildsOn]): the phone as the action before it left it. */
internal const val ON_THE_PHONE = "phone"

/** The phone's screen as the model gets it: its text, with a picture where the text is not enough, and what the picture's points mean. */
internal class PhoneScreens(private val phone: PhoneControl, private val step: AssistantStep) {
    /** The last picture sent: gone whenever a screen read without one supersedes it. */
    @Volatile private var lastShot: PhoneShot? = null

    suspend fun read(picture: Boolean = false): String = format(phone.screen(), picture)

    /**
     * [refused] with the screen as it is now, so the model goes on without asking for it, pictured again
     * when it was working from a picture. As it was when the user stopped the phone, a permission is
     * asked for, or the screen cannot be read.
     */
    suspend fun with(refused: AssistantToolException): AssistantToolException {
        val words = refused.message.orEmpty()
        if (refused is AssistantPermissionNeededException || words.startsWith("[${PhoneErrorCode.USER_INTERRUPTED.wire}]")) return refused
        return try {
            AssistantToolException("$words\n\n${read(picture = lastShot != null)}")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            refused
        }
    }

    suspend fun format(screen: PhoneScreen, picture: Boolean): String {
        val text = PhoneReading.text(screen)
        val opaqueTerminal = screen.hasOpaqueTerminal
        val needsPicture = picture || screen.elements.isEmpty() || opaqueTerminal
        if (!needsPicture) {
            lastShot = null
            return text
        }
        if (!step.seesPictures) {
            lastShot = null
            return when {
                opaqueTerminal -> "$text\n\n(Terminal output is drawn on a canvas with no accessibility text, and this model cannot see pictures.)"
                picture -> "$text\n\n(This model does not see pictures: the text is all there is.)"
                else -> text
            }
        }
        val shot = when (val captured = phone.capture(marked = screen.elements.isNotEmpty(), highDetail = screen.hasTerminal || opaqueTerminal)) {
            is PhoneCaptureResult.Success -> captured.shot
            is PhoneCaptureResult.Failed -> {
                lastShot = null
                return "$text\n\n(Android gave no picture: ${captured.reason}.)"
            }
        }
        step.leave(AssistantPicture(shot.jpeg))
        lastShot = shot
        val terminalHint = if (opaqueTerminal) " Terminal output is drawn on a canvas without accessibility text: read it directly from the picture." else ""
        return "$text\n\nA picture of the screen, ${shot.width}×${shot.height} (numbered boxes match the elements above), goes with this result: tap by element number or picture x, y.$terminalHint"
    }

    /** The last picture's point ([x], [y]), on the screen. */
    fun point(x: Int, y: Int): Pair<Int, Int> {
        val shot = lastShot ?: throw AssistantToolException("Look at the screen first: x and y are the picture's")
        return shot.onScreen(x, y)
    }
}
