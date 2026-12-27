package dev.ondt.zulix.ui.channelsettings

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.SavedStateHandle
import dagger.hilt.android.lifecycle.ActivityRetainedSavedState
import dagger.hilt.android.scopes.ActivityRetainedScoped
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.ChannelChange
import dev.ondt.zulix.core.model.ChannelKind
import dev.ondt.zulix.core.model.ChannelPermission
import dev.ondt.zulix.core.model.GroupSetting
import dev.ondt.zulix.core.model.TopicsPolicy
import dev.ondt.zulix.core.model.accessKind
import dev.ondt.zulix.core.model.get
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.accessKinds
import dev.ondt.zulix.core.session.canAdminister
import dev.ondt.zulix.core.session.canChoose
import dev.ondt.zulix.core.session.canRead
import dev.ondt.zulix.core.session.canSetTopicsPolicy
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.ui.channelform.ChannelForm
import dev.ondt.zulix.ui.channelform.isHistoryProtected
import dev.ondt.zulix.ui.channelform.means
import dev.ondt.zulix.ui.components.AccountForms
import dev.ondt.zulix.ui.whocan.simplified
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.serialization.Serializable
import javax.inject.Inject

/**
 * What you changed about a channel but haven't saved, on all pages of its settings. The rest is as the channel has it, so it follows
 * whatever others change meanwhile. A field that you haven't typed in follows too.
 *
 * What's typed stays in the app: never put it in a log.
 */
@Stable
class ChannelSettingsForm internal constructor(private val channelId: Int, saved: Saved?) : ChannelForm {
    /** A text field, with what the channel had when that was last put in it. */
    @Serializable
    class SavedField(val text: String, val from: String)

    @Serializable
    class Folder(val id: Int?)

    @Serializable
    class Saved(
        val name: SavedField?,
        val description: SavedField?,
        val kind: ChannelKind?,
        val hasSharedHistory: Boolean?,
        val folder: Folder?,
        val topicsPolicy: TopicsPolicy?,
        val permissions: Map<ChannelPermission, GroupSetting>,
    )

    private class Field(saved: SavedField?) {
        val state = TextFieldState(saved?.text.orEmpty())
        var from by mutableStateOf(saved?.from)
        val isChanged get() = from != null && state.text.toString() != from

        fun follow(value: String) {
            if (isChanged || value == from) return
            from = value
            state.setTextAndPlaceCursorAtEnd(value)
        }

        fun save() = from?.let { SavedField(state.text.toString(), it) }
    }

    private val nameField = Field(saved?.name)
    private val descriptionField = Field(saved?.description)
    override val name get() = nameField.state
    override val description get() = descriptionField.state

    // Null, and not in the map, as long as you haven't changed it.
    private var kind by mutableStateOf(saved?.kind)
    private var hasSharedHistory by mutableStateOf(saved?.hasSharedHistory)
    private var folder by mutableStateOf(saved?.folder)
    private var topicsPolicy by mutableStateOf(saved?.topicsPolicy)
    private var permissions by mutableStateOf(saved?.permissions.orEmpty())

    internal fun save() = Saved(nameField.save(), descriptionField.save(), kind, hasSharedHistory, folder, topicsPolicy, permissions)

    /** Puts what the channel has into the fields. */
    internal fun follow(channel: Channel) = Snapshot.withMutableSnapshot {
        nameField.follow(channel.name)
        descriptionField.follow(channel.description)
    }

    internal suspend fun follow(states: Flow<RealmState?>) =
        states.mapNotNull { it?.channel(channelId) }.distinctUntilChanged().collect(::follow)

    private fun RealmState.channel() = channel(channelId)

    override fun kinds(realm: RealmState) = realm.channel()?.let(realm::accessKinds).orEmpty()

    override fun kind(realm: RealmState) = kind?.takeIf { it in kinds(realm) } ?: realm.channel()?.accessKind ?: ChannelKind.PUBLIC

    override fun chooseKind(kind: ChannelKind, realm: RealmState) {
        this.kind = kind.takeIf { it != realm.channel()?.accessKind }
    }

    override fun sharesHistory(realm: RealmState) = hasSharedHistory ?: (realm.channel()?.historyPublicToSubscribers != false)

    override fun shareHistory(isShared: Boolean, realm: RealmState) {
        hasSharedHistory = isShared.takeIf { it != realm.channel()?.historyPublicToSubscribers }
    }

    override fun folderId(realm: RealmState) = folder.let { if (it == null) realm.channel()?.folderId else it.id }

    override fun chooseFolder(id: Int?, realm: RealmState) {
        folder = Folder(id).takeIf { id != realm.channel()?.folderId }
    }

    override fun topicsPolicy(realm: RealmState) = topicsPolicy ?: realm.channel()?.topicsPolicy ?: TopicsPolicy.INHERIT

    override fun chooseTopicsPolicy(policy: TopicsPolicy, realm: RealmState) {
        topicsPolicy = policy.takeIf { it != realm.channel()?.topicsPolicy }
    }

    override fun canChooseTopicsPolicy(realm: RealmState) = realm.canSetTopicsPolicy && realm.channel()?.let(realm::canAdminister) == true

    override fun setting(permission: ChannelPermission, realm: RealmState): GroupSetting =
        permissions[permission] ?: realm.channel()?.rules?.get(permission) ?: GroupSetting.NOBODY

    override fun choose(permission: ChannelPermission, setting: GroupSetting, realm: RealmState) {
        val now = realm.channel()?.rules?.get(permission)
        permissions = if (setting == now) permissions - permission else permissions + (permission to setting)
    }

    override fun canChoose(permission: ChannelPermission, realm: RealmState) =
        realm.channel()?.let { realm.canChoose(permission, it) } == true

    override fun offered(realm: RealmState): Set<ChannelPermission> =
        ChannelPermission.entries.filterTo(LinkedHashSet()) { means(it, realm) }

    override fun countChanged(realm: RealmState): Int = changes(realm).let { it.permissions.size + (if (it.topicsPolicy == null) 0 else 1) }

    /** What's left to save, after whatever others changed. What you may no longer change isn't in it. */
    internal fun changes(realm: RealmState): ChannelChange {
        val channel = realm.channel()?.takeIf(realm::canAdminister) ?: return ChannelChange()
        val kind = kind(realm)
        val sharesHistory = kind != ChannelKind.PRIVATE || !isHistoryProtected(realm)
        val hasNewKind = kind != channel.accessKind
        val text = name.text.trim().toString()
        val settings = permissions.filterKeys { canChoose(it, realm) && means(it, realm) }
            .mapValues { (permission, setting) -> setting.simplified(permission.allowsGuests, realm) }
            .filter { (permission, setting) -> setting != channel.rules[permission] }
        return ChannelChange(
            name = text.takeIf { nameField.isChanged && it != channel.name },
            description = description.text.trim().toString().takeIf { descriptionField.isChanged && it != channel.description },
            kind = kind.takeIf { hasNewKind },
            hasSharedHistory = sharesHistory.takeIf {
                hasNewKind || (it != channel.historyPublicToSubscribers && realm.canRead(channel))
            },
            folder = folder?.takeIf { it.id != channel.folderId && (it.id == null || realm.folders[it.id]?.isArchived == false) }
                ?.let { ChannelChange.Folder(it.id) },
            topicsPolicy = topicsPolicy?.takeIf { it != channel.topicsPolicy && canChooseTopicsPolicy(realm) },
            permissions = settings.mapValues { (permission, setting) -> ChannelChange.Setting(channel.rules[permission], setting) },
        )
    }
}

@ActivityRetainedScoped
class ChannelSettingsForms @Inject constructor(@ActivityRetainedSavedState saved: SavedStateHandle) :
    AccountForms<ChannelSettingsForm, ChannelSettingsForm.Saved>(
        saved,
        "channel settings",
        ChannelSettingsForm.Saved.serializer(),
        make = { _, kind, form -> ChannelSettingsForm(kind.toInt(), form) },
        save = ChannelSettingsForm::save,
    ) {
    fun of(account: Account, channelId: Int) = of(account, "$channelId")
}
