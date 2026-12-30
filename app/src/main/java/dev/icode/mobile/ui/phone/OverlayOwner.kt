package dev.icode.mobile.ui.phone

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner

/**
 * What Compose needs from a window that is no activity's (docs/voice-and-phone-control.md): a lifecycle,
 * resumed while the overlays are, a saved-state registry, with nothing to restore, and Back — the sheets'
 * own handlers first, else [onBack] — as the panel's window hears the key ([OverlayFrame]).
 */
internal class OverlayOwner(onBack: () -> Unit) : SavedStateRegistryOwner, OnBackPressedDispatcherOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
    override val onBackPressedDispatcher = OnBackPressedDispatcher { onBack() }

    fun start() {
        saved.performAttach()
        saved.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
    }

    /** iCode's own window goes out of sight with iCode: nothing of it moves meanwhile. */
    fun seen(seen: Boolean) {
        registry.currentState = if (seen) Lifecycle.State.RESUMED else Lifecycle.State.CREATED
    }

    fun stop() {
        registry.currentState = Lifecycle.State.DESTROYED
    }
}
