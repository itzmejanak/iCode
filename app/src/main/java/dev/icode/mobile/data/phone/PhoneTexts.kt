package dev.icode.mobile.data.phone

import android.view.accessibility.AccessibilityNodeInfo

/** What stands in [node], a prompt left out. */
internal fun heldBy(node: AccessibilityNodeInfo): String = node.text?.toString()?.takeUnless { node.isShowingHintText }.orEmpty()

/** All that [node] says, exact: its own text, or else that of what is in it, line by line; null for a password. */
internal fun saidBy(node: AccessibilityNodeInfo): String? {
    if (node.isPassword) return null
    val own = heldBy(node).ifEmpty { node.contentDescription?.toString()?.takeUnless { node.isEditable }.orEmpty() }
    if (own.isNotEmpty() || node.isEditable) return own
    return (0 until node.childCount).mapNotNull(node::getChild).filter { it.isVisibleToUser }.mapNotNull(::saidBy).filter(String::isNotEmpty).joinToString("\n")
}
