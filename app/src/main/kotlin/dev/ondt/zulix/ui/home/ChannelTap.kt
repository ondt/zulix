package dev.ondt.zulix.ui.home

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** What a tap on a channel can open. A long press always opens its menu. */
enum class ChannelAction {
    TOPICS,
    FEED,
}

/** What a tap on a channel opens, in every list of channels. Kept on this phone, whichever account you use. */
@Singleton
class ChannelTapSettings @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.CHANNEL_TAPS]

    /** Null for a moment at startup. */
    val tap: StateFlow<ChannelAction?> = store.stateOnceRead(::read)

    fun set(tap: ChannelAction) = store.change { it[TAP] = tap.name }

    /** Up to 0.95 a long press had a choice too, which is saved after a comma. */
    private fun read(saved: Preferences): ChannelAction {
        val name = saved[TAP]?.substringBefore(",")
        return ChannelAction.entries.find { it.name == name } ?: ChannelAction.TOPICS
    }

    private companion object {
        val TAP = stringPreferencesKey("channels")
    }
}
