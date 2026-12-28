package dev.ondt.zulix.ui.person

/**
 * Where everything about a person is.
 *
 * TODO: Only one of these will stay. Then this file and its row on the debug page (DebugVariants.kt) go. Without PAGE, so do ProfileScreen.kt
 *  with both of its screens and the short card in PersonCardSheet.kt. Without CARD, so do ViewerOverSheet.kt and the card's
 *  part for [CARD].
 */
enum class ProfileLook {
    /** On a screen of its own, which the card leads to. */
    PAGE,

    /** On the card itself, with the lists of channels and groups as steps of the same sheet. */
    CARD,
}
