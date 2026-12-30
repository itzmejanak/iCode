package dev.icode.mobile.domain.phone

/** What the steps of one batch look for on a screen that is still changing: a control by its words, an option of a list, words that are to appear or to be scrolled to. */
internal class PhoneFinder(
    private val clock: () -> Long,
    private val phone: PhoneEngine.Phone,
    private val refusal: (app: String) -> String?,
) {
    /** The option was tapped, and the control is still set to another. */
    class Unproven(message: String) : PhoneException(message)

    /** The control the step before tapped. */
    private var pressed: Int? = null

    /** What the tap before opened, for the step that picks from it. */
    private var opened: Opened? = null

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
        if (control != null && PhoneWords.chosen(option, control)) return already(option)
        val open = control != null && "expanded" in control.states
        if (!open) proven(phone.act(number, PhoneAct.Tap(), again), between = true)
        return choose(option, Opened(number, control, if (open) setOf(number) else before.numbers()), between)
    }

    /** The next step taps control [number], and one after it picks from what that opens. */
    suspend fun opening(number: Int) {
        val before = phone.screen()
        opened = Opened(number, before.element(number), before.numbers())
    }

    /** Taps [option] in the list that the tap before opened, or else in what is in front. */
    suspend fun pick(option: String, first: Boolean, between: Boolean): PhoneEngine.Outcome {
        opened?.let { opened = null; return choose(option, it, between) }
        val front = phone.screen()
        val options = Options(front.app, null)
        val choice = options.find(option, comes = !first)
        if (choice == null) {
            if (options.list != null) throw PhoneException(options.without(option))
            val only = phone.screen().elements.singleOrNull { it.role == PhoneWords.DROPDOWN }
            if (only != null && PhoneWords.chosen(option, only)) return already(option)
            throw PhoneException("No list with “$option” is open: tap the control that opens it in the step before, or name that control with element or find")
        }
        refusal(choice.app)?.let { throw PhoneException(it) }
        // A second tap would take it away again.
        if (choice.states.any { it in CHOSEN }) return already(option)
        val outcome = proven(phone.act(choice.number, PhoneAct.Tap(), again = true), between)
        return PhoneEngine.Outcome("tapped “${choice.label}”", outcome.proof, outcome.at)
    }

    private suspend fun choose(option: String, opened: Opened, between: Boolean): PhoneEngine.Outcome {
        val options = Options(opened.control?.app, opened)
        val choice = options.find(option, comes = false) ?: throw PhoneException(options.without(option))
        refusal(choice.app)?.let { throw PhoneException(it) }
        val outcome = proven(phone.act(choice.number, PhoneAct.Tap(), again = true), between)
        val said = says(option, opened.number, opened.control) ?: throw Unproven("“$option” was tapped, but it still says “${opened.control?.label}”")
        return PhoneEngine.Outcome(said, PhoneProof.Seen, outcome.at)
    }

    private fun already(option: String) = PhoneEngine.Outcome("“$option” was chosen already", PhoneProof.Seen, null)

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

    /** What a tap on control [number] opened is all but the [others], which were there before. */
    private class Opened(val number: Int, val control: PhoneElement?, val others: Set<Int>)

    /** The options of the list that was [opened], or else, as nobody told which it is, of whatever is in front. */
    private inner class Options(private val app: String?, private val opened: Opened?) {
        private val told = linkedSetOf<String>()
        private var shown = emptyList<PhoneElement>()

        /** What can be scrolled for more of them. A whole page is not a list that is open. */
        val list: PhoneElement? get() = shown.lastOrNull { PhoneAbility.Scroll in it.abilities && (opened != null || it.role != PAGE) }

        /** The one that says [words]. The list is gone through to the end, and then back to the start. [comes]: the step before may only just bring it. */
        suspend fun find(words: String, comes: Boolean): PhoneElement? {
            val began = clock()
            var grew = 0L
            // Some lists are filled one by one.
            awaited({ if (comes || told.isEmpty()) COMES_MILLIS else grew + SETTLES_MILLIS }) { screen ->
                val before = told.size
                look(words, screen).also { if (told.size > before) grew = clock() - began }
            }?.let { return it }
            return through(words, PhoneDirection.Down, { way ->
                val list = list
                try { list != null && phone.act(list.number, PhoneAct.Scroll(way), again = true).prove(true).let { true } } catch (_: PhoneException) { false }
            }) { look(words, it) }
        }

        fun without(words: String) = "The list has no “$words”" + if (told.isEmpty()) "" else ": " + told.take(MAX_TOLD).joinToString() + if (told.size > MAX_TOLD) "…" else ""

        private fun look(words: String, screen: PhoneScreen): PhoneElement? {
            val now = screen.copy(elements = screen.elements.filter(::isOne), above = emptyList(), below = screen.below.filter(::isOne))
            shown = now.elements
            now.elements.filter { it.app == app && PhoneAbility.Tap in it.abilities && it.label.isNotEmpty() }.mapTo(told) { it.label }
            val found = PhoneWords.meant(words, now, TAP)
            if (found.size > 1) throw PhoneException(PhoneWords.why(words, now, TAP))
            return found.singleOrNull()
        }

        private fun isOne(element: PhoneElement) = if (opened != null) element.number !in opened.others else element.role != PhoneWords.DROPDOWN
    }

    private fun PhoneScreen.numbers(): Set<Int> = elements.mapTo(HashSet()) { it.number }

    /** Scrolls until the words are in view: nothing is skipped on the way, as each time goes no further than what showed. */
    suspend fun scroll(step: PhoneStep.ScrollTo): PhoneEngine.Outcome {
        var front: PhoneScreen? = null
        awaited({ if (front?.loading == true) COMES_MILLIS else 0L }) { front = it; PhoneWords.shown(step.words, it) }?.let { return there(step.words, it) }
        val app = checkNotNull(front).app
        refusal(app)?.let { throw PhoneException(it) }
        val sideways = step.direction == PhoneDirection.Left || step.direction == PhoneDirection.Right
        val list = step.element ?: front?.elements?.filter { !sideways && it.app == app && PhoneAbility.Scroll in it.abilities }?.maxByOrNull { it.bounds.area }?.number
        var went = false
        var refused: PhoneException? = null
        val found = through(step.words, step.direction, { way ->
            try {
                (if (list == null) phone.act(PhoneStep.Scroll(way), again = true) else phone.act(list, PhoneAct.Scroll(way), again = true)).prove(true)
                went = true
                true
            } catch (no: PhoneException) {
                refused = refused ?: no
                false
            }
        }) { screen ->
            if (screen.app != app) throw PhoneException("Something else came in front while it was scrolled")
            PhoneWords.shown(step.words, screen)
        }
        return there(step.words, found ?: throw refused.takeIf { !went } ?: PhoneException("“${step.words}” is not in it: it was scrolled to the end and back"))
    }

    /** Scrolls on [first], to the end, and then back the other way, until [look] finds what is wanted; null when it is nowhere. [scroll] says whether it could. */
    private suspend fun <T : Any> through(words: String, first: PhoneDirection, scroll: suspend (PhoneDirection) -> Boolean, look: (PhoneScreen) -> T?): T? {
        fun places(screen: PhoneScreen) = screen.elements.map { it.label to it.bounds }
        val began = clock()
        var now = places(phone.screen())
        for (way in listOf(first, first.back)) {
            while (true) {
                if (clock() - began >= SCROLLS_MILLIS) throw PhoneException("“$words” did not come up in ${SCROLLS_MILLIS / 1_000} s of scrolling")
                if (!scroll(way)) break
                val screen = phone.screen()
                look(screen)?.let { return it }
                val before = now
                now = places(screen)
                if (now == before) break
            }
        }
        return null
    }

    suspend fun until(step: PhoneStep.Until): PhoneEngine.Outcome {
        val seconds = step.seconds.coerceIn(1, MOST_SECONDS)
        val there = awaited({ seconds * 1_000L }) { PhoneWords.shown(step.words, it) } ?: throw PhoneException("“${step.words}” did not appear within $seconds s")
        return there(step.words, there)
    }

    private fun there(words: String, element: PhoneElement) = PhoneEngine.Outcome("“$words” is there: [${element.number}] ${element.label}", PhoneProof.Seen, null)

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
        val CHOSEN = setOf("checked", "on")
        const val PAGE = "web page"

        /** For what is on the screen already, and for what the step before brings. */
        const val SETTLES_MILLIS = 700L
        const val COMES_MILLIS = 5_000L
        const val SCROLLS_MILLIS = 12_000L
        const val MOST_SECONDS = 15
        const val MAX_TOLD = 12
    }
}
