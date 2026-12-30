package dev.icode.mobile.ui.phone

import android.app.Activity
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import dev.icode.mobile.data.phone.PhoneService
import dev.icode.mobile.designsystem.IcodeFloors
import dev.icode.mobile.domain.phone.PearGround
import dev.icode.mobile.navigation.Route
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull

/** What iCode shows, for whoever holds the pear: nothing to stand on until its screen has said so. */
internal val iCodeStage = MutableStateFlow(PearStage(PearGround.SetUp))

/**
 * The pear inside iCode (docs/voice-and-phone-control.md): in iCode's own window while phone control is off.
 * While it is on, the accessibility service holds it, here too, so there is always one; place and words
 * typed are saved, and go along when it changes hands. [page] is the one open, [setUp] before there is an
 * assistant; laid over the pages, it tells what the pear stands clear of there ([floors]).
 */
@Composable
internal fun PearInICode(floors: IcodeFloors, page: Route, setUp: Boolean) {
    val ground = if (setUp) PearGround.SetUp else if (page == Route.Assistant) PearGround.Chat else PearGround.Page
    val area = remember { mutableStateOf<Triple<Int, Int, Float>?>(null) }
    Spacer(
        Modifier.fillMaxSize().onGloballyPositioned {
            val window = it.findRootCoordinates().size
            area.value = Triple(window.width, window.height, it.boundsInRoot().bottom)
        },
    )
    LaunchedEffect(floors, ground) {
        snapshotFlow { area.value?.let { (width, height, foot) -> PearStage(ground, PearRoom.of(width, height, foot, floors)) } }.filterNotNull().collectLatest {
            // A page, a bar, the keyboard on its way: the pear goes once, when they stand still.
            if (ground.free) delay(STILL_MILLIS)
            iCodeStage.value = it
        }
    }
    val screen = LocalContext.current as? Activity ?: return
    val service by PhoneService.current.collectAsState()
    if (service == null) {
        DisposableEffect(screen) {
            val pear = PhoneOverlays(PearHost(screen))
            onDispose(pear::detach)
        }
    }
}

private const val STILL_MILLIS = 100L
