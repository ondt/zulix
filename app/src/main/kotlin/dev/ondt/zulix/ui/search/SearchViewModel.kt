package dev.ondt.zulix.ui.search

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.Search
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.toSearch
import dev.ondt.zulix.core.search.SearchSuggestion
import dev.ondt.zulix.core.search.TypedTerm
import dev.ondt.zulix.core.search.parseSearch
import dev.ondt.zulix.core.search.searchSuggestions
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.RecentSearch
import dev.ondt.zulix.data.RecentSearches
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.home.HomeStates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.Instant
import javax.inject.Inject

@HiltViewModel
class SearchViewModel @Inject constructor(
    sessions: SessionManager,
    private val recentSearches: RecentSearches,
    private val looks: SearchLooks,
    states: HomeStates,
) : ViewModel() {
    private val login = sessions.requireLogin()
    private val session = login.session
    val realm = session.state
    val recent = recentSearches.of(login.account).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The people and channels to pick from. Null until worked out. */
    val choices = states.picker(login)

    /**
     * What a search found: a feed of its own, whose view model lives in [store] for as long as the
     * search stays, so that you come back to it as you left it.
     */
    class Results(val search: Search, val screen: Screen.Feed) {
        val store = ViewModelStore()
    }

    var results by mutableStateOf<Results?>(null)
        private set

    /** What was typed that means nothing, once you're done typing it. */
    var problem by mutableStateOf<TypedTerm?>(null)
        private set

    /** The search that [text] and [scope] make, or null. */
    private suspend fun read(text: String, scope: Narrow?): Search? {
        val realm = realm.filterNotNull().first()
        val typed = parseSearch(text, realm).search ?: return null
        return Search.of(scope?.toSearch(realm.selfUserId)?.terms.orEmpty() + typed.terms)
    }

    /** Shows what [text] finds within [scope]. The search before stops, and nothing of it stays. */
    suspend fun run(text: String, scope: Narrow?, isTyping: Boolean) {
        val terms = parseSearch(text, realm.filterNotNull().first()).terms
        val wrong = terms.find { it.term == null }
        if (wrong != null && wrong === terms.last() && isTyping) {
            // Still being typed. What the rest finds stays.
            problem = null
            return
        }
        problem = wrong
        show(if (wrong == null) read(text, scope) else null)
    }

    private suspend fun show(search: Search?) {
        val old = results
        if (search == old?.search) return
        results = search?.let {
            // The cards have the newest on top, but a day or a message searched around is where they open.
            val opensAtNewest = looks.results.value == SearchResults.CARDS && it.day == null && it.near == null
            val narrow = it.toNarrow(realm.filterNotNull().first().selfUserId)
            Results(it, Screen.Feed(narrow, isFound = true, opensAtNewest = opensAtNewest))
        }
        old?.store?.clear()
    }

    /** Puts the search among the recent ones: it really ran, rather than being passed through while typing. */
    fun keep(text: String, scope: Narrow?) {
        viewModelScope.launch {
            val typed = parseSearch(text, realm.filterNotNull().first()).search ?: return@launch
            recentSearches.add(login.account, RecentSearch(typed, scope))
        }
    }

    fun forget(searches: List<RecentSearch>) {
        viewModelScope.launch { recentSearches.remove(login.account, searches) }
    }

    fun restore(searches: List<RecentSearch>) {
        viewModelScope.launch { recentSearches.restore(login.account, searches) }
    }

    /** Whom you wrote with last. */
    fun recentPeople(realm: RealmState): List<User> = realm.recentDirect.entries.sortedByDescending { it.value }.asSequence()
        .mapNotNull { (conversation, _) -> conversation.otherUserIds.singleOrNull()?.let { realm.users[it] } }
        .filter { it.isActive && it.id !in realm.mutedUserIds }
        .take(RECENT).toList()

    /** The channels last written in. */
    fun recentChannels(realm: RealmState): List<Channel> = session.store.newest.value.orEmpty().entries.asSequence()
        .mapNotNull { (conversation, message) -> (conversation as? Conversation.Topic)?.let { it.channelId to message.id } }
        .sortedByDescending { it.second }.map { it.first }.distinct()
        .mapNotNull { realm.channels[it] }.filter { !it.isArchived }
        .take(RECENT).toList()

    /** What may be meant by [text], again once the topics of the channel in it are known. */
    fun suggestions(text: String, scope: Narrow?): Flow<List<SearchSuggestion>> = flow {
        val realm = realm.filterNotNull().first()
        val within = scope?.toSearch(realm.selfUserId)
        val typed = parseSearch(text, realm)
        fun now() = searchSuggestions(typed, text.last().isWhitespace(), within, realm, session.knownTopics(), MOST_OF_KIND)
        emit(now())
        val terms = within?.terms.orEmpty() + typed.terms.mapNotNull { it.term }
        val channel = terms.firstNotNullOfOrNull { term -> (term as? SearchTerm.InChannel)?.takeIf { !it.isNegated } } ?: return@flow
        try {
            session.refreshTopicList(channel.channelId, learn = false)
            emit(now())
        } catch (_: IOException) {
            // Those known have to do.
        } catch (_: ZulipException) {
            // A channel you can't see into.
        }
    }.flowOn(Dispatchers.Default)

    /** A topic with the time of its newest message, if that's saved. */
    class TopicChoice(val name: String, val lastAt: Instant?)

    /** The channel's topics, newest first. */
    fun topics(channelId: Int): Flow<List<TopicChoice>> = combine(session.shownTopics(channelId), session.store.newest) { shown, newest ->
        shown.topics.map { topic ->
            val last = newest?.get(Conversation.Topic(channelId, topic.name))?.takeIf { it.id >= topic.maxId }
            TopicChoice(topic.name, last?.sentAt)
        }
    }

    suspend fun refreshTopics(channelId: Int) = try {
        session.refreshTopicList(channelId, learn = false)
    } catch (_: IOException) {
        // The saved ones have to do.
    } catch (_: ZulipException) {
        // The same.
    }

    override fun onCleared() {
        results?.store?.clear()
    }

    private companion object {
        /** How many recent people or channels are offered first. */
        const val RECENT = 3

        /** Enough to tell which letter to type next, with room for every kind among the most there can be. */
        const val MOST_OF_KIND = 6
    }
}
