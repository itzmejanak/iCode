package dev.icode.mobile.domain.phone

/** What shows that an act arrived (docs/phone-control-engine.md, 5). */
enum class PhoneProof {
    /** The phone reported the press, on the control that was meant. */
    Reported,

    /** The screen answered. Some controls take a press without reporting it, as an option of a list does. */
    Seen,

    /** Neither, or the press was another control's. */
    None,
}

/** A press the phone reported at [at]: [whose] it was, seen from the control that was meant, and the [name] of the one that got it. */
data class PhoneReport(val at: Long, val whose: Whose, val name: String = "") {
    enum class Whose { Own, Another, Unknown }
}

/** How long an act is waited for and what counts as its proof. No clock and no phone of its own, so that it can be tried with both. */
object PhoneProving {
    /** Milliseconds: [answer] for the press to be reported, 0 when none is awaited; [start] for a first change, [quiet] after the last one, [cap] in all. */
    data class Limits(val start: Long, val quiet: Long, val cap: Long, val answer: Long = 0L)

    /**
     * Whose press a report from [source] is when [target] was meant. A press on what is inside [target] is its
     * own, as is one on the row around it when [target] itself takes none. The page around it is another control:
     * a finger that missed is reported there.
     */
    fun <N : Any> whose(source: N?, target: N, parent: (N) -> N?, clickable: (N) -> Boolean): PhoneReport.Whose {
        if (source == null) return PhoneReport.Whose.Unknown
        val inside = generateSequence(source, parent).take(DEPTH).any { it == target }
        val row = if (clickable(target)) null else generateSequence(parent(target), parent).take(DEPTH).firstOrNull(clickable)
        return if (inside || row == source) PhoneReport.Whose.Own else PhoneReport.Whose.Another
    }

    /**
     * How much longer to wait, 0 when it is over. [start] is when waiting began, [since] when the act did, [last]
     * the last change heard of. What came before the press [answered] is not its effect: a page takes a finger's
     * press for a click only a third of a second later.
     */
    fun left(now: Long, start: Long, since: Long, last: Long, answered: Long?, limits: Limits): Long {
        val elapsed = now - start
        val most = (limits.cap - elapsed).coerceAtLeast(0L)
        val wait = when {
            answered == null && elapsed < limits.answer -> limits.answer - elapsed
            answered == null && last <= since -> limits.start - elapsed
            else -> limits.quiet - (now - if (since > 0L) maxOf(last, start, answered ?: 0L) else last)
        }
        return wait.coerceIn(0L, most)
    }

    /** Whether [after] shows something else than [before]. A window that slides in moves all it holds alike, and is no answer. */
    fun answered(before: PhoneScreen, after: PhoneScreen): Boolean {
        if (!PhoneWeb.changed(before, after)) return false
        val shift = before.elements.zip(after.elements) { was, now -> now.bounds.left - was.bounds.left to now.bounds.top - was.bounds.top }.distinct().singleOrNull() ?: return true
        val back = after.copy(elements = after.elements.zip(before.elements) { now, was -> now.copy(bounds = was.bounds) })
        return shift == (0 to 0) || before.elements.size != after.elements.size || PhoneWeb.changed(before, back)
    }

    /** [changed] is asked for only when the reports do not settle it, as it takes a look at the screen. */
    inline fun proof(reports: List<PhoneReport>, changed: () -> Boolean): PhoneProof = when {
        reports.any { it.whose == PhoneReport.Whose.Own } -> PhoneProof.Reported
        reports.any { it.whose == PhoneReport.Whose.Another } -> PhoneProof.None
        changed() -> PhoneProof.Seen
        else -> PhoneProof.None
    }

    private const val DEPTH = 12
}
