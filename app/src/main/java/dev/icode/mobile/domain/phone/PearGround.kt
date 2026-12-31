package dev.icode.mobile.domain.phone

import dev.icode.mobile.domain.voice.VoiceFrom

/**
 * What the pear stands on (docs/voice-and-phone-control.md): iCode's own screen says which of its pages is
 * open, and whoever holds the pear reads it. [free]: it may float there; [ear]: the microphone it hears by.
 */
enum class PearGround(val free: Boolean, val ear: VoiceFrom = VoiceFrom.Bubble) {
    /** Another app, or the home screen. */
    Abroad(true),

    /** A page of iCode. */
    Page(true),

    /** iCode's first pages, or a page or sheet that draws the pear itself: there are never two. */
    SetUp(false),

    /** The assistant's page: it draws the pear itself, on its message field. */
    Chat(false, VoiceFrom.Chat),
}
