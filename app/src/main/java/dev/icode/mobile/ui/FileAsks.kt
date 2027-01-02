package dev.icode.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeFactRow
import dev.icode.mobile.designsystem.IcodeField
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeSwitchRow
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.domain.FilesIntent
import dev.icode.mobile.domain.ICodeGateway
import dev.icode.mobile.domain.files.ConflictAnswer
import dev.icode.mobile.domain.files.ExplorerState
import dev.icode.mobile.domain.files.FileConflict
import dev.icode.mobile.domain.files.FilesRules
import dev.icode.mobile.domain.files.PasswordAsk

/**
 * What an explorer's operation asks, over whatever screen is open (design/v2/entry/Files Redesign.html):
 * a name already there, which its task waits on, or a locked archive's password.
 */
@Composable
internal fun FileAsks(explorer: ExplorerState, gateway: ICodeGateway) {
    val question = explorer.question
    val password = explorer.password
    when {
        question != null -> QuestionSheet(question, gateway)
        password != null -> PasswordSheet(password, gateway)
    }
}

/**
 * A name already there: both sides, Keep Both as the bright action so nothing is lost by a quick tap,
 * Replace/Merge and Skip below, and a switch for the rest when more may follow.
 */
@Composable
private fun QuestionSheet(question: FileConflict, gateway: ICodeGateway) {
    var forAll by rememberSaveable(question.id) { mutableStateOf(false) }
    val now = System.currentTimeMillis()
    val otherWays = question.answers.filterNot { it == ConflictAnswer.KeepBoth }
    IcodeAskSheet(
        title = "${question.name} is there already",
        words = "In ${FilesRules.inside("${question.into}/")}",
        onClose = { gateway.dispatch(FilesIntent.Answer(question.id, null)) },
        face = { SheetIcon(question.name, question.coming.folder) },
    ) {
        IcodeFactRow("The one that comes", question.coming.said(now))
        IcodeFactRow("The one there", question.there.said(now))
        question.forOthers?.let { label ->
            IcodeSwitchRow(label, forAll, card = true) { forAll = it }
        }
        IcodeButton(
            ConflictAnswer.KeepBoth.label,
            { gateway.dispatch(FilesIntent.Answer(question.id, ConflictAnswer.KeepBoth, forAll)) },
            Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(IcodeKit.RowGap)) {
            otherWays.forEach { answer ->
                IcodeButton(
                    answer.label,
                    { gateway.dispatch(FilesIntent.Answer(question.id, answer, forAll)) },
                    Modifier.weight(1f),
                    tone = ButtonTone.Other,
                )
            }
        }
    }
}

/** A 7z locked by a password: asked here, tried at once, and never kept — not even in saved state. */
@Composable
private fun PasswordSheet(ask: PasswordAsk, gateway: ICodeGateway) {
    var password by remember(ask) { mutableStateOf("") }
    var trying by remember(ask) { mutableStateOf(false) }
    val name = ask.archive.substringAfterLast('/')
    IcodeAskSheet(
        title = "$name is locked",
        words = if (ask.tries == 0) "Its password opens it" else "That password did not open it",
        tone = if (ask.tries == 0) IcodeTone.Neutral else IcodeTone.Error,
        onClose = { gateway.dispatch(FilesIntent.DismissPassword) },
        face = { SheetIcon(name, folder = false) },
    ) {
        IcodeField("Password", password, { password = it }, secret = true)
        IcodeButton(
            "Unpack",
            {
                trying = true
                gateway.dispatch(FilesIntent.Password(password))
            },
            Modifier.fillMaxWidth(),
            enabled = password.isNotEmpty(),
            busy = trying,
        )
    }
}
