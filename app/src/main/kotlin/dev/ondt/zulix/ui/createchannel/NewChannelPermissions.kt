package dev.ondt.zulix.ui.createchannel

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.ChannelPermission
import dev.ondt.zulix.core.model.TopicsPolicy
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canSetTopicsPolicy
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.ChoiceMenu
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.rowDetailsColor
import dev.ondt.zulix.ui.settings.ListPage
import dev.ondt.zulix.ui.whocan.WhoCanPage
import dev.ondt.zulix.ui.whocan.WhoElseCanPage
import dev.ondt.zulix.ui.whocan.whoCanText

/** The page of the form for a new channel with what's rarely changed. */
@Composable
fun NewChannelPermissionsScreen(onBack: () -> Unit, onNavigate: (Screen) -> Unit, viewModel: NewChannelViewModel = hiltViewModel()) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val form = viewModel.form
    val offered = form.offered(realm)
    ListPage(stringResource(R.string.new_channel_permissions), onBack) {
        for (section in Section.entries) {
            val permissions = section.permissions.filter { it in offered }
            val hasPolicy = section == Section.TOPICS && realm.canSetTopicsPolicy
            if (permissions.isEmpty() && !hasPolicy) continue
            item(key = section, contentType = "heading") { GroupHeading(stringResource(section.title)) }
            item(key = section to "rows", contentType = "rows") {
                Group {
                    permissions.forEachIndexed { index, permission ->
                        PermissionRow(permission, form, realm) { onNavigate(Screen.NewChannelWhoCan(permission)) }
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
private val ChannelPermission.title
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
private fun PermissionRow(permission: ChannelPermission, form: NewChannelForm, realm: RealmState, onOpen: () -> Unit) {
    // Who can't see the older topics may start one that exists.
    val isFixed = permission == ChannelPermission.START_TOPICS && form.isHistoryProtected(realm)
    val text = whoCanText(form.setting(permission, realm), permission.allowsGuests, realm)
    GroupRow(
        onClick = onOpen,
        isEnabled = !isFixed,
        below = {
            if (isFixed) {
                // To be read, unlike the rest of a row that's off.
                Text(stringResource(R.string.who_can_start_topics_fixed), color = rowDetailsColor)
            } else {
                Text(text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        },
        end = { AppIcon(R.drawable.ic_symbol_chevron_right) },
    ) { Text(stringResource(permission.title)) }
}

@Composable
private fun TopicsPolicyRow(form: NewChannelForm, realm: RealmState) {
    var isOpen by remember { mutableStateOf(false) }
    val options = TopicsPolicy.entries.map { it to policyName(it, realm) }
    GroupRow(
        stringResource(R.string.new_channel_no_topic),
        summary = policyName(form.topicsPolicy, realm),
        onClick = { isOpen = true },
        end = {
            Box {
                AppIcon(R.drawable.ic_symbol_arrow_drop_down)
                ChoiceMenu(isOpen, { isOpen = false }, options, form.topicsPolicy) { form.topicsPolicy = it }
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

/** Chooses who has [permission] in the new channel. */
@Composable
fun NewChannelWhoCanScreen(
    permission: ChannelPermission,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    viewModel: NewChannelViewModel = hiltViewModel(),
) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    WhoCanPage(
        stringResource(permission.title),
        viewModel.form.setting(permission, realm),
        permission.allowsGuests,
        realm,
        { viewModel.form.choose(permission, it, realm) },
        onAdd = { onNavigate(Screen.NewChannelWhoElseCan(permission)) },
        onBack,
        note = permission.note?.let { note ->
            {
                val others = ChannelPermission.ADD_SUBSCRIBERS
                val text = stringResource(note)
                // The page it names, unless you may not choose that.
                if (permission == ChannelPermission.SUBSCRIBE && others in viewModel.form.offered(realm)) {
                    GroupNote(text, stringResource(others.title)) { onNavigate(Screen.NewChannelWhoCan(others)) }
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
fun NewChannelWhoElseCanScreen(permission: ChannelPermission, onBack: () -> Unit, viewModel: NewChannelViewModel = hiltViewModel()) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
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
