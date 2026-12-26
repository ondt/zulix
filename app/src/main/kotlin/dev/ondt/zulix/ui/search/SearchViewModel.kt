package dev.ondt.zulix.ui.search

import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Search
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.search.SearchSuggestion
import dev.ondt.zulix.core.search.TypedTerm
import dev.ondt.zulix.core.search.parseSearch
import dev.ondt.zulix.core.search.searchSuggestions
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.RecentSearches
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.channel.RestOfTopics
import dev.ondt.zulix.ui.channel.knownTopics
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
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.time.Instant
import javax.inject.Inject

@HiltViewModel
class SearchViewModel @Inject constructor(
    shown: ShownLogin,
    private val recentSearches: RecentSearches,
    private val looks: SearchLooks,
    states: HomeStates,
    saved: SavedStateHandle,
) : ViewModel() {
    private val login = shown.get()
    private val session = login.session
    val realm = session.state

    /** Null until read. */
    val recent = recentSearches.of(login.account).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The people and channels to pick from. Null until worked out. */
    val choices = states.picker(login)

    /**
     * What a search found: a feed of its own, whose view model lives in [store] for as long as the
     * search stays, so that you come back to it as you left it.
     */
    class Results(val search: Search, val screen: Screen.Feed, val leftAt: Long?) {
        val store = ViewModelStore()

        /** Tells the message at the start of the list, or null where the results open by themselves. */
        var place: () -> Long? = { leftAt ?: screen.messageId }
    }

    /** Which message the results of [search] were scrolled to. */
    @Serializable
    private class Left(val search: Search, val messageId: Long)

    /** From before Android ended the app, until the first search. */
    private var left = saved.get<Bundle>(LEFT)?.getString(LEFT)?.let { Json.decodeFromString<Left>(it) }

    init {
        saved.setSavedStateProvider(LEFT) {
            val now = results?.let { shown -> shown.place()?.let { Left(shown.search, it) } } ?: left
            Bundle().apply { putString(LEFT, now?.let { Json.encodeToString(it) }) }
        }
    }

    var results by mutableStateOf<Results?>(null)
        private set

    /** What was typed that means nothing, once you're done typing it. */
    var problem by mutableStateOf<TypedTerm?>(null)
        private set

    /** Shows what [pills] and [text] find together. The search before stops, and nothing of it stays. */
    suspend fun run(pills: List<SearchTerm>, text: String, isTyping: Boolean) {
        val typed = parseSearch(text, realm.filterNotNull().first())
        val wrong = typed.terms.find { it.term == null }
        if (wrong != null && wrong === typed.terms.last() && isTyping) {
            // Still being typed. What the rest finds stays.
            problem = null
            val rest = pills + typed.terms.mapNotNull { it.term }
            if (results == null && rest.isNotEmpty()) show(Search.of(rest))
            return
        }
        problem = wrong
        val terms = pills + typed.search?.terms.orEmpty()
        show(if (wrong != null || terms.isEmpty()) null else Search.of(terms))
    }

    private suspend fun show(search: Search?) {
        val old = results
        if (search == old?.search) return
        results = search?.let {
            // The cards have the newest on top, but a day or a message searched around is where they open.
            val opensAtNewest = looks.results.value == SearchResults.CARDS && it.day == null && it.near == null
            val narrow = it.toNarrow(realm.filterNotNull().first().selfUserId)
            val messageId = left?.takeIf { left -> left.search == it }?.messageId
            // Results may have been scrolled far. A feed opens around that message, but which cards there are depends on all from
            // the newest down to it.
            Results(
                it,
                Screen.Feed(narrow, messageId.takeIf { !opensAtNewest }, isFound = true, opensAtNewest = opensAtNewest),
                leftAt = messageId.takeIf { opensAtNewest },
            )
        }
        if (search != null) left = null
        old?.store?.clear()
    }

    /** Puts the search among the recent ones: it really ran, rather than being passed through while typing. */
    fun keep(pills: List<SearchTerm>, text: String) {
        viewModelScope.launch {
            val typed = parseSearch(text, realm.filterNotNull().first())
            val terms = pills + typed.search?.terms.orEmpty()
            if (typed.invalid == null && terms.isNotEmpty()) recentSearches.add(login.account, Search.of(terms))
        }
    }

    fun forget(searches: List<Search>) {
        viewModelScope.launch { recentSearches.remove(login.account, searches) }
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

    /** What may be meant by [text] after [pills], again once the topics of the channel in them are known. */
    fun suggestions(pills: List<SearchTerm>, text: String): Flow<List<SearchSuggestion>> = flow {
        val realm = realm.filterNotNull().first()
        val typed = parseSearch(text, realm)
        fun now() = searchSuggestions(typed, text.last().isWhitespace(), Search(pills), realm, session.knownTopics(), MOST_OF_KIND)
        emit(now())
        val terms = pills + typed.terms.mapNotNull { it.term }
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

    /** The channel's topics, newest first, and how it goes with those that aren't known yet. */
    class TopicChoices(val list: List<TopicChoice>, val rest: RestOfTopics?)

    fun topics(channelId: Int): Flow<TopicChoices> = combine(session.knownTopics(channelId), session.store.newest) { known, newest ->
        val choices = known.shown.topics.map { topic ->
            val last = newest?.get(Conversation.Topic(channelId, topic.name))?.takeIf { it.id >= topic.maxId }
            TopicChoice(topic.name, last?.sentAt)
        }
        TopicChoices(choices, known.rest)
    }

    override fun onCleared() {
        results?.store?.clear()
    }

    private companion object {
        const val LEFT = "left"

        /** How many recent people or channels are offered first. */
        const val RECENT = 3

        /** Enough to tell which letter to type next, with room for every kind among the most there can be. */
        const val MOST_OF_KIND = 6
    }
}
