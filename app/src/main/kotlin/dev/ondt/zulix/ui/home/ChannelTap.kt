package dev.ondt.zulix.ui.home

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.data.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
class ChannelTapSettings @Inject constructor(@ApplicationContext context: Context, @AppScope scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("channel_touch") }

    private val _taps = MutableStateFlow<ChannelTaps?>(null)

    /** Null for a moment at startup. Changes show at once and are saved in the background. */
    val taps: StateFlow<ChannelTaps?> = _taps.asStateFlow()

    init {
        scope.launch {
            val saved = store.data.first()
            val default = ChannelTaps()
            _taps.value = ChannelTaps(
                saved.tap(CHANNELS, ChannelTaps.inChannels) ?: default.channels,
                saved.tap(INBOX, ChannelTaps.inInbox) ?: default.inbox,
            )
            _taps.filterNotNull().drop(1).collect { taps ->
                store.edit {
                    it[CHANNELS] = taps.channels.name
                    it[INBOX] = taps.inbox.name
                }
            }
        }
    }

    fun change(change: (ChannelTaps) -> ChannelTaps) = _taps.update { it?.let(change) }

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
