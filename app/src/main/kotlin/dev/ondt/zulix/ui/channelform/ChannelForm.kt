package dev.ondt.zulix.ui.channelform

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Stable
import dev.ondt.zulix.core.model.ChannelKind
import dev.ondt.zulix.core.model.ChannelPermission
import dev.ondt.zulix.core.model.GroupSetting
import dev.ondt.zulix.core.model.Role
import dev.ondt.zulix.core.model.TopicsPolicy
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.whocan.role

/** What's chosen for a channel, a new one or one that exists, on all pages that ask for it. */
@Stable
interface ChannelForm {
    val name: TextFieldState
    val description: TextFieldState

    /** Those to choose from. */
    fun kinds(realm: RealmState): List<ChannelKind>

    fun kind(realm: RealmState): ChannelKind

    fun chooseKind(kind: ChannelKind, realm: RealmState)

    /** Whether later subscribers see what was sent before, as far as [canProtectHistory] lets that be chosen. */
    fun sharesHistory(realm: RealmState): Boolean

    fun shareHistory(isShared: Boolean, realm: RealmState)

    fun folderId(realm: RealmState): Int?

    fun chooseFolder(id: Int?, realm: RealmState)

    fun topicsPolicy(realm: RealmState): TopicsPolicy

    fun chooseTopicsPolicy(policy: TopicsPolicy, realm: RealmState)

    fun canChooseTopicsPolicy(realm: RealmState): Boolean

    fun setting(permission: ChannelPermission, realm: RealmState): GroupSetting

    fun choose(permission: ChannelPermission, setting: GroupSetting, realm: RealmState)

    /** Whether you may [choose] it. */
    fun canChoose(permission: ChannelPermission, realm: RealmState): Boolean

    /** The permissions to show, of those that mean something for the channel. */
    fun offered(realm: RealmState): Set<ChannelPermission>

    /** How many of the settings on the page with the permissions were changed. */
    fun countChanged(realm: RealmState): Int
}

/**
 * Whether later subscribers may be kept from seeing older messages: only in a private channel, and only while everyone may start
 * topics, as they could take a new topic for one that exists (stream_settings_components.ts).
 */
internal fun ChannelForm.canProtectHistory(realm: RealmState) = kind(realm) == ChannelKind.PRIVATE && !limitsTopics(realm)

private fun ChannelForm.limitsTopics(realm: RealmState) = setting(ChannelPermission.START_TOPICS, realm).role(realm) != Role.EVERYONE

internal fun ChannelForm.isHistoryProtected(realm: RealmState) = !sharesHistory(realm) && canProtectHistory(realm)

/** Everyone except guests can subscribe to channels that aren't private anyway. */
internal fun ChannelForm.means(permission: ChannelPermission, realm: RealmState) =
    permission != ChannelPermission.SUBSCRIBE || kind(realm) == ChannelKind.PRIVATE
