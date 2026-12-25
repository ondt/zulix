package dev.ondt.zulix.ui.person

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.ui.LinkTarget
import dev.ondt.zulix.ui.components.SheetSteps
import dev.ondt.zulix.ui.content.ContentEnvironment
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Shows the card of someone, opened from a message or another place of the conversation. */
typealias PersonCards = @Composable (userId: Int, conversation: Conversation?, onDismiss: () -> Unit) -> Unit

val LocalPersonCards = compositionLocalOf<PersonCards> { { _, _, _ -> } }

/** The same for the people of a user group. */
typealias GroupSheets = @Composable (groupId: Int, conversation: Conversation?, onDismiss: () -> Unit) -> Unit

val LocalGroupSheets = compositionLocalOf<GroupSheets> { { _, _, _ -> } }

@Serializable
private class OpenedPerson(val userId: Int, val conversation: Conversation?)

@Serializable
private class OpenedGroup(val groupId: Int, val conversation: Conversation?)

private val OpenedPersonSaver = Saver<OpenedPerson?, String>({ person -> person?.let(Json::encodeToString) }, Json::decodeFromString)
private val OpenedGroupSaver = Saver<OpenedGroup?, String>({ group -> group?.let(Json::encodeToString) }, Json::decodeFromString)

/**
 * The [content] of one of a sheet's [steps], in which people open their card and groups their people as the next step,
 * whether they're in a list, a message or a link. What leads to a screen closes all of the sheet first, so that it isn't there again when you come back.
 * Other apps, such as the browser, open over it. [outside] is where the sheet was opened.
 */
@Composable
internal fun SheetPeople(steps: SheetSteps, outside: ContentEnvironment, content: @Composable () -> Unit) {
    var opened by rememberSaveable(stateSaver = OpenedPersonSaver) { mutableStateOf(null) }
    var openedGroup by rememberSaveable(stateSaver = OpenedGroupSaver) { mutableStateOf(null) }
    val here = LocalContentEnvironment.current
    val environment = remember(here, outside, steps) {
        here.copy(
            onOpenPerson = { userId, conversation -> opened = OpenedPerson(userId, conversation) },
            onOpenGroup = { groupId, conversation -> openedGroup = OpenedGroup(groupId, conversation) },
            onOpenLink = { link ->
                when (val target = outside.targetOf(link)) {
                    is LinkTarget.Person -> opened = OpenedPerson(target.userId, conversation = null)
                    LinkTarget.Screen -> steps.close { outside.onOpenLink(link) }
                    LinkTarget.Other -> outside.onOpenLink(link)
                }
            },
            onOpenImage = { steps.close { outside.onOpenImage(it) } },
            onOpenInGallery = { steps.close { outside.onOpenInGallery(it) } },
            onOpenVideo = outside.onOpenVideo,
            onPlayVideo = { steps.close { outside.onPlayVideo(it) } },
        )
    }
    CompositionLocalProvider(LocalContentEnvironment provides environment) {
        content()
        opened?.let { LocalPersonCards.current(it.userId, it.conversation) { opened = null } }
        openedGroup?.let { LocalGroupSheets.current(it.groupId, it.conversation) { openedGroup = null } }
    }
}
