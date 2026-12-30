package dev.icode.mobile.domain

/**
 * A turn that ended (docs/design-and-navigation.md): its workspace and chat, how many have ended so far, whether its
 * tools changed a file, and how it ended: [stopped] by the user, with a [failure], or finished.
 */
data class AssistantTurnEnd(val workspace: String?, val number: Int, val changedFiles: Boolean, val session: String? = null, val failure: String? = null, val stopped: Boolean = false) {
    val failed: Boolean get() = failure != null && !stopped
}
