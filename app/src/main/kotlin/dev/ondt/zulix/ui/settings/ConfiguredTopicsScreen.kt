package dev.ondt.zulix.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.channel.description
import dev.ondt.zulix.ui.components.ChoiceGroup
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.Mark
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.home.ConversationPath
import dev.ondt.zulix.ui.home.ConversationSheet
import dev.ondt.zulix.ui.home.HeldConversation
import dev.ondt.zulix.ui.home.NothingFiltered
import dev.ondt.zulix.ui.home.hasWords
import dev.ondt.zulix.ui.home.menuLabel
import dev.ondt.zulix.ui.home.rememberHeld
import dev.ondt.zulix.ui.home.symbol

private enum class TopicKind(@StringRes val label: Int, val visibility: TopicVisibility?) {
    ALL(R.string.topics_all, null),
    FOLLOWED(R.string.recent_followed, TopicVisibility.FOLLOWED),
    MUTED(R.string.muted, TopicVisibility.MUTED),
    UNMUTED(R.string.topics_unmuted, TopicVisibility.UNMUTED),
}

/** Every topic you follow, muted or unmuted, by channel and then name. A topic's sheet changes it. */
private fun RealmState.configuredTopics(): List<Conversation.Topic> =
    topicVisibility.keys.filter { channel(it.channelId) != null }.sortedWith(
        compareBy<Conversation.Topic, String>(String.CASE_INSENSITIVE_ORDER) { channel(it.channelId)?.name.orEmpty() }.thenBy {
            it.channelId
        }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { topicName(it.topic) },
    )

@Composable
fun ConfiguredTopicsScreen(onBack: () -> Unit, onNavigate: (Screen) -> Unit, viewModel: AccountSettingsViewModel = hiltViewModel()) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    ConfiguredTopicsContent(realm, onBack, onNavigate)
}

@Composable
fun ConfiguredTopicsContent(
    realm: RealmState?,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    filter: TextFieldState = rememberTextFieldState(),
) {
    var kind by rememberSaveable { mutableStateOf(TopicKind.ALL) }
    var held by rememberHeld()
    val all = remember(realm?.topicVisibility, realm?.channels, realm?.otherChannels) { realm?.configuredTopics().orEmpty() }
    val query = filter.text.trim().toString()
    val shown = remember(all, kind, query) {
        all.filter { topic ->
            (kind.visibility == null || realm?.visibility(topic) == kind.visibility) &&
                (query.isEmpty() || "${realm?.channel(topic.channelId)?.name} ${realm?.topicName(topic.topic)}".hasWords(query))
        }
    }
    ListPage(stringResource(R.string.configured_topics), onBack, filter) {
        if (realm == null) {
            item(key = "connecting") { GroupNote(stringResource(R.string.settings_connecting)) }
            return@ListPage
        }
        if (all.isEmpty()) {
            item(key = "none") { NothingFiltered(stringResource(R.string.configured_topics_none)) }
            return@ListPage
        }
        item(key = "filter") { ListFilterField(filter, stringResource(R.string.configured_topics_filter)) }
        item(key = "kinds") {
            Box(Modifier.padding(start = GroupMargin, end = GroupMargin, bottom = GroupMargin)) {
                ChoiceGroup(TopicKind.entries.map { it to stringResource(it.label) }, kind, { kind = it })
            }
        }
        groupItems(
            shown,
            key = { "${it.channelId} ${it.topic}" },
            contentType = { "topic" },
            modifier = { Modifier.animateItem() },
        ) { topic, shapes ->
            val open = { held = HeldConversation(topic, messageId = null) }
            val visibility = realm.visibility(topic)
            GroupRow(onClick = open, onLongClick = open, onLongClickLabel = stringResource(topic.menuLabel), shapes = shapes) {
                ConversationPath(topic, realm, maxLines = 3) {
                    if (visibility != TopicVisibility.INHERIT) Mark(visibility.symbol, visibility.description)
                }
            }
        }
        if (shown.isEmpty()) item(key = "nothing") { NothingFiltered(stringResource(R.string.configured_topics_no_match)) }
    }
    val open = held
    if (open != null && realm != null) ConversationSheet(open, realm, onNavigate, { held = null })
}
