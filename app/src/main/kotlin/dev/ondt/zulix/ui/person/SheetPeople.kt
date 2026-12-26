package dev.ondt.zulix.ui.person

import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import dev.ondt.zulix.ui.LinkTarget
import dev.ondt.zulix.ui.components.SheetSteps
import dev.ondt.zulix.ui.components.rememberStepReturn
import dev.ondt.zulix.ui.content.ContentEnvironment
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import kotlinx.serialization.json.Json

private val HeldSaver = Saver<HasSheet?, String>({ held -> held?.let { Json.encodeToString<HasSheet>(it) } }, Json::decodeFromString)

/**
 * The [content] of one of a sheet's [steps], in which whatever [HasSheet] opens that as the next step, whether it's in a list,
 * a message or a link. After what was held, the field that was in use has its cursor and the keyboard again. What leads to a
 * screen closes all of the sheet first, so that it isn't there again when you come back.
 * Other apps, such as the browser, open over it. [outside] is where the sheet was opened.
 */
@Composable
internal fun SheetPeople(steps: SheetSteps, outside: ContentEnvironment, content: @Composable (Modifier) -> Unit) {
    var opened by rememberSaveable(stateSaver = HeldSaver) { mutableStateOf(null) }
    var returnsToField by remember { mutableStateOf(false) }
    val fields = remember { FocusRequester() }
    val here = LocalContentEnvironment.current
    val environment = remember(here, outside, steps) {
        here.copy(
            onOpenPerson = { userId, conversation -> opened = HasSheet.Person(userId, conversation) },
            onOpenGroup = { groupId, conversation -> opened = HasSheet.Group(groupId, conversation) },
            onOpenHeld = { held, hadKeyboard ->
                returnsToField = hadKeyboard && fields.saveFocusedChild()
                opened = held
            },
            onOpenLink = { link ->
                when (val target = outside.targetOf(link)) {
                    is LinkTarget.Person -> opened = HasSheet.Person(target.userId)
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
        content(Modifier.focusRequester(fields).focusGroup())
        opened?.let { LocalOwnSheets.current(it) { opened = null } }
    }
    if (returnsToField && opened == null) {
        val awaitReturn = rememberStepReturn()
        LaunchedEffect(Unit) {
            awaitReturn()
            fields.restoreFocusedChild()
            returnsToField = false
        }
    }
}
