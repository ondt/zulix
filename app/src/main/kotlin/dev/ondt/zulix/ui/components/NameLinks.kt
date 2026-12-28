package dev.ondt.zulix.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.core.content.LinkedText
import dev.ondt.zulix.core.content.TopicLink
import dev.ondt.zulix.core.content.linksIn
import dev.ondt.zulix.core.content.placedIn
import dev.ondt.zulix.core.content.resolveRealmUrl
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import dev.ondt.zulix.ui.content.HeldLink
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The [links] in a topic's name where they can be opened from the name itself: in the bars of feeds and in the topic's own top bar.
 * A tap or a long press beside them is the bar's.
 */
class NameLinks internal constructor(
    val links: List<TopicLink>,
    /** Shared by the bar and the name in it. */
    val areas: TapAreas,
    internal val onOpen: (String) -> Unit,
    internal val onHold: (url: String, text: String) -> Unit,
)

/** Null where names have no links. */
val LocalNameLinks = compositionLocalOf<NameLinks?> { null }

/** A topic's newest saved message, which has what the server made links of in the topic's name. Null without one. */
val LocalNewestInTopic = staticCompositionLocalOf<(Conversation.Topic) -> Message?> { { null } }

/** For [LocalNewestInTopic]. */
@Composable
fun rememberNewestInTopic(session: ZulipSession): (Conversation.Topic) -> Message? {
    val newest = session.store.newest.collectAsStateWithLifecycle()
    return remember(newest) { { newest.value?.get(it) } }
}

/**
 * The links in the [topic]'s name, the same wherever it's shown: a message on the screen may be older than the newest one and have
 * others, so it isn't asked. Until a message is saved, they're worked out here.
 *
 * So they are if the newest one is from a system bot, such as the note that a topic was marked as resolved. What the server reads
 * from its database (message_cache.py ids_to_dict) has its links by the linkifiers of the sender's organization. For those bots
 * that's another one, without any.
 */
@Composable
fun rememberTopicLinks(topic: Conversation.Topic, realm: RealmState): List<LinkedText> {
    val newestIn = LocalNewestInTopic.current
    val current by rememberUpdatedState(realm)
    // Only what shows a topic whose links change is composed again.
    val saved by remember(topic, newestIn) {
        derivedStateOf { newestIn(topic)?.takeUnless { current.users[it.senderId]?.isSystemBot == true }?.topicLinks }
    }
    // By the name's text, as topics are equal in whichever case, and linkifiers aren't.
    return saved ?: remember(topic.topic, realm.linkifiers) { realm.linkifiers.linksIn(topic.topic) }
}

/** Whether names have links at all, as chosen in the settings. A topic's sheet has a row for each either way. */
val LocalHasNameLinks = compositionLocalOf { false }

/** Null if the [conversation]'s name has none, or while [LocalHasNameLinks] is off. */
@Composable
fun rememberNameLinks(conversation: Conversation, realm: RealmState): NameLinks? {
    if (!LocalHasNameLinks.current) return null
    if (conversation !is Conversation.Topic) return null
    val topic = conversation.topic
    val found = rememberTopicLinks(conversation, realm)
    val links = remember(topic, found) { found.placedIn(topic) }
    if (links.isEmpty()) return null
    val environment = LocalContentEnvironment.current
    val haptics = LocalHapticFeedback.current
    return remember(links, environment, haptics) {
        NameLinks(links, TapAreas(), environment.onOpenLink) { url, text ->
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            environment.onHold(HeldLink(resolveRealmUrl(environment.realmUrl, url), text))
        }
    }
}

/** The name with [links] in their color, which [PathText] underlines and opens. */
@Composable
fun AnnotatedString.withLinks(links: NameLinks?): AnnotatedString {
    if (links == null) return this
    val color = SpanStyle(ZulixTheme.colors.link)
    return remember(this, links, color) {
        buildAnnotatedString {
            append(this@withLinks)
            for (link in links.links) {
                addStyle(color, link.start, link.end)
                addStringAnnotation(NAME_LINK, link.url, link.start, link.end)
            }
        }
    }
}

internal const val NAME_LINK = "name link"

/** What [LocalHasNameLinks] says, kept on this phone. */
@Singleton
class NameLinksChoice @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.TOPIC_LINKS]

    val isOn: StateFlow<Boolean> = store.state { it[IS_ON] ?: false }

    fun set(isOn: Boolean) = store.change { it[IS_ON] = isOn }

    private companion object {
        val IS_ON = booleanPreferencesKey("is_on")
    }
}

@HiltViewModel
class NameLinksViewModel @Inject constructor(private val choice: NameLinksChoice) : ViewModel() {
    val isOn: StateFlow<Boolean> = choice.isOn

    fun set(isOn: Boolean) = choice.set(isOn)
}
