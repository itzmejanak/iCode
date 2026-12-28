package dev.icode.mobile.domain

/** Phone control (docs/voice-and-phone-control.md): iCode's accessibility service, Shizuku, the bubble. */
sealed interface PhoneIntent : ICodeIntent {
    /** What iCode may do on the phone, read again: Settings' page opened, or iCode came back to the front. */
    data object Refresh : PhoneIntent

    /** iCode's service turned on through Shizuku, restricted settings allowed first: one tap for Android's walk. */
    data object TurnOnWithShizuku : PhoneIntent

    /** Phone control off: the service turns itself off; Android's page turns it on again. */
    data object TurnOff : PhoneIntent

    /** Shizuku asks the user to allow iCode. */
    data object RequestShizuku : PhoneIntent

    /**
     * Android's page for iCode's service: where it is turned on, and where its shortcut on Android's
     * accessibility button is turned off; the Accessibility list where a phone has no such page.
     */
    data object OpenAccessibility : PhoneIntent

    /** The bubble out again, or put away with the glow, in the owner's words. */
    data class ShowBubble(val shown: Boolean) : PhoneIntent

    /** Brings the app the assistant was last working in back to the foreground (#75). */
    data object ShowLastApp : PhoneIntent

    /** Clears the in-memory redacted phone-control activity audit log (#82). */
    data object ClearAuditLog : PhoneIntent

    /** Opens Android's Notification access settings for `phone_notifications`. */
    data object OpenNotificationAccess : PhoneIntent
}
