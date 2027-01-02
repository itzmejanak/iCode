package dev.icode.mobile.data.language

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.EditorIntelligenceRules
import dev.icode.mobile.domain.LanguageAction
import dev.icode.mobile.domain.LanguageFeatureIntent
import dev.icode.mobile.domain.LanguagePlace
import dev.icode.mobile.domain.LanguagePlaceDecision
import dev.icode.mobile.domain.LanguageQuery
import dev.icode.mobile.domain.LanguageResult
import dev.icode.mobile.domain.notices.LanguageNotices
import dev.icode.mobile.domain.TextPosition
import dev.icode.mobile.domain.TextRange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/**
 * The Command Palette's questions to the servers, answered in a sheet over the editor
 * (docs/editor-and-language-services.md): one answer at a time, a new question replacing the last;
 * formatting and renames are said as
 * notices once applied.
 */
internal class LanguageAnswers(
    private val stateHolder: ICodeStateHolder,
    private val scope: CoroutineScope,
    private val requests: LanguageRequests,
    private val openPlace: (location: String, line: Int, column: Int) -> Unit = { _, _, _ -> },
) {
    private var job: Job? = null
    @Volatile private var actions: List<Triple<LanguageServerSession, LanguageAction, JsonObject>> = emptyList()

    fun handle(intent: LanguageFeatureIntent) {
        when (intent) {
            LanguageFeatureIntent.CloseResult -> show(null).also { job?.cancel() }
            is LanguageFeatureIntent.RunAction -> run(intent.index)
            is LanguageFeatureIntent.Ask -> ask(intent)
        }
    }

    private fun ask(intent: LanguageFeatureIntent.Ask) {
        job?.cancel()
        val title = intent.query.title
        val location = intent.location
        val at = intent.position
        if (intent.query == LanguageQuery.Rename && intent.newName == null) {
            val text = stateHolder.current.openDocuments.firstOrNull { it.location == location }?.text.orEmpty()
            return show(LanguageResult.Rename(title, location, at, EditorIntelligenceRules.wordAt(text, LspText.offsetOf(text, at))))
        }
        if (intent.query != LanguageQuery.Format && intent.query != LanguageQuery.Rename) show(LanguageResult.Asking(title))
        job = scope.launch {
            val answer = runCatching {
                when (intent.query) {
                    LanguageQuery.Definition -> places(title, requests.definition(location, at), "No definition found here", autoOpenSingle = true)
                    LanguageQuery.References -> places(title, requests.references(location, at), "No references found", autoOpenSingle = true)
                    LanguageQuery.Symbols -> places(title, requests.documentSymbols(location), "The server lists no symbols in this file", autoOpenSingle = false)
                    LanguageQuery.Hover -> requests.hover(location, at)?.let { LanguageResult.Text(title, it) } ?: LanguageResult.Failed(title, "Nothing to show here")
                    LanguageQuery.Signature -> requests.signature(location, at)?.let { LanguageResult.Text(title, it) } ?: LanguageResult.Failed(title, "No signature here")
                    LanguageQuery.CodeActions -> {
                        val found = requests.codeActions(location, TextRange(TextPosition(at.line, 0), TextPosition(at.line, LINE_END_COLUMN)))
                        actions = found
                        if (found.isEmpty()) LanguageResult.Failed(title, "No code actions here") else LanguageResult.Actions(title, location, found.map { it.second })
                    }
                    LanguageQuery.Format -> {
                        requests.format(location).getOrThrow()
                        stateHolder.tell(LanguageNotices.formatted(stateHolder.current, location))
                        null
                    }
                    LanguageQuery.Rename -> {
                        val to = intent.newName?.trim().orEmpty().ifEmpty { throw IllegalArgumentException("Enter the new name") }
                        stateHolder.tell(LanguageNotices.renamed(stateHolder.current, to, requests.rename(location, at, to).getOrThrow()))
                        null
                    }
                }
            }.getOrElse { failure -> LanguageResult.Failed(title, LanguageFailure.wordsOf(failure)) }
            show(answer)
        }
    }

    private fun run(index: Int) {
        val (session, _, action) = actions.getOrNull(index) ?: return
        show(null)
        scope.launch {
            requests.run(session, action).onFailure { stateHolder.tell(LanguageNotices.notApplied(stateHolder.current, LanguageFailure.wordsOf(it))) }
        }
    }

    private fun places(title: String, places: List<LanguagePlace>, none: String, autoOpenSingle: Boolean): LanguageResult? =
        when (val decision = EditorIntelligenceRules.decidePlaces(places, none, autoOpenSingle)) {
            is LanguagePlaceDecision.Failed -> LanguageResult.Failed(title, decision.message)
            is LanguagePlaceDecision.Jump -> {
                val place = decision.place
                openPlace(place.location, place.range.start.line + 1, place.range.start.column)
                null
            }
            is LanguagePlaceDecision.ListPlaces -> LanguageResult.Places(title, decision.places)
        }

    private fun show(result: LanguageResult?) = stateHolder.update { it.copy(languageResult = result) }

    private companion object {
        const val LINE_END_COLUMN = 1_000_000
    }
}
