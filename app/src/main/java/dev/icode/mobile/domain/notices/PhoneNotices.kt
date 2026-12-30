package dev.icode.mobile.domain.notices

/** What phone control tells (docs/engineering-rules.md). */
object PhoneNotices {
    fun shizukuRefused() = Notice(
        NoticeTone.Problem, NoticeSource.Phone, "Couldn't turn phone control on with Shizuku",
        detail = "Turn it on in Android's Accessibility settings instead.",
    )

    /** The floating panel's Screen: Android gave no picture of the app under it. */
    fun noScreen() = Notice(
        NoticeTone.HeadsUp, NoticeSource.Phone, "Couldn't take a picture of this screen",
        detail = "Android gives none of a secure window, such as a bank's or a password's.",
    )

    /** Floating error recovery "Show me the app": Android could not foreground the target app (#75). */
    fun appNotOpened(appName: String) = Notice(
        NoticeTone.HeadsUp, NoticeSource.Phone, "Couldn't open $appName",
        detail = "Switch to it from Android's app switcher.",
    )

    /** Put away inside iCode, where no notification offers it back: where its switch is. */
    fun assistantHidden() = Notice(
        NoticeTone.Done, NoticeSource.Assistant, "Floating assistant hidden",
        detail = "Turn it on again in Settings › Assistant.", keep = NoticeKeep.Moment,
    )
}
