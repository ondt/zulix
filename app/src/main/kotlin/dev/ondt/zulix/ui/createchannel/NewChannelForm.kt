package dev.ondt.zulix.ui.createchannel

import android.os.Bundle
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.SavedStateHandle
import dagger.hilt.android.lifecycle.ActivityRetainedSavedState
import dagger.hilt.android.scopes.ActivityRetainedScoped
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.ChannelKind
import dev.ondt.zulix.core.model.ChannelPermission
import dev.ondt.zulix.core.model.GroupSetting
import dev.ondt.zulix.core.model.NewChannel
import dev.ondt.zulix.core.model.Role
import dev.ondt.zulix.core.model.TopicsPolicy
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.allMembers
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canSetDeletePolicy
import dev.ondt.zulix.core.session.canSetTopicsPolicy
import dev.ondt.zulix.core.session.creatableChannels
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.SessionState
import dev.ondt.zulix.ui.compose.folded
import dev.ondt.zulix.ui.newconversation.Choice
import dev.ondt.zulix.ui.whocan.role
import dev.ondt.zulix.ui.whocan.settingOf
import dev.ondt.zulix.ui.whocan.simplified
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.text.Collator
import javax.inject.Inject

/** What was added as subscribers: a person, or everyone in a group or in another channel. */
@Serializable
sealed interface Added {
    @Serializable
    data class Person(val id: Int) : Added

    @Serializable
    data class Group(val id: Int) : Added

    @Serializable
    data class OfChannel(val id: Int) : Added
}

/** Someone who will be subscribed, because of [from], or added by themselves if that's null. */
class Subscriber(val user: User, val from: Added?)

/**
 * What's filled in for a new channel, on all pages of the form. It outlives them: [NewChannelForms] has it.
 *
 * What's typed stays in the app: never put it in a log.
 */
@Stable
class NewChannelForm internal constructor(private val selfUserId: Int, saved: Saved?) {
    @Serializable
    internal class Saved(
        val name: String,
        val description: String,
        val kind: ChannelKind?,
        val hasSharedHistory: Boolean,
        val folderId: Int?,
        val isAnnounced: Boolean,
        val topicsPolicy: TopicsPolicy,
        val permissions: Map<ChannelPermission, GroupSetting>,
        val added: List<Added>,
        val removed: Set<Int>,
    )

    val name = TextFieldState(saved?.name.orEmpty())
    val description = TextFieldState(saved?.description.orEmpty())

    /** Null until you choose one. */
    var kind by mutableStateOf(saved?.kind)
    var hasSharedHistory by mutableStateOf(saved?.hasSharedHistory ?: true)
    var folderId by mutableStateOf(saved?.folderId)
    var isAnnounced by mutableStateOf(saved?.isAnnounced ?: true)
    var topicsPolicy by mutableStateOf(saved?.topicsPolicy ?: TopicsPolicy.INHERIT)

    /** Only those you changed, so that the server sets the rest. */
    var permissions by mutableStateOf(saved?.permissions.orEmpty())
        private set

    /** In the order they were added, the last one first. */
    var added by mutableStateOf(saved?.added ?: listOf(Added.Person(selfUserId)))
        private set

    /** People taken out again, though a group or channel that was added has them. */
    var removed by mutableStateOf(saved?.removed.orEmpty())
        private set

    /** The subscribers of the channels that were added, once the server has told. */
    private val members = mutableStateMapOf<Int, List<Int>>()

    /** Who will be subscribed, as [follow] last worked it out. */
    internal var subscribers by mutableStateOf<List<Choice<Subscriber>>?>(null)
        private set

    /** The channels whose subscribers couldn't be loaded. */
    private val failed = mutableStateMapOf<Int, Unit>()

    /** Whether leaving it would lose anything that takes effort. */
    val hasWork: Boolean
        get() = name.text.isNotBlank() || description.text.isNotBlank() || permissions.isNotEmpty() ||
            added != listOf(Added.Person(selfUserId))

    internal fun save() = Saved(
        name.text.toString(),
        description.text.toString(),
        kind,
        hasSharedHistory,
        folderId,
        isAnnounced,
        topicsPolicy,
        permissions,
        added,
        removed,
    )

    /** The kind you chose, or the usual one if you didn't or may not create such a channel anymore. */
    fun kind(realm: RealmState): ChannelKind = realm.creatableChannels.let { kinds -> kind?.takeIf { it in kinds } ?: kinds.firstOrNull() }
        ?: ChannelKind.PUBLIC

    fun setting(permission: ChannelPermission, realm: RealmState): GroupSetting = permissions[permission] ?: default(permission, realm)

    private fun default(permission: ChannelPermission, realm: RealmState) =
        permission.default?.let(realm::settingOf) ?: GroupSetting(userIds = setOf(selfUserId))

    fun choose(permission: ChannelPermission, setting: GroupSetting, realm: RealmState) {
        permissions = if (setting == default(permission, realm)) permissions - permission else permissions + (permission to setting)
    }

    /**
     * Whether later subscribers may be kept from seeing older messages: only in a private channel, and only while everyone may start
     * topics, as they could take a new topic for one that exists (stream_settings_components.ts).
     */
    fun canProtectHistory(realm: RealmState) = kind(realm) == ChannelKind.PRIVATE && !limitsTopics(realm)

    fun limitsTopics(realm: RealmState) = setting(ChannelPermission.START_TOPICS, realm).role(realm) != Role.EVERYONE

    fun isHistoryProtected(realm: RealmState) = !hasSharedHistory && canProtectHistory(realm)

    /** The permissions that you may choose and that mean something for the channel. */
    fun offered(realm: RealmState): Set<ChannelPermission> = ChannelPermission.entries.filterTo(LinkedHashSet()) {
        when (it) {
            ChannelPermission.DELETE_ANY, ChannelPermission.DELETE_OWN -> realm.canSetDeletePolicy

            // Everyone except guests can subscribe to the others anyway.
            ChannelPermission.SUBSCRIBE -> kind(realm) == ChannelKind.PRIVATE

            else -> true
        }
    }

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
        is Added.Group -> realm.userGroups[added.id]?.let { allMembers(realm.userGroups, it) }.orEmpty()
        is Added.OfChannel -> members[added.id].orEmpty()
    }

    fun isLoaded(channel: Added.OfChannel) = channel.id in members

    fun hasFailed(channel: Added.OfChannel) = channel.id in failed

    /** You first, and then by name. */
    fun subscribers(realm: RealmState): List<Subscriber> {
        val found = LinkedHashMap<Int, Added?>()
        for (one in added.asReversed().sortedBy { it !is Added.Person }) {
            for (id in people(one, realm)) {
                if (id !in removed && id !in found) found[id] = one.takeUnless { it is Added.Person }
            }
        }
        val order = Collator.getInstance()
        return found.mapNotNull { (id, from) -> realm.users[id]?.takeIf { it.isActive }?.let { Subscriber(it, from) } }
            .map { it to order.getCollationKey(it.user.name) }
            .sortedWith(compareBy({ it.first.user.id != selfUserId }, { it.second }))
            .map { it.first }
    }

    /** Keeps [subscribers] up to date while a page shows. Sorting thousands of names takes too long for a frame. */
    internal suspend fun follow(states: Flow<RealmState?>) = combine(
        snapshotFlow { Triple(added, removed, members.toMap()) },
        states.filterNotNull().distinctUntilChanged { old, new -> old.users === new.users && old.userGroups === new.userGroups },
    ) { _, realm -> realm }.collectLatest { realm ->
        subscribers = withContext(Dispatchers.Default) { subscribers(realm).map { Choice(it, it.user.name.folded()) } }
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

    /** Asks for whatever is still missing to know the subscribers. */
    internal suspend fun loadAll(api: ZulipApi) = added.filterIsInstance<Added.OfChannel>().filterNot(::isLoaded).forEach { load(it, api) }

    /** To send. Settings you may not choose, or that don't fit the channel's kind, are left to the server. */
    internal fun channel(realm: RealmState, subscriberIds: List<Int>): NewChannel {
        val kind = kind(realm)
        val offered = offered(realm)
        return NewChannel(
            name.text.trim().toString(),
            description.text.trim().toString(),
            kind,
            hasSharedHistory = if (kind == ChannelKind.PRIVATE) !isHistoryProtected(realm) else null,
            subscriberIds,
            // As the web app, also in a channel that you don't know.
            isAnnounced = kind != ChannelKind.PRIVATE && realm.newChannelRules.announcementsChannelId
                ?.let { isAnnounced || realm.channel(it) == null } == true,
            folderId?.takeIf { realm.folders[it]?.isArchived == false },
            topicsPolicy.takeIf { it != TopicsPolicy.INHERIT && realm.canSetTopicsPolicy },
            permissions.filterKeys { it in offered }.mapValues { (permission, setting) ->
                setting.simplified(permission.allowsGuests, realm)
            },
        )
    }
}

/** The forms of new channels, one for each account, so that Android stopping the app doesn't lose what's in them. */
@ActivityRetainedScoped
class NewChannelForms @Inject constructor(@ActivityRetainedSavedState saved: SavedStateHandle) {
    private val forms = HashMap<String, NewChannelForm>()
    private val left: Map<String, NewChannelForm.Saved> =
        saved.get<Bundle>(SAVED)?.getString(SAVED)?.let(::decode).orEmpty()

    init {
        saved.setSavedStateProvider(SAVED) {
            Bundle().apply { putString(SAVED, Json.encodeToString(forms.mapValues { (_, form) -> form.save() })) }
        }
        // Also of an account that isn't open now.
        for ((name, form) in left) forms[name] = NewChannelForm(name.substringAfterLast(' ').toInt(), form)
    }

    fun of(account: Account): NewChannelForm = forms.getOrPut(account.key.name) { NewChannelForm(account.key.userId, null) }

    /** The channel was created, or its form left. */
    fun drop(account: Account, form: NewChannelForm) {
        forms.remove(account.key.name, form)
    }

    private companion object {
        const val SAVED = "new channels"

        /** Nothing if another version of the app saved it in its own way. */
        fun decode(text: String): Map<String, NewChannelForm.Saved>? = try {
            Json.decodeFromString<Map<String, NewChannelForm.Saved>>(text)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
