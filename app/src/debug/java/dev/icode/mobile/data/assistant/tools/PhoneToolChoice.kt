package dev.icode.mobile.data.assistant.tools

/** Which of the two sets of phone tools a turn gets (docs/phone-control-steps.md, 5.6 to 5.8): the new ones, to be tried in real use before the old go. The computer can set the old ones, for as long as iCode runs. */
internal object PhoneToolChoice {
    @Volatile
    var few = true
}
