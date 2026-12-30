package dev.icode.mobile.ui.phone

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import dev.icode.mobile.data.phone.PhoneService
import dev.icode.mobile.domain.phone.PearGround
import dev.icode.mobile.navigation.Route
import kotlinx.coroutines.flow.MutableStateFlow

/** The page iCode shows, for whoever holds the pear: nothing to stand on until its screen has said so. */
internal val iCodeGround = MutableStateFlow(PearGround.SetUp)

/**
 * The pear inside iCode (docs/voice-and-phone-control.md): in iCode's own window while phone control is off.
 * While it is on, the accessibility service holds it, here too, so there is always one; place and words
 * typed are saved, and go along when it changes hands. [page] is the one open, [setUp] before there is an
 * assistant.
 */
@Composable
internal fun PearInICode(page: Route, setUp: Boolean) {
    SideEffect { iCodeGround.value = if (setUp) PearGround.SetUp else if (page == Route.Assistant) PearGround.Chat else PearGround.Page }
    val screen = LocalContext.current as? Activity ?: return
    val service by PhoneService.current.collectAsState()
    if (service == null) {
        DisposableEffect(screen) {
            val pear = PhoneOverlays(PearHost(screen))
            onDispose(pear::detach)
        }
    }
}
