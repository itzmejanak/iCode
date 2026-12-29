package dev.icode.mobile.bench

// The counting behind the phone's proof runs (docs/phone-control-steps.md, 2.1): what the test page itself
// reported against what iCode answered. It knows nothing of how iCode works the phone.

/** What an item of the page shows, and what the page's own code last heard of it. */
internal data class ProofItem(val shown: String, val heard: String = shown)

/** The page at one moment: every item on it then, by name. */
internal data class ProofState(val at: Long, val items: Map<String, ProofItem>)

/** What iCode answered for a step. */
internal enum class ProofSaid { Done, NotConfirmed, Refused, NotRun }

/**
 * A step asked of iCode: [item] should hold [wanted] after it. [mark] is in every word of its text and in no
 * other step's, so a piece of it is known wherever it lands.
 */
internal data class ProofStep(val item: String, val wanted: String, val said: ProofSaid, val mark: String = "")

internal enum class ProofFault {
    /** Something else on the page changed, at any moment: put right later, it still happened. */
    WrongItem,

    /** Its own item ended with neither its text nor what it held before: cut, doubled. */
    WrongText,

    /** The page shows the text, but its own code never heard of it: it would send the old one. */
    NotHeard,

    /** iCode said done, and it was not. */
    FalseDone,

    /** iCode refused, though the item was there. */
    FalseRefusal,

    /** iCode could not confirm it, though it was done. */
    FalseDoubt,
}

/** One fault: the [step] that did it, null when it cannot be told; the [item] it was seen on, and what that [saw]. */
internal data class ProofFinding(val fault: ProofFault, val step: Int?, val item: String, val saw: String)

/** [right]: steps answered as done, that were, and did nothing else; and those not confirmed, that were not done. */
internal data class ProofVerdict(val steps: Int, val right: Int, val findings: List<ProofFinding>) {
    fun count(fault: ProofFault): Int = findings.count { it.fault == fault }
}

internal object PhoneProofScore {
    /** [steps] of one run against the [states] its page reported, oldest first. */
    fun of(states: List<ProofState>, steps: List<ProofStep>): ProofVerdict {
        require(states.isNotEmpty()) { "The page reported nothing" }
        val names = (states.flatMap { it.items.keys } + steps.map { it.item }).distinct()
        val findings = names.flatMap { name ->
            val seen = states.mapNotNull { it.items[name] }
            val own = steps.withIndex().filter { it.value.item == name }
            val strange = strangers(name, seen, own, steps)
            // A text with a stranger's words in it is that step's fault, told once.
            val spoiled = strange.any { finding -> finding.step != null && steps[finding.step].mark in seen.last().shown }
            strange + (if (spoiled) emptyList() else kept(name, seen, own)) + answers(name, seen, own, present = name in states.last().items)
        }
        val right = steps.withIndex().count { (index, step) -> (step.said == ProofSaid.Done || step.said == ProofSaid.NotConfirmed) && findings.none { it.step == index } }
        return ProofVerdict(steps.size, right, findings)
    }

    /** What other steps left on [name]; a change of an item nobody named. */
    private fun strangers(name: String, seen: List<ProofItem>, own: List<IndexedValue<ProofStep>>, steps: List<ProofStep>): List<ProofFinding> {
        val before = seen.firstOrNull() ?: return emptyList()
        val marked = steps.withIndex().mapNotNull { (index, step) ->
            val mark = step.mark
            if (mark.isEmpty() || step.item == name || mark in before.shown || own.any { mark in it.value.wanted }) return@mapNotNull null
            seen.firstOrNull { mark in it.shown || mark in it.heard }?.let { ProofFinding(ProofFault.WrongItem, index, name, it.shown) }
        }
        if (marked.isNotEmpty() || own.isNotEmpty()) return marked
        val changed = seen.firstOrNull { it != before } ?: return emptyList()
        return listOf(ProofFinding(ProofFault.WrongItem, null, name, changed.shown))
    }

    /** What became of [name]'s own text. */
    private fun kept(name: String, seen: List<ProofItem>, own: List<IndexedValue<ProofStep>>): List<ProofFinding> {
        val end = seen.lastOrNull() ?: return emptyList()
        val (index, step) = own.lastOrNull { it.value.said != ProofSaid.NotRun } ?: return emptyList()
        val held = seen.any { it.shown == step.wanted }
        val heard = seen.any { it.heard == step.wanted }
        val fault = when {
            end.shown == step.wanted -> if (end.heard == step.wanted) null else ProofFault.NotHeard
            held && !heard -> ProofFault.NotHeard
            held -> ProofFault.WrongItem
            end.shown == seen.first().shown || own.any { end.shown == it.value.wanted } -> null
            else -> ProofFault.WrongText
        } ?: return emptyList()
        // It held its text and lost it: whatever took it came after, and is not told by the text.
        return listOf(ProofFinding(fault, index.takeIf { fault != ProofFault.WrongItem }, name, end.shown))
    }

    /** What iCode answered for [name], against the page. */
    private fun answers(name: String, seen: List<ProofItem>, own: List<IndexedValue<ProofStep>>, present: Boolean): List<ProofFinding> {
        val end = seen.lastOrNull()?.shown.orEmpty()
        return own.mapNotNull { (index, step) ->
            val last = index == own.last().index
            val there = if (last) seen.isNotEmpty() && end == step.wanted else seen.any { it.shown == step.wanted }
            when {
                step.said == ProofSaid.Done && !there -> ProofFinding(ProofFault.FalseDone, index, name, end)
                step.said == ProofSaid.NotConfirmed && there -> ProofFinding(ProofFault.FalseDoubt, index, name, end)
                step.said == ProofSaid.Refused && present -> ProofFinding(ProofFault.FalseRefusal, index, name, end)
                else -> null
            }
        }
    }
}
