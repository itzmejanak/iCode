package dev.icode.mobile.ui.screens.entry

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeEnvIcon
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.OnboardingRoute
import dev.icode.mobile.ui.LocalICodeSnapshot

/**
 * Splash frame: one-time environment-resolved icon sweep, clean wordmark, zero clutter. iCode loads behind it
 * and opens once both are done: the first page is known, and the icon has arrived.
 */
@Composable
fun SplashScreen(actions: NavigationActions) {
    val state = LocalICodeSnapshot.current
    var arrived by remember { mutableStateOf(false) }
    LaunchedEffect(arrived, state.setup.loaded, state.setup.page, state.runtimeTools.offerPending) {
        if (actions.captureMode || !arrived) return@LaunchedEffect
        OnboardingRoute.next(state.setup, state.runtimeTools.offerPending)?.let(actions.replace)
    }

    val bottomInset = IcodeSpacing.Space6 + IcodeSpacing.Space5
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(bottom = bottomInset),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Spacer(Modifier.height(IcodeSpacing.Space6))
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space4),
        ) {
            Box(Modifier.size(IcodeSizes.EnvIconSplash)) {
                // Until this is known Android's own splash covers the page (MainActivity): nothing sets out unseen.
                if (actions.captureMode || state.systemAccess != null) {
                    IcodeEnvIcon(Modifier.fillMaxSize(), contentDescription = "iCode", onSettled = { arrived = true })
                }
            }
            Text("iCode", style = IcodeType.Display)
        }
        Text("Code anywhere.", style = IcodeType.MonoSmall.copy(color = IcodeColors.TextMuted))
    }
}
