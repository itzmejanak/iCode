package dev.icode.mobile.ui.setup

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.IcodeAskList
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeJob
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeLoadingLine
import dev.icode.mobile.designsystem.IcodeOption
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.pear.Pear
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.RuntimeToolAction
import dev.icode.mobile.domain.RuntimeToolTick
import dev.icode.mobile.domain.RuntimeToolTree
import dev.icode.mobile.domain.RuntimeToolWork
import dev.icode.mobile.domain.SetupIntent
import dev.icode.mobile.domain.percentOf
import dev.icode.mobile.domain.setup.SetupTools
import dev.icode.mobile.domain.setup.ToolStanding
import dev.icode.mobile.ui.screens.entry.spoken

/** More tools for Linux, over the page that brings them: what is here or on its way stands below what can be added, also while it installs. */
@Composable
internal fun ToolSheet(snapshot: ICodeSnapshot, dispatch: (ICodeIntent) -> Unit, onClose: () -> Unit) {
    val tools = snapshot.runtimeTools
    var picked by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var accepted by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var reading by rememberSaveable { mutableStateOf(false) }
    val adding = SetupTools.toAdd(picked.toSet(), snapshot)
    val licences = adding.mapNotNull { it.licence }.distinct() - accepted.toSet()
    val add = { agreed: List<String> ->
        dispatch(SetupIntent.AddTools(adding.mapTo(mutableSetOf()) { it.id }, agreed.toSet()))
        onClose()
    }
    // A size is measured against what is installed, and not while something installs.
    LaunchedEffect(tools.installed, tools.work == null) { dispatch(ICodeIntent.MeasureRuntimeTools) }

    val licence = licences.firstOrNull()
    if (reading && licence != null) {
        val names = adding.filter { it.licence == licence }.map { it.versionOf?.family?.name ?: it.name }
        IcodeAskSheet("License agreement", "For ${spoken(names)}", onClose, face = { Pear(PearState.Asking, Modifier.size(IcodeKit.PearHead)) }, tall = true) {
            Box(Modifier.weight(1f).fillMaxWidth().background(IcodeColors.BackgroundDeep, IcodeShapes.Small).padding(IcodeSpacing.CardPadding)) {
                val text = tools.licences[licence]
                if (text == null) IcodeLoadingLine("Reading the licence…") else Text(text, Modifier.verticalScroll(rememberScrollState()), style = IcodeType.MonoSmall)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(IcodeKit.Gap)) {
                IcodeButton("Decline", { reading = false }, Modifier.weight(1f), tone = ButtonTone.Other)
                IcodeButton("Accept", { if (licences.size > 1) accepted = accepted + licence else add(accepted + licence) }, Modifier.weight(1f), enabled = tools.licences[licence] != null)
            }
        }
        return
    }
    IcodeAskSheet("Git and tools", "Tick what else you need", onClose, face = { Pear(PearState.Working, Modifier.size(IcodeKit.PearHead)) }, tall = true) {
        IcodeAskList(Modifier.weight(1f)) {
            SetupTools.of(snapshot).forEach { (node, standing) ->
                if (standing == ToolStanding.Offered) {
                    val chosen = RuntimeToolTree.tick(node, picked.toSet()) != RuntimeToolTick.Off
                    IcodeOption(node.title, SetupTools.words(node, tools), chosen, { picked = RuntimeToolTree.toggle(picked.toSet(), node).toList() }, many = true)
                } else {
                    ToolJob(node.title, standing, tools.work)
                }
            }
        }
        val size = SetupTools.size(adding, tools)
        IcodeButton(if (licences.isNotEmpty()) "Next" else if (size != null) "Add · $size" else "Add", { if (licences.isNotEmpty()) reading = true else add(accepted) }, Modifier.fillMaxWidth(), enabled = adding.isNotEmpty())
    }
}

/** A tool as a row at work, the same wherever tools are installed; a tap on it shows the installer's output. */
@Composable
internal fun ToolJob(name: String, standing: ToolStanding, work: RuntimeToolWork?, onOutput: (() -> Unit)? = null) {
    val removing = work?.action == RuntimeToolAction.Remove
    when (standing) {
        ToolStanding.Here -> IcodeJob(Icons.Outlined.Check, name, if (removing) "Removed" else "Ready", 1f, tone = IcodeTone.Success, onClick = onOutput)
        ToolStanding.Working -> {
            val far = work?.fraction?.let(::percentOf) ?: work?.counts
            IcodeJob(Icons.Outlined.Download, name, listOfNotNull(work?.step, far).joinToString(" · "), work?.fraction ?: 0f, onClick = onOutput)
        }
        else -> IcodeJob(Icons.Outlined.Schedule, name, if (removing) "Next" else "On its way", 0f, onClick = onOutput)
    }
}
