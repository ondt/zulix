package dev.ondt.zulix.ui.members

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.allMembers
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.SessionState
import dev.ondt.zulix.ui.compose.folded
import dev.ondt.zulix.ui.newconversation.Choice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.IOException

/** What was added to a channel or a group: a person, or everyone in a group or in a channel. */
@Serializable
sealed interface Added {
    @Serializable
    data class Person(val id: Int) : Added

    @Serializable
    data class Group(val id: Int) : Added

    @Serializable
    data class OfChannel(val id: Int) : Added
}

/** Someone who will be in it, because of [from], or added by themselves if that's null. */
class AddedPerson(val user: User, val from: Added?)

/**
 * Whom someone picks to be in a channel or a group, before it's sent. [AddPeopleList] shows and changes it. With [keepsGroups], groups
 * are added as they are, as members of a group. Otherwise they stand for the people in them.
 */
@Stable
class AddedPeople(private val selfUserId: Int, private val first: List<Added>, saved: Saved?, val keepsGroups: Boolean = false) {
    @Serializable
    class Saved(val added: List<Added>, val removed: Set<Int>)

    /** In the order they were added, the last one first. */
    var added by mutableStateOf(saved?.added ?: first)
        private set

    /** People taken out again, though a group or channel that was added has them. */
    var removed by mutableStateOf(saved?.removed.orEmpty())
        private set

    /** Those in the channels that were added, once the server has told. */
    private val members = mutableStateMapOf<Int, List<Int>>()

    /** The channels whose subscribers couldn't be loaded. */
    private val failed = mutableStateMapOf<Int, Unit>()

    /** Everyone it comes to, as [follow] last worked it out. */
    internal var people by mutableStateOf<List<Choice<AddedPerson>>?>(null)
        private set

    /** How many more it would be, who are in it already. */
    var alreadyIn by mutableIntStateOf(0)
        private set

    val hasChanged: Boolean get() = added != first

    /** Whether some of them aren't known yet. */
    val isLoading: Boolean get() = added.any { it is Added.OfChannel && !isLoaded(it) }

    val groupIds: Set<Int> get() = if (keepsGroups) added.filterIsInstance<Added.Group>().mapTo(LinkedHashSet()) { it.id } else emptySet()

    fun save() = Saved(added, removed)

    fun add(new: Added, login: SessionState.LoggedIn) {
        if (new is Added.Person) removed = removed - new.id
        added = listOf(new) + (added - new)
        if (new is Added.OfChannel) load(new, login)
    }

    /** Takes out a group or channel, with everyone who is only there because of it. */
    fun remove(old: Added, realm: RealmState) {
        added = added - old
        val left = added.flatMapTo(HashSet()) { people(it, realm) }
        removed = removed.filterTo(LinkedHashSet()) { it in left }
    }

    fun remove(user: User, realm: RealmState) {
        added = added - Added.Person(user.id)
        if (added.any { user.id in people(it, realm) }) removed = removed + user.id
    }

    /** Whom [added] stands for. Nobody while a channel's subscribers are loading. */
    fun people(added: Added, realm: RealmState): Collection<Int> = when (added) {
        is Added.Person -> listOf(added.id)
        is Added.Group -> if (keepsGroups) emptyList() else realm.userGroups[added.id]?.let { allMembers(realm.userGroups, it) }.orEmpty()
        is Added.OfChannel -> members[added.id].orEmpty()
    }

    fun isLoaded(channel: Added.OfChannel) = channel.id in members

    fun hasFailed(channel: Added.OfChannel) = channel.id in failed

    /** You first, and then by name. Without those [present] already. */
    fun people(realm: RealmState, present: Set<Int> = emptySet()): List<AddedPerson> {
        val found = LinkedHashMap<Int, Added?>()
        for (one in added.asReversed().sortedBy { it !is Added.Person }) {
            for (id in people(one, realm)) {
                if (id !in removed && id !in found && id !in present) found[id] = one.takeUnless { it is Added.Person }
            }
        }
        return found.mapNotNull { (id, from) -> realm.users[id]?.takeIf { it.isActive }?.let { AddedPerson(it, from) } }
            .byName(first = { it.user.id == selfUserId }) { it.user.name }
    }

    /** Keeps [people] up to date while a page shows. Sorting thousands of names takes too long for a frame. */
    internal suspend fun follow(states: Flow<RealmState?>, present: Flow<Set<Int>> = flowOf(emptySet())) = combine(
        snapshotFlow { Triple(added, removed, members.toMap()) },
        states.filterNotNull().distinctUntilChanged { old, new -> old.users === new.users && old.userGroups === new.userGroups },
        present,
    ) { _, realm, present -> realm to present }.collectLatest { (realm, present) ->
        val (new, old) = withContext(Dispatchers.Default) {
            val all = people(realm)
            all.filter { it.user.id !in present }.map { Choice(it, it.user.name.folded()) } to all.count { it.user.id in present }
        }
        people = new
        alreadyIn = old
    }

    /** Asks for the subscribers of [channel], unless they're known. */
    fun load(channel: Added.OfChannel, login: SessionState.LoggedIn) {
        if (isLoaded(channel)) return
        failed.remove(channel.id)
        login.scope.launch(Dispatchers.Main) {
            try {
                load(channel, login.session.api)
            } catch (_: IOException) {
                failed[channel.id] = Unit
            } catch (_: ZulipException) {
                failed[channel.id] = Unit
            }
        }
    }

    private suspend fun load(channel: Added.OfChannel, api: ZulipApi) {
        val ids = api.subscribers(channel.id)
        withContext(Dispatchers.Main) { members[channel.id] = ids }
    }

    /** What [Saved] doesn't have. */
    fun loadAgain(login: SessionState.LoggedIn) = added.filterIsInstance<Added.OfChannel>().forEach { load(it, login) }

    /** Asks for whatever is still missing to know all [people]. */
    internal suspend fun loadAll(api: ZulipApi) = added.filterIsInstance<Added.OfChannel>().filterNot(::isLoaded).forEach { load(it, api) }
}
