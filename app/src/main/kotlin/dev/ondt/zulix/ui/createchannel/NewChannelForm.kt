package dev.ondt.zulix.ui.createchannel

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import dagger.hilt.android.lifecycle.ActivityRetainedSavedState
import dagger.hilt.android.scopes.ActivityRetainedScoped
import dev.ondt.zulix.core.model.ChannelKind
import dev.ondt.zulix.core.model.ChannelPermission
import dev.ondt.zulix.core.model.GroupSetting
import dev.ondt.zulix.core.model.NewChannel
import dev.ondt.zulix.core.model.TopicsPolicy
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canSetDeletePolicy
import dev.ondt.zulix.core.session.canSetTopicsPolicy
import dev.ondt.zulix.core.session.creatableChannels
import dev.ondt.zulix.ui.channelform.ChannelForm
import dev.ondt.zulix.ui.channelform.isHistoryProtected
import dev.ondt.zulix.ui.channelform.means
import dev.ondt.zulix.ui.components.AccountForms
import dev.ondt.zulix.ui.members.Added
import dev.ondt.zulix.ui.members.AddedPeople
import dev.ondt.zulix.ui.whocan.settingOf
import dev.ondt.zulix.ui.whocan.simplified
import kotlinx.serialization.Serializable
import javax.inject.Inject

/**
 * What's filled in for a new channel, on all pages of the form. It outlives them: [NewChannelForms] has it.
 *
 * What's typed stays in the app: never put it in a log.
 */
@Stable
class NewChannelForm internal constructor(private val selfUserId: Int, saved: Saved?) : ChannelForm {
    @Serializable
    class Saved(
        val name: String,
        val description: String,
        val kind: ChannelKind?,
        val hasSharedHistory: Boolean,
        val folderId: Int?,
        val isAnnounced: Boolean,
        val topicsPolicy: TopicsPolicy,
        val permissions: Map<ChannelPermission, GroupSetting>,
        val subscribers: AddedPeople.Saved,
    )

    override val name = TextFieldState(saved?.name.orEmpty())
    override val description = TextFieldState(saved?.description.orEmpty())

    /** Null until you choose one. */
    private var kind by mutableStateOf(saved?.kind)
    private var hasSharedHistory by mutableStateOf(saved?.hasSharedHistory ?: true)
    private var folderId by mutableStateOf(saved?.folderId)
    var isAnnounced by mutableStateOf(saved?.isAnnounced ?: true)
    private var topicsPolicy by mutableStateOf(saved?.topicsPolicy ?: TopicsPolicy.INHERIT)

    /** Only those you changed, so that the server sets the rest. */
    private var permissions by mutableStateOf(saved?.permissions.orEmpty())

    val subscribers = AddedPeople(selfUserId, listOf(Added.Person(selfUserId)), saved?.subscribers)

    /** Whether leaving it would lose anything that takes effort. */
    val hasWork: Boolean
        get() = name.text.isNotBlank() || description.text.isNotBlank() || permissions.isNotEmpty() ||
            subscribers.hasChanged

    internal fun save() = Saved(
        name.text.toString(),
        description.text.toString(),
        kind,
        hasSharedHistory,
        folderId,
        isAnnounced,
        topicsPolicy,
        permissions,
        subscribers.save(),
    )

    override fun kinds(realm: RealmState) = realm.creatableChannels

    /** The kind you chose, or the usual one if you didn't or may not create such a channel anymore. */
    override fun kind(realm: RealmState): ChannelKind = kinds(realm).let { kinds -> kind?.takeIf { it in kinds } ?: kinds.firstOrNull() }
        ?: ChannelKind.PUBLIC

    override fun chooseKind(kind: ChannelKind, realm: RealmState) {
        this.kind = kind
    }

    override fun sharesHistory(realm: RealmState) = hasSharedHistory

    override fun shareHistory(isShared: Boolean, realm: RealmState) {
        hasSharedHistory = isShared
    }

    override fun folderId(realm: RealmState) = folderId

    override fun chooseFolder(id: Int?, realm: RealmState) {
        folderId = id
    }

    override fun topicsPolicy(realm: RealmState) = topicsPolicy

    override fun chooseTopicsPolicy(policy: TopicsPolicy, realm: RealmState) {
        topicsPolicy = policy
    }

    override fun canChooseTopicsPolicy(realm: RealmState) = realm.canSetTopicsPolicy

    override fun setting(permission: ChannelPermission, realm: RealmState): GroupSetting =
        permissions[permission] ?: default(permission, realm)

    private fun default(permission: ChannelPermission, realm: RealmState) =
        permission.default?.let(realm::settingOf) ?: GroupSetting(userIds = setOf(selfUserId))

    override fun choose(permission: ChannelPermission, setting: GroupSetting, realm: RealmState) {
        permissions = if (setting == default(permission, realm)) permissions - permission else permissions + (permission to setting)
    }

    override fun canChoose(permission: ChannelPermission, realm: RealmState) = when (permission) {
        ChannelPermission.DELETE_ANY, ChannelPermission.DELETE_OWN -> realm.canSetDeletePolicy
        else -> true
    }

    /** Only those that you may choose. */
    override fun offered(realm: RealmState): Set<ChannelPermission> =
        ChannelPermission.entries.filterTo(LinkedHashSet()) { canChoose(it, realm) && means(it, realm) }

    override fun countChanged(realm: RealmState): Int = offered(realm).let { offered -> permissions.keys.count { it in offered } } +
        (if (topicsPolicy != TopicsPolicy.INHERIT && realm.canSetTopicsPolicy) 1 else 0)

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

@ActivityRetainedScoped
class NewChannelForms @Inject constructor(@ActivityRetainedSavedState saved: SavedStateHandle) :
    AccountForms<NewChannelForm, NewChannelForm.Saved>(
        saved,
        "new channels",
        NewChannelForm.Saved.serializer(),
        make = { userId, _, form -> NewChannelForm(userId, form) },
        save = NewChannelForm::save,
    )
