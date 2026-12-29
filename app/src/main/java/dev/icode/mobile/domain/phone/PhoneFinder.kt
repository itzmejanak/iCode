package dev.icode.mobile.domain.phone

/** What the steps of one batch look for on a screen that is still changing: a control by its words, an option of a list, words that are to appear. */
internal class PhoneFinder(
    private val clock: () -> Long,
    private val phone: PhoneEngine.Phone,
    private val refusal: (app: String) -> String?,
) {
    /** The option was tapped, and the control is still set to another. */
    class Unproven(message: String) : PhoneException(message)

    /** The control the step before tapped. */
    private var pressed: Int? = null

    fun did(step: PhoneStep, number: Int?) {
        pressed = when (step) { is PhoneStep.Tap -> number; is PhoneStep.Wait, is PhoneStep.Copy -> pressed; else -> null }
    }

    /**
     * The number of the control [step] is for. One told by its words is waited for, as the step before may be what
     * brings it: so the control that was just tapped is not it, or a page that is slow to go on is sent twice.
     */
    suspend fun control(step: PhoneStep.OnControl, first: Boolean): Int {
        val words = when (val aim = step.aim) { is PhoneAim.Number -> return aim.number; is PhoneAim.Words -> aim.words }
        val by = when (step) {
            is PhoneStep.Type, is PhoneStep.Paste -> setOf(PhoneAbility.Type)
            is PhoneStep.Copy -> emptySet()
            is PhoneStep.Tap -> if (step.hold) setOf(PhoneAbility.Hold, PhoneAbility.Tap) else setOf(PhoneAbility.Tap)
            is PhoneStep.Choose -> setOf(PhoneAbility.Tap)
            is PhoneStep.Slide -> setOf(PhoneAbility.Slide)
        }
        var seen = emptyList<PhoneElement>()
        var why = ""
        // What the first step means is there already, unless the page still loads.
        var comes = !first
        val found = awaited({ if (!comes || seen.size > 1) SETTLES_MILLIS else COMES_MILLIS }) { screen ->
            if (screen.loading) comes = true
            seen = PhoneWords.meant(words, screen, by)
            seen.singleOrNull()?.takeIf { it.number != pressed }.also { if (it == null) why = why(words, screen, by, seen) }
        } ?: throw PhoneException(why)
        refusal(found.app)?.let { throw PhoneException(it) }
        return found.number
    }

    private fun why(words: String, screen: PhoneScreen, by: Set<PhoneAbility>, seen: List<PhoneElement>): String =
        seen.singleOrNull()?.let { "“$words” is still only [${it.number}], which was tapped just before: give its number to tap it again" } ?: PhoneWords.why(words, screen, by)

    /** Opens control [number], and taps [option] in what opened. */
    suspend fun choose(number: Int, option: String, again: Boolean, between: Boolean): PhoneEngine.Outcome {
        val before = phone.screen()
        val control = before.element(number)
        if (control != null && PhoneWords.chosen(option, control)) return PhoneEngine.Outcome("“$option” was chosen already", PhoneProof.Seen, null)
        val open = control != null && "expanded" in control.states
        if (!open) proven(phone.act(number, PhoneAct.Tap(), again), between = true)
        val choice = option(option, control?.app, if (open) setOf(number) else before.elements.mapTo(HashSet()) { it.number })
        refusal(choice.app)?.let { throw PhoneException(it) }
        val outcome = proven(phone.act(choice.number, PhoneAct.Tap(), again = true), between)
        val said = says(option, number, control)
        if (said == null) throw Unproven("“$option” was tapped, but it still says “${control?.label}”")
        return PhoneEngine.Outcome(said, PhoneProof.Seen, outcome.at)
    }

    /** What the [control] whose [option] was tapped says of it now; null for a drop-down that says what it said before. */
    private suspend fun says(option: String, number: Int, control: PhoneElement?): String? {
        var now: PhoneElement? = null
        awaited({ SETTLES_MILLIS }) { screen ->
            // Only read, so its place in its window will do for one that got another number with its other name.
            now = screen.element(number) ?: screen.elements.singleOrNull { control != null && it.app == control.app && it.role == control.role && it.path.drop(1) == control.path.drop(1) }
            now?.takeIf { it.label != control?.label }
        }
        val there = now ?: return "tapped “$option” in what it opened"
        val says = PhoneWords.says(option, there)
        return when {
            there.label != control?.label -> "chose “$option”" + if (says) "" else ", it says “${there.label}” now"
            says -> "tapped “$option”, it says “${there.label}” as before"
            there.role == PhoneWords.DROPDOWN -> null
            else -> "tapped “$option” in what it opened"
        }
    }

    /** The one thing that says [words] on what opened, which is all but [others]. Its list is gone through to the end, and then back to the start. */
    private suspend fun option(words: String, app: String?, others: Set<Int>): PhoneElement {
        val told = linkedSetOf<String>()
        val opens = clock()
        var grew = 0L
        var list: PhoneScreen? = null
        fun look(screen: PhoneScreen): PhoneElement? {
            val opened = screen.copy(elements = screen.elements.filter { it.number !in others }, above = emptyList(), below = screen.below.filter { it.number !in others })
            list = opened
            opened.elements.filter { it.app == app && PhoneAbility.Tap in it.abilities && it.label.isNotEmpty() }.map { it.label }.let { if (told.addAll(it)) grew = clock() - opens }
            val found = PhoneWords.meant(words, opened, TAP)
            if (found.size > 1) throw PhoneException(PhoneWords.why(words, opened, TAP))
            return found.singleOrNull()
        }
        fun scrolls() = list?.elements?.lastOrNull { PhoneAbility.Scroll in it.abilities }
        // Some lists are filled one by one.
        awaited({ if (told.isEmpty()) COMES_MILLIS else grew + SETTLES_MILLIS }, ::look)?.let { return it }
        val began = clock()
        for (way in listOf(PhoneDirection.Down, PhoneDirection.Up)) {
            while (true) {
                if (clock() - began >= SCROLLS_MILLIS) throw PhoneException("“$words” did not come up in ${SCROLLS_MILLIS / 1_000} s of scrolling through the list")
                val before = list?.elements?.map { it.label }
                val scroll = scrolls() ?: break
                try { phone.act(scroll.number, PhoneAct.Scroll(way), again = true).prove(true) } catch (_: PhoneException) { break }
                look(phone.screen())?.let { return it }
                if (list?.elements?.map { it.label } == before) break
            }
        }
        throw PhoneException("The list has no “$words”" + if (told.isEmpty()) "" else ": " + told.take(MAX_TOLD).joinToString() + if (told.size > MAX_TOLD) "…" else "")
    }

    suspend fun until(step: PhoneStep.Until): PhoneEngine.Outcome {
        val seconds = step.seconds.coerceIn(1, MOST_SECONDS)
        val there = awaited({ seconds * 1_000L }) { PhoneWords.shown(step.words, it) } ?: throw PhoneException("“${step.words}” did not appear within $seconds s")
        return PhoneEngine.Outcome("“${step.words}” is there: [${there.number}] ${there.label}", PhoneProof.Seen, null)
    }

    private suspend fun proven(act: PhoneEngine.Act, between: Boolean): PhoneEngine.Outcome =
        act.prove(between).also { if (it.proof == PhoneProof.None) throw Unproven(it.said) }

    /** Looks at the screen until [what] is there, for [atMost] milliseconds; null when it did not come. */
    private suspend fun <T : Any> awaited(atMost: () -> Long, what: (PhoneScreen) -> T?): T? {
        val began = clock()
        while (true) {
            what(phone.screen())?.let { return it }
            val left = atMost() - (clock() - began)
            if (left <= 0L) return null
            phone.change(left)
        }
    }

    private companion object {
        val TAP = setOf(PhoneAbility.Tap)

        /** For what is on the screen already, and for what the step before brings. */
        const val SETTLES_MILLIS = 700L
        const val COMES_MILLIS = 5_000L
        const val SCROLLS_MILLIS = 12_000L
        const val MOST_SECONDS = 15
        const val MAX_TOLD = 12
    }
}
