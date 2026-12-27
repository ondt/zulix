package dev.ondt.zulix.ui.channelform

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.ChannelPermission
import dev.ondt.zulix.core.model.GroupSetting
import dev.ondt.zulix.core.model.TopicsPolicy
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.ChoiceMenu
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.settings.ListPage
import dev.ondt.zulix.ui.whocan.WhoCanPage
import dev.ondt.zulix.ui.whocan.WhoCanRow
import dev.ondt.zulix.ui.whocan.WhoElseCanPage

// The pages with who may do what in a channel: the new one, or the one with the ID they get.

/** You can't see it anymore, or it was deleted. */
private fun isGone(channelId: Int?, realm: RealmState) = channelId != null && realm.channel(channelId) == null

/** What's rarely changed. */
@Composable
fun ChannelPermissionsScreen(
    channelId: Int?,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    viewModel: ChannelFormViewModel = channelFormViewModel(channelId),
) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    if (isGone(channelId, realm)) return LaunchedEffect(Unit) { onBack() }
    val form = viewModel.form
    val offered = form.offered(realm)
    ListPage(stringResource(R.string.new_channel_permissions), onBack, isOfForm = true) {
        for (section in Section.entries) {
            val permissions = section.permissions.filter { it in offered }
            val hasPolicy = section == Section.TOPICS && (channelId != null || form.canChooseTopicsPolicy(realm))
            if (permissions.isEmpty() && !hasPolicy) continue
            item(key = section, contentType = "heading") { GroupHeading(stringResource(section.title)) }
            item(key = section to "rows", contentType = "rows") {
                Group {
                    permissions.forEachIndexed { index, permission ->
                        PermissionRow(permission, form, realm) { onNavigate(Screen.ChannelWhoCan(permission, channelId)) }
                        if (index == 0 && hasPolicy) TopicsPolicyRow(form, realm)
                    }
                }
            }
        }
    }
}

private enum class Section(@param:StringRes val title: Int, vararg val permissions: ChannelPermission) {
    TOPICS(R.string.new_channel_topics, ChannelPermission.START_TOPICS, ChannelPermission.RESOLVE_TOPICS),
    MESSAGES(
        R.string.new_channel_messages,
        ChannelPermission.POST,
        ChannelPermission.MOVE_WITHIN,
        ChannelPermission.MOVE_OUT,
        ChannelPermission.DELETE_ANY,
        ChannelPermission.DELETE_OWN,
    ),
    SUBSCRIBERS(
        R.string.new_channel_subscribers,
        ChannelPermission.SUBSCRIBE,
        ChannelPermission.ADD_SUBSCRIBERS,
        ChannelPermission.REMOVE_SUBSCRIBERS,
    ),
    CHANNEL(R.string.new_channel_administration, ChannelPermission.ADMINISTER),
}

@get:StringRes
internal val ChannelPermission.title
    get() = when (this) {
        ChannelPermission.START_TOPICS -> R.string.who_can_start_topics
        ChannelPermission.POST -> R.string.channel_who_can_post
        ChannelPermission.MOVE_WITHIN -> R.string.who_can_move_within
        ChannelPermission.MOVE_OUT -> R.string.who_can_move_out
        ChannelPermission.RESOLVE_TOPICS -> R.string.who_can_resolve
        ChannelPermission.DELETE_ANY -> R.string.who_can_delete_any
        ChannelPermission.DELETE_OWN -> R.string.who_can_delete_own
        ChannelPermission.SUBSCRIBE -> R.string.who_can_subscribe
        ChannelPermission.ADD_SUBSCRIBERS -> R.string.who_can_add_subscribers
        ChannelPermission.REMOVE_SUBSCRIBERS -> R.string.who_can_remove_subscribers
        ChannelPermission.ADMINISTER -> R.string.who_can_administer
    }

@Composable
private fun PermissionRow(permission: ChannelPermission, form: ChannelForm, realm: RealmState, onOpen: () -> Unit) {
    // Who can't see the older topics may start one that exists.
    val isFixed = permission == ChannelPermission.START_TOPICS && form.isHistoryProtected(realm) && form.canChoose(permission, realm)
    WhoCanRow(
        stringResource(permission.title),
        form.setting(permission, realm),
        permission.allowsGuests,
        realm,
        onOpen,
        fixedText = if (isFixed) stringResource(R.string.who_can_start_topics_fixed) else null,
    )
}

@Composable
private fun TopicsPolicyRow(form: ChannelForm, realm: RealmState) {
    val policy = form.topicsPolicy(realm)
    if (!form.canChooseTopicsPolicy(realm)) {
        return GroupRow(stringResource(R.string.new_channel_no_topic), summary = policyName(policy, realm))
    }
    var isOpen by remember { mutableStateOf(false) }
    val options = TopicsPolicy.entries.map { it to policyName(it, realm) }
    GroupRow(
        stringResource(R.string.new_channel_no_topic),
        summary = policyName(policy, realm),
        onClick = { isOpen = true },
        end = {
            Box {
                AppIcon(R.drawable.ic_symbol_arrow_drop_down)
                ChoiceMenu(isOpen, { isOpen = false }, options, policy) { form.chooseTopicsPolicy(it, realm) }
            }
        },
    )
}

@Composable
private fun policyName(policy: TopicsPolicy, realm: RealmState): String = when (policy) {
    TopicsPolicy.INHERIT -> stringResource(
        if (realm.messageRules.topicsPolicy == TopicsPolicy.DISABLE_EMPTY) {
            R.string.new_channel_no_topic_usual_not
        } else {
            R.string.new_channel_no_topic_usual
        },
    )

    TopicsPolicy.ALLOW_EMPTY -> stringResource(R.string.new_channel_no_topic_allowed)

    TopicsPolicy.DISABLE_EMPTY -> stringResource(R.string.new_channel_no_topic_not)

    TopicsPolicy.ONLY_EMPTY -> stringResource(R.string.new_channel_no_topic_only, realm.emptyTopicName)
}

/** Chooses who has [permission], or only shows it. */
@Composable
fun ChannelWhoCanScreen(
    permission: ChannelPermission,
    channelId: Int?,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    viewModel: ChannelFormViewModel = channelFormViewModel(channelId),
) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    if (isGone(channelId, realm)) return LaunchedEffect(Unit) { onBack() }
    val change = { setting: GroupSetting -> viewModel.form.choose(permission, setting, realm) }
    WhoCanPage(
        stringResource(permission.title),
        viewModel.form.setting(permission, realm),
        permission.allowsGuests,
        realm,
        change.takeIf { viewModel.form.canChoose(permission, realm) },
        onAdd = { onNavigate(Screen.ChannelWhoElseCan(permission, channelId)) },
        onBack,
        note = permission.note?.let { note ->
            {
                val others = ChannelPermission.ADD_SUBSCRIBERS
                val text = stringResource(note)
                // The page it names, unless you may not choose that.
                if (permission == ChannelPermission.SUBSCRIBE && others in viewModel.form.offered(realm)) {
                    GroupNote(text, stringResource(others.title)) { onNavigate(Screen.ChannelWhoCan(others, channelId)) }
                } else {
                    GroupNote(text)
                }
            }
        },
    )
}

/** Who else may do it whatever is chosen (stream_data.ts, message_delete.ts), as "Nobody" alone would be wrong. */
@get:StringRes
private val ChannelPermission.note
    get() = when (this) {
        ChannelPermission.START_TOPICS, ChannelPermission.POST -> null

        ChannelPermission.MOVE_WITHIN, ChannelPermission.MOVE_OUT, ChannelPermission.ADD_SUBSCRIBERS -> R.string.who_can_note_both

        ChannelPermission.RESOLVE_TOPICS, ChannelPermission.DELETE_ANY, ChannelPermission.DELETE_OWN ->
            R.string.who_can_note_organization

        ChannelPermission.REMOVE_SUBSCRIBERS -> R.string.who_can_note_administrators

        ChannelPermission.SUBSCRIBE -> R.string.who_can_note_subscribe

        ChannelPermission.ADMINISTER -> R.string.who_can_administer_note
    }

/** Adds someone to those who have [permission]. */
@Composable
fun ChannelWhoElseCanScreen(
    permission: ChannelPermission,
    channelId: Int?,
    onBack: () -> Unit,
    viewModel: ChannelFormViewModel = channelFormViewModel(channelId),
) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    if (isGone(channelId, realm)) return LaunchedEffect(Unit) { onBack() }
    val choices by viewModel.choices.collectAsStateWithLifecycle()
    WhoElseCanPage(
        viewModel.form.setting(permission, realm),
        permission.allowsGuests,
        realm,
        choices?.people,
        { viewModel.form.choose(permission, it, realm) },
        onBack,
    )
}
