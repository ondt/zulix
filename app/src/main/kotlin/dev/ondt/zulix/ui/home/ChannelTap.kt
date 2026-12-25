package dev.ondt.zulix.ui.home

import androidx.compose.runtime.Immutable
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** What a tap on a channel can do. A long press always opens its menu. */
enum class ChannelAction {
    TOPICS,
    FEED,

    /** Folds its topics away in the Inbox, and brings them back. */
    FOLD,
}

/** What a tap on a channel does in the Channels tab and in the Inbox. */
@Immutable
data class ChannelTaps(val channels: ChannelAction = ChannelAction.TOPICS, val inbox: ChannelAction = ChannelAction.FEED) {
    companion object {
        /** What a channel's sheet can open. */
        val views = setOf(ChannelAction.TOPICS, ChannelAction.FEED)
        val inChannels = listOf(ChannelAction.TOPICS, ChannelAction.FEED)
        val inInbox = listOf(ChannelAction.TOPICS, ChannelAction.FEED, ChannelAction.FOLD)
    }
}

/** Kept on this phone, whichever account you use. */
@Singleton
class ChannelTapSettings @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.CHANNEL_TAPS]

    /** Null for a moment at startup. */
    val taps: StateFlow<ChannelTaps?> = store.stateOnceRead(::read)

    fun change(change: (ChannelTaps) -> ChannelTaps) = store.change {
        val taps = change(read(it))
        it[CHANNELS] = taps.channels.name
        it[INBOX] = taps.inbox.name
    }

    private fun read(saved: Preferences): ChannelTaps {
        val default = ChannelTaps()
        return ChannelTaps(
            saved.tap(CHANNELS, ChannelTaps.inChannels) ?: default.channels,
            saved.tap(INBOX, ChannelTaps.inInbox) ?: default.inbox,
        )
    }

    /** Up to 0.95 a long press had a choice too, which is saved after a comma. */
    private fun Preferences.tap(key: Preferences.Key<String>, choices: List<ChannelAction>): ChannelAction? {
        val name = this[key]?.substringBefore(",")
        return choices.find { it.name == name }
    }

    private companion object {
        val CHANNELS = stringPreferencesKey("channels")
        val INBOX = stringPreferencesKey("inbox")
    }
}
