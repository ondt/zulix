package dev.ondt.zulix.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.core.content.TopicLink
import dev.ondt.zulix.core.content.linksIn
import dev.ondt.zulix.core.content.resolveRealmUrl
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.RealmState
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

/** Whether names have links at all, as chosen in the settings. A topic's sheet has a row for each either way. */
val LocalHasNameLinks = compositionLocalOf { false }

/** Null if the [conversation]'s name has none, or while [LocalHasNameLinks] is off. */
@Composable
fun rememberNameLinks(conversation: Conversation, realm: RealmState): NameLinks? {
    if (!LocalHasNameLinks.current) return null
    val topic = (conversation as? Conversation.Topic)?.topic ?: return null
    val links = remember(topic, realm.linkifiers) { realm.linkifiers.linksIn(topic) }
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
