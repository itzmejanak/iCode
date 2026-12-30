package dev.icode.mobile.domain.phone

/**
 * What the pear stands on (docs/voice-and-phone-control.md): iCode's own screen says which of its pages is
 * open, and whoever holds the pear reads it. [free]: it may float there.
 */
enum class PearGround(val free: Boolean) {
    /** Another app, or the home screen. */
    Abroad(true),

    /** A page of iCode. */
    Page(true),

    /** iCode's first pages: no assistant is there yet. */
    SetUp(false),

    /** The assistant's page: what the pear would say, the chat says. */
    Chat(false),
}
