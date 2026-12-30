package dev.icode.mobile.bench

import dev.icode.mobile.domain.PhoneBatchCapacity
import dev.icode.mobile.domain.phone.PhoneAbility
import dev.icode.mobile.domain.phone.PhoneBeyond
import dev.icode.mobile.domain.phone.PhoneElement
import dev.icode.mobile.domain.phone.PhoneScreen
import org.json.JSONArray
import org.json.JSONObject

// The jobs of the proof runs, and how a model would ask for them: the elements it finds on the screen it
// has, one act a call or as many as that screen allows.

/** Where a job is done: a `<section>` of `assets/phone-proof.html`, or a part of [PhoneProofScreen] when [native]. */
internal enum class ProofCase(val native: Boolean = false) {
    Lines, Growing, Mixed, Editor, Choices, Late, Moves, Selected, Form(native = true), People(native = true), Silent(native = true), Over(native = true);

    val id: String get() = name.lowercase()
}

internal enum class ProofAct { Type, Tap }

/**
 * One step: [act] on the element called one of [labels], the first after the words [under] when given.
 * The page's [item] should then hold [text]; a step without an item only leads to the next, as opening a list does.
 */
internal data class ProofDo(val act: ProofAct, val labels: List<String>, val under: String? = null, val item: String? = null, val text: String = "", val over: Boolean = false) {
    /** The words above the field, which a reader goes by. */
    val heading: String? get() = under ?: labels.first().takeIf { act == ProofAct.Type }
}

private val WORD = Regex("""\S+""")

/** A step of one run: the [text] to type, with this step's own [mark] in every word of it, and what is [wanted] in the field then. */
internal data class ProofTask(val step: ProofDo, val text: String, val mark: String) {
    val wanted: String get() = if (step.over) BEFORE + text + AFTER else text

    /** [call] with the text in it: over what is selected, when the step is one of those (#94). */
    fun typed(call: JSONObject): JSONObject = call.put("text", text).apply { if (step.over) put("replace", false) }

    private companion object {
        const val BEFORE = "Keep "
        const val AFTER = " end"
    }
}

internal data class ProofJob(val place: ProofCase, val steps: List<ProofDo>) {
    val headings: Set<String> = steps.mapNotNull { it.heading }.toSet()

    fun tasks(run: Int): List<ProofTask> = steps.mapIndexed { index, step ->
        val mark = if (step.act == ProofAct.Type) "-$run${'a' + index}" else ""
        ProofTask(step, if (mark.isEmpty()) step.text else WORD.replace(step.text) { word -> word.value.let { if ("{}" in it) it.replace("{}", mark) else it + mark } }, mark)
    }
}

/** One run to do: [job], one act a call or in a [batch]. */
internal data class ProofOrder(val job: ProofJob, val batch: Boolean) {
    companion object {
        /** What the computer asked for: [jobs] by name with commas, all without; [way] single or batch, both without; each [runs] times. */
        fun of(jobs: String?, way: String?, runs: Int): List<ProofOrder> {
            val chosen = if (jobs.isNullOrBlank()) PhoneProofJobs.all else jobs.split(',').map { name ->
                requireNotNull(PhoneProofJobs.all.firstOrNull { it.place.id == name.trim() }) { "No job called ${name.trim()}: ${PhoneProofJobs.all.joinToString { it.place.id }}" }
            }
            require(way in setOf(null, "single", "batch")) { "way is single or batch" }
            require(runs in 1..MAX_RUNS) { "runs is 1 to $MAX_RUNS" }
            val ways = listOf(false, true).filter { way == null || it == (way == "batch") }
            // Round by round, so a phone that grows warm slows every job alike.
            return List(runs) { chosen.flatMap { job -> ways.map { ProofOrder(job, it) } } }.flatten()
        }

        private const val MAX_RUNS = 50
    }
}

/** A call to one of iCode's phone tools that does the next [covers] steps. */
internal class ProofCall(val tool: String, val arguments: JSONObject, val covers: Int, val told: String) {
    /** The same call by the few tools ([PhoneToolChoice]), the same steps in it: so the runs tell the tools apart, and nothing else. */
    fun few(): ProofCall {
        val steps = when (tool) {
            "phone_screen" -> return ProofCall("phone_see", arguments, covers, told)
            "phone_wait" -> return ProofCall("phone_see", arguments, covers, told)
            "phone_actions" -> arguments.getJSONArray("steps")
            "phone_fill" -> arguments.getJSONArray("fields").let { fields -> JSONArray(List(fields.length()) { fields.getJSONObject(it).put("act", "type") }) }
            else -> JSONArray().put(arguments.put("act", tool.removePrefix("phone_")))
        }
        return ProofCall("phone_act", JSONObject().put("steps", steps), covers, "phone_act: ${told.substringAfter(": ")}")
    }
}

internal object PhoneProofJobs {
    val all: List<ProofJob> = listOf(
        ProofJob(
            ProofCase.Lines,
            listOf(type("Name", "name", "Asha Rai"), type("Email", "email", "asha{}@example.com"), type("City", "city", "Pokhara"), type("Job", "job", "Nurse")),
        ),
        ProofJob(
            ProofCase.Growing,
            listOf(
                type("Which tools do you use?", "tools", "Claude Code for the hard parts, Cursor for the small ones and a terminal beside them"),
                type("What do they cost?", "cost", "\$20/month for Claude, the rest is free"),
                type("What went well?", "well", "It found a mistake in the payment code that two of us had missed for a week"),
                type("What went wrong?", "wrong", "It typed into the wrong box and said that it was done"),
                type("What would you change?", "change", "Show me what it is about to do, and stop when I say so"),
                type("Anything else?", "else", "Thank you"),
            ),
        ),
        ProofJob(
            ProofCase.Mixed,
            listOf(
                type("Your role", "role", "I build the app and answer the people who use it"),
                tap("Weekly", item = "often", shows = "Weekly"),
                type("Your answer", "best", "It works while I am away from the desk", under = "The best part"),
                type("Your answer", "worst", "I have to check everything twice", under = "The worst part"),
            ),
        ),
        ProofJob(
            ProofCase.Editor,
            listOf(
                type("Title", "title", "Text lands in the wrong field"),
                type("What happened", "happened", "I filled six boxes.\nTwo of them held the text of the next one."),
                type("Notes", "notes", "Seen on two phones"),
            ),
        ),
        ProofJob(
            ProofCase.Choices,
            listOf(
                tap("Choose", "Country"), tap("Nepal", item = "country", shows = "Nepal"),
                tap("Plan Free", "Free"), tap("Pro", item = "plan", shows = "Pro"),
                tap("I agree", item = "agree", shows = "on"), tap("Save", item = "save", shows = "1"),
            ),
        ),
        ProofJob(
            ProofCase.Late,
            listOf(type("Street", "street", "Lake Road"), type("Town", "town", "Pokhara"), tap("Next", item = "next", shows = "1"), type("Phone", "phone", "Ask me")),
        ),
        // The row is gone from under the finger: iCode has to say that it cannot confirm the tap.
        ProofJob(ProofCase.Moves, listOf(tap("Second row", item = "second", shows = "1"))),
        ProofJob(
            ProofCase.Selected,
            listOf(
                tap("Pick in title"), over("Title", "title", "over it"),
                tap("Pick in story"), over("Story", "story", "in the middle"),
                tap("Pick in notes"), over("Notes", "notes", "a rich one"),
            ),
        ),
        ProofJob(
            ProofCase.Form,
            listOf(
                type("Your answer", "first", "The first of two", under = "First question"),
                type("Your answer", "second", "The second of two", under = "Second question"),
                type("Notes", "notes", "One line\nand another"),
                tap("Daily mail", item = "mail", shows = "on"),
                tap("Small"), tap("Large", item = "size", shows = "Large"),
                tap("Save", item = "save", shows = "1"),
            ),
        ),
        ProofJob(
            ProofCase.People,
            listOf(3, 5, 20).map { tap("Follow", item = "person $it", shows = "Following", under = "Person $it") },
        ),
        // As in Moves: iCode has to say that it cannot confirm the tap on Deaf.
        ProofJob(ProofCase.Silent, listOf(type("Notes", "notes", "Before the button"), tap("Deaf", item = "deaf", shows = "1"), tap("Save", item = "save", shows = "1"))),
        ProofJob(ProofCase.Over, listOf(tap("Pick in title"), over("Title", "title", "over it"), tap("Pick in notes"), over("Notes", "notes", "in the middle"))),
    )

    /**
     * The element [step] means, as a reader of [screen] would tell it; null when it is not on it. A field is the
     * first one after its heading, and never one behind the next of the other [headings].
     */
    fun find(screen: PhoneScreen, app: String, step: ProofDo, headings: Set<String> = emptySet()): PhoneElement? {
        val all = screen.told().filter { it.app == app }
        val can = if (step.act == ProofAct.Type) PhoneAbility.Type else PhoneAbility.Tap
        val able = all.filter { can in it.abilities }
        val heading = step.heading ?: return step.labels.firstNotNullOfOrNull { label -> able.firstOrNull { it.label.equals(label, true) } }
            ?: step.labels.firstNotNullOfOrNull { label -> able.firstOrNull { it.says(label) } }
        val words = all.withIndex().filter { PhoneAbility.Type !in it.value.abilities }
        val start = (words.firstOrNull { it.value.label.equals(heading, true) } ?: words.firstOrNull { it.value.says(heading) })?.index
            // The heading is out of sight: only a field that carries its name itself is surely the one.
            ?: return if (step.under == null) able.singleOrNull { it.says(heading) } else null
        val others = headings.filterNot { it.equals(heading, true) }
        // A page that is just being shown may have the heading and not yet its field: the browser's own is never it.
        val next = all.drop(start + 1).takeWhile { element -> element.inWeb == all[start].inWeb && others.none { element.label.equals(it, true) } }.firstOrNull { it in able }
        return next?.takeIf { step.act == ProofAct.Type || step.labels.any { label -> it.label.equals(label, true) } }
    }

    /** What the model is told of the screen: what is in view, and the fields and buttons further down. */
    private fun PhoneScreen.told(): List<PhoneElement> = elements + PhoneBeyond.listed(this).first

    /** The next call for the steps [left] of a job with these [headings]: the first alone, or in a [batch] as many of them as [screen] shows; null when it does not show the first. */
    fun plan(screen: PhoneScreen, app: String, left: List<ProofTask>, headings: Set<String>, batch: Boolean, capacity: PhoneBatchCapacity = PhoneBatchCapacity.Auto): ProofCall? {
        val here = left.take(if (batch) capacity.maxSteps else 1)
            .map { task -> task to find(screen, app, task.step, headings) }
            .takeWhile { it.second != null }
            .map { (task, element) -> task to element!!.number }
        if (here.isEmpty()) return null
        val told = here.joinToString { (task, number) -> screen.element(number)!!.let { "${task.step.item ?: task.step.labels.first()} at [$number] “${it.label}” ${it.bounds.top}–${it.bounds.bottom}" } }
        val arguments = JSONObject()
        val tool = when {
            here.size == 1 -> here.single().let { (task, number) ->
                arguments.put("element", number)
                if (task.step.act == ProofAct.Tap) "phone_tap" else "phone_type".also { task.typed(arguments) }
            }
            here.all { it.first.step.act == ProofAct.Type } -> "phone_fill".also {
                arguments.put("fields", JSONArray(here.map { (task, number) -> task.typed(JSONObject().put("element", number)) }))
            }
            else -> "phone_actions".also {
                arguments.put(
                    "steps",
                    JSONArray(
                        here.map { (task, number) ->
                            JSONObject().put("act", task.step.act.name.lowercase()).put("element", number).apply { if (task.step.act == ProofAct.Type) task.typed(this) }
                        },
                    ),
                )
            }
        }
        return ProofCall(tool, arguments, here.size, "$tool: $told")
    }

    /** [words] are in its label as whole words: "Person 3" is not in "Person 30". */
    private fun PhoneElement.says(words: String) = Regex("""(?<!\w)${Regex.escape(words)}(?!\w)""", RegexOption.IGNORE_CASE).containsMatchIn(label)

    private fun type(label: String, item: String, text: String, under: String? = null) = ProofDo(ProofAct.Type, listOf(label), under, item, text)

    /** Over the word that the page has selected in a field, whose other words stay. */
    private fun over(label: String, item: String, text: String) = ProofDo(ProofAct.Type, listOf(label), label, item, text, over = true)

    private fun tap(vararg labels: String, item: String? = null, shows: String = "", under: String? = null) = ProofDo(ProofAct.Tap, labels.toList(), under, item, shows)
}
