package dev.ondt.zulix.ui.compose

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.ScrollIndicatorState
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.compose.ADDRESS
import dev.ondt.zulix.core.compose.link
import dev.ondt.zulix.core.compose.linkHere
import dev.ondt.zulix.core.compose.unlink
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.ConfirmDialog
import dev.ondt.zulix.ui.components.FormField
import dev.ondt.zulix.ui.components.JoinedFields
import dev.ondt.zulix.ui.components.TextAction

/** Whether the window has no room for more than a line or two above the keyboard, as on a phone on its side. */
@Composable
internal fun isShortWindow(): Boolean = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } < 480.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExpandedTopBar(
    title: @Composable () -> Unit,
    onCollapse: () -> Unit,
    isPreviewing: Boolean,
    /** Shows the preview, or the text again. */
    onPreview: (() -> Unit)?,
) = TopAppBar(
    title = title,
    // It's at the top of the screen, whatever bars the feed is below.
    modifier = Modifier.padding(WindowInsets.statusBars.asPaddingValues()),
    windowInsets = WindowInsets(0),
    navigationIcon = { AppIconButton(R.drawable.ic_symbol_close_fullscreen, stringResource(R.string.compose_collapse), onCollapse) },
    actions = {
        Crossfade(isPreviewing, animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(), label = "preview") {
            AppIconButton(
                if (it) R.drawable.ic_symbol_edit else R.drawable.ic_symbol_visibility,
                stringResource(if (it) R.string.action_edit_short else R.string.tool_preview),
                { onPreview?.invoke() },
                enabled = onPreview != null,
            )
        }
    },
)

/** Writes a link in place of what's selected, or changes the one that's there. */
@Composable
internal fun LinkForm(text: TextFieldState, onDone: () -> Unit) {
    val writing = remember { text.writing }
    val link = remember { writing.linkHere() }
    // A file can't be a link's text.
    val selected = writing.selected.filter { it !in FILE_CHARACTERS }.trim()
    val isAddress = ADDRESS.matches(selected)
    val description = rememberTextFieldState(link?.description ?: if (isAddress) "" else selected)
    val address = rememberTextFieldState(link?.url ?: if (isAddress) selected else "https://")
    val url = address.text.trim().toString()
    val isWritten = url.isNotEmpty() && url != "https://"
    val focus = remember { FocusRequester() }
    fun add() {
        if (!isWritten) return
        text.write(writing.link(description.text.toString(), url, link))
        onDone()
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    ConfirmDialog(
        stringResource(R.string.tool_link),
        stringResource(if (link == null) R.string.link_add else R.string.save),
        ::add,
        onDone,
    ) {
        // What's still missing first.
        val hasText = remember { description.text.isNotEmpty() }
        JoinedFields(
            { shape ->
                FormField(
                    description,
                    stringResource(R.string.link_text),
                    Modifier.fillMaxWidth().then(if (hasText) Modifier else Modifier.focusRequester(focus)),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    shape = shape,
                )
            },
            { shape ->
                FormField(
                    address,
                    stringResource(R.string.link_address),
                    Modifier.fillMaxWidth().then(if (hasText) Modifier.focusRequester(focus) else Modifier),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    onKeyboardAction = { add() },
                    shape = shape,
                )
            },
        )
        if (link != null) {
            TextAction(stringResource(R.string.link_remove), {
                text.write(writing.unlink(link))
                onDone()
            })
        }
    }
}

/** A bar at the end that says there's more, as long as there is. Android's own fades away. */
internal fun Modifier.scrollBar(state: ScrollIndicatorState?, color: Color) = if (state == null) {
    this
} else {
    drawWithContent {
        drawContent()
        val all = state.contentSize
        val seen = state.viewportSize
        if (all <= seen || all == Int.MAX_VALUE || seen <= 0) return@drawWithContent
        val width = 3.dp.toPx()
        val length = maxOf(size.height * seen / all, 24.dp.toPx())
        val top = (size.height - length) * state.scrollOffset / (all - seen)
        drawRoundRect(color, Offset(size.width - width - 2.dp.toPx(), top), Size(width, length), CornerRadius(width / 2))
    }
}
