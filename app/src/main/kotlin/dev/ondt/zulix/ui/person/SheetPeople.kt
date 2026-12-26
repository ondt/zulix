package dev.ondt.zulix.ui.person

import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import dev.ondt.zulix.ui.LinkTarget
import dev.ondt.zulix.ui.LocalScreenChanges
import dev.ondt.zulix.ui.components.SheetSteps
import dev.ondt.zulix.ui.components.rememberStepReturn
import dev.ondt.zulix.ui.content.ContentEnvironment
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import kotlinx.serialization.json.Json

/** The field in use in one of a sheet's steps, if it has [returnsFocus]. */
private class FieldInUse {
    var focus: FocusRequester? = null
}

private val LocalFieldInUse = compositionLocalOf<FieldInUse?> { null }

/** For a field in a list. [SheetPeople] finds the others by itself, but focus is only saved for a group's own fields, not for a list's in it. */
@Composable
internal fun Modifier.returnsFocus(): Modifier {
    val inUse = LocalFieldInUse.current ?: return this
    val focus = remember { FocusRequester() }
    return onFocusChanged {
        if (it.isFocused) {
            inUse.focus = focus
        } else if (inUse.focus === focus) {
            inUse.focus = null
        }
    }.focusRequester(focus)
}

private val HeldSaver = Saver<HasSheet?, String>({ held -> held?.let { Json.encodeToString<HasSheet>(it) } }, Json::decodeFromString)

/**
 * The [content] of one of a sheet's [steps], in which whatever [HasSheet] opens that as the next step, whether it's in a list,
 * a message or a link. After what was held, the field that was in use has its cursor and the keyboard again. What leads to a
 * screen closes all of the sheet as that comes in, so that it isn't there again when you come back.
 * Other apps, such as the browser, open over it. [outside] is where the sheet was opened.
 */
@Composable
internal fun SheetPeople(steps: SheetSteps, outside: ContentEnvironment, content: @Composable (Modifier) -> Unit) {
    var opened by rememberSaveable(stateSaver = HeldSaver) { mutableStateOf(null) }
    val fields = remember { FocusRequester() }
    val inUse = remember { FieldInUse() }
    var returnTo by remember { mutableStateOf<(() -> Unit)?>(null) }
    val here = LocalContentEnvironment.current
    val changes = LocalScreenChanges.current
    val environment = remember(here, outside, steps, changes) {
        here.copy(
            onOpenPerson = { userId, conversation -> opened = HasSheet.Person(userId, conversation) },
            onOpenGroup = { groupId, conversation -> opened = HasSheet.Group(groupId, conversation) },
            onOpenHeld = { held, hadKeyboard ->
                val field = inUse.focus
                returnTo = when {
                    !hadKeyboard -> null
                    field != null -> ({ field.requestFocus() })
                    fields.saveFocusedChild() -> ({ fields.restoreFocusedChild() })
                    else -> null
                }
                opened = held
            },
            onOpenLink = { link ->
                when (val target = outside.targetOf(link)) {
                    is LinkTarget.Person -> opened = HasSheet.Person(target.userId)
                    LinkTarget.Screen -> steps.leaveTo(changes) { outside.onOpenLink(link) }
                    LinkTarget.Sheet -> steps.close { outside.onOpenLink(link) }
                    LinkTarget.Other -> outside.onOpenLink(link)
                }
            },
            onOpenImage = { steps.leaveTo(changes) { outside.onOpenImage(it) } },
            onOpenInGallery = { steps.leaveTo(changes) { outside.onOpenInGallery(it) } },
            onOpenVideo = outside.onOpenVideo,
            onPlayVideo = { steps.leaveTo(changes) { outside.onPlayVideo(it) } },
        )
    }
    CompositionLocalProvider(LocalContentEnvironment provides environment, LocalFieldInUse provides inUse) {
        content(Modifier.focusRequester(fields).focusGroup())
        opened?.let { LocalOwnSheets.current(it) { opened = null } }
    }
    val giveBack = returnTo
    if (giveBack != null && opened == null) {
        val awaitReturn = rememberStepReturn()
        LaunchedEffect(Unit) {
            awaitReturn()
            giveBack()
            returnTo = null
        }
    }
}
