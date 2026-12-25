package dev.ondt.zulix.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The backgrounds of messages and of what's between them, in feeds and conversations. [ZulixTheme] puts the chosen
 * ones into [ZulixColors], and nothing else knows which are chosen. They're all steps from the page, which is also
 * behind the top bar and the message box. Messages that mention you are the same in each.
 *
 * TODO: Only one of these will stay. Then its colors go into [LightColors] and [DarkColors], and this file, the
 * parameter of [ZulixTheme] and the row in the settings go.
 */
enum class FeedLook(private val dark: Backgrounds, private val light: Backgrounds) {
    /** The bars and the gaps above them have the background of the top bar, and the messages are blocks on it. */
    MESSAGES(
        dark = Backgrounds(message = DarkRoles.surfaceContainer, bar = DarkRoles.surface, gap = DarkRoles.surface),
        light = Backgrounds(message = LightRoles.surfaceContainer, bar = LightRoles.surface, gap = LightRoles.surface),
    ),

    /** The messages and the gaps are one background, with the bars on it. */
    BARS(
        dark = Backgrounds(
            message = DarkRoles.surfaceContainer,
            bar = DarkRoles.surfaceContainerHigh,
            gap = DarkRoles.surfaceContainer,
        ),
        light = Backgrounds(message = LightRoles.surface, bar = LightRoles.surfaceContainerHigh, gap = LightRoles.surface),
    ),

    /** Bars on their messages, one block with them, and the page in the gap above each. */
    GAPS(
        dark = Backgrounds(message = DarkRoles.surfaceContainer, bar = DarkRoles.surfaceContainerHigh, gap = DarkRoles.surface),
        light = Backgrounds(
            message = LightRoles.surfaceContainer,
            bar = LightRoles.surfaceContainerHighest,
            gap = LightRoles.surface,
        ),
    ),
    ;

    fun on(colors: ZulixColors): ZulixColors = with(if (colors.isDark) dark else light) {
        colors.copy(messageBackground = message, topicBar = bar, feedBackground = gap)
    }

    private class Backgrounds(val message: Color, val bar: Color, val gap: Color)
}

/** The chosen [FeedLook], kept on this phone. */
@Singleton
class FeedLooks @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.FEED_LOOK]

    val chosen: StateFlow<FeedLook> = store.state { saved -> FeedLook.entries.find { it.name == saved[LOOK] } ?: FeedLook.MESSAGES }

    fun choose(look: FeedLook) = store.change { it[LOOK] = look.name }

    private companion object {
        val LOOK = stringPreferencesKey("look")
    }
}

@HiltViewModel
class FeedLookViewModel @Inject constructor(private val looks: FeedLooks) : ViewModel() {
    val chosen: StateFlow<FeedLook> = looks.chosen

    fun choose(look: FeedLook) = looks.choose(look)
}
