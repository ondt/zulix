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

/** What touching a channel can do. */
enum class ChannelAction {
    TOPICS,
    FEED,

    /** Folds its topics away in the Inbox, and brings them back. */
    FOLD,
}

/** What a tap and a long press on a channel do, which may be the same. */
@Immutable
data class ChannelTouch(val tap: ChannelAction, val hold: ChannelAction) {
    val folds get() = tap == ChannelAction.FOLD || hold == ChannelAction.FOLD

    companion object {
        val TopicsFirst = ChannelTouch(ChannelAction.TOPICS, ChannelAction.FEED)
        val FeedFirst = ChannelTouch(ChannelAction.FEED, ChannelAction.TOPICS)
    }
}

/** What touching a channel does in the Channels tab and in the Inbox. */
@Immutable
data class ChannelTouches(val channels: ChannelTouch = ChannelTouch.TopicsFirst, val inbox: ChannelTouch = ChannelTouch.FeedFirst) {
    companion object {
        val inChannels = listOf(ChannelAction.TOPICS, ChannelAction.FEED)
        val inInbox = listOf(ChannelAction.TOPICS, ChannelAction.FEED, ChannelAction.FOLD)
    }
}

/** Kept on this phone, whichever account you use. */
@Singleton
class ChannelTouchSettings @Inject constructor(@ApplicationContext context: Context, @AppScope scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("channel_touch") }

    private val _touches = MutableStateFlow<ChannelTouches?>(null)

    /** Null for a moment at startup. Changes show at once and are saved in the background. */
    val touches: StateFlow<ChannelTouches?> = _touches.asStateFlow()

    init {
        scope.launch {
            val saved = store.data.first()
            val default = ChannelTouches()
            _touches.value = ChannelTouches(
                saved.touch(CHANNELS, ChannelTouches.inChannels) ?: default.channels,
                saved.touch(INBOX, ChannelTouches.inInbox) ?: default.inbox,
            )
            _touches.filterNotNull().drop(1).collect { touches ->
                store.edit {
                    it[CHANNELS] = touches.channels.run { "$tap,$hold" }
                    it[INBOX] = touches.inbox.run { "$tap,$hold" }
                }
            }
        }
    }

    fun change(change: (ChannelTouches) -> ChannelTouches) = _touches.update { it?.let(change) }

    private fun Preferences.touch(key: Preferences.Key<String>, choices: List<ChannelAction>): ChannelTouch? {
        val actions = this[key].orEmpty().split(",").mapNotNull { name -> choices.find { it.name == name } }
        return if (actions.size == 2) ChannelTouch(actions[0], actions[1]) else null
    }

    private companion object {
        val CHANNELS = stringPreferencesKey("channels")
        val INBOX = stringPreferencesKey("inbox")
    }
}
