package dev.icode.mobile.capture

import dev.icode.mobile.domain.ICodeGateway
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Draws [fixture]; nothing a screen asks for changes it, so every capture is the same, and a tap starts nothing. */
class CaptureGateway(fixture: ICodeSnapshot = CaptureFixtures.snapshot()) : ICodeGateway {
    override val snapshot: StateFlow<ICodeSnapshot> = MutableStateFlow(fixture)

    override fun dispatch(intent: ICodeIntent) = Unit
}
