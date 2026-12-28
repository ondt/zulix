package dev.ondt.zulix.ui.channel

/** What a tap on the switch between a channel's topics and its feed does ([ViewSwitching]). A swipe follows the finger in both. */
enum class SwitchMotion {
    /** Like opening a screen: a small part of the width and a crossfade. */
    SMALL,

    /** The whole width. */
    SLIDE,
}
