package dev.ondt.zulix.ui.home

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModel
import androidx.navigation3.runtime.NavKey
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import dev.ondt.zulix.ui.Screen
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

/** The channels last opened in each account, by ID, the newest first. Only on this phone. */
@Singleton
class LastChannels @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.OPENING]

    fun of(account: AccountKey): Flow<List<Int>> = store.flow { read(it, account) }

    fun onOpened(account: AccountKey, channelId: Int) = store.change {
        it[key(account)] = (listOf(channelId) + (read(it, account) - channelId)).take(KEPT).joinToString(",")
    }

    suspend fun delete(account: AccountKey) {
        store.change { it -= key(account) }
        store.save()
    }

    private fun read(saved: Preferences, account: AccountKey) = saved[key(account)].orEmpty().split(',').mapNotNull(String::toIntOrNull)

    private fun key(account: AccountKey) = stringPreferencesKey("last_channels ${account.name}")

    companion object {
        /** More than are shown, as some may be archived or left by then. */
        private const val KEPT = 20
        const val SHOWN = 3
    }
}

@HiltViewModel
class LastChannelsViewModel @Inject constructor(private val channels: LastChannels) : ViewModel() {
    fun onOpened(account: AccountKey, channelId: Int) = channels.onOpened(account, channelId)
}

/** Those of [ids] to offer, without the ones that are gone, archived or not subscribed to anymore. */
internal fun RealmState.lastChannels(ids: List<Int>): List<Channel> =
    ids.asSequence().mapNotNull(channels::get).filter { !it.isArchived }.take(LastChannels.SHOWN).toList()

/** The channel whose topics or feed this shows, or whose only conversation, if it has just the general chat. */
internal fun NavKey.openedChannel(realm: RealmState?): Int? = when (this) {
    is Screen.ChannelTopics -> channelId

    is Screen.Feed -> when (val narrow = narrow) {
        is Narrow.InChannel -> narrow.channelId

        is Narrow.InConversation -> (narrow.conversation as? Conversation.Topic)?.channelId
            ?.takeIf { realm?.channel(it)?.isGeneralChatOnly == true }

        else -> null
    }

    else -> null
}
