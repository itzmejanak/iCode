package dev.icode.mobile.data.assistant.tools

/** Which of the two sets of phone tools a turn gets (docs/phone-control-steps.md, 5.6 and 5.7): set from the computer, for as long as iCode runs. */
internal object PhoneToolChoice {
    @Volatile
    var few = false
}
