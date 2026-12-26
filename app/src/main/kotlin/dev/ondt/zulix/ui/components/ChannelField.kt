package dev.ondt.zulix.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.session.shownVisibility
import dev.ondt.zulix.ui.LocalBuiltInParts
import dev.ondt.zulix.ui.compose.folded
import dev.ondt.zulix.ui.newconversation.Choice
import dev.ondt.zulix.ui.newconversation.PickerRow
import dev.ondt.zulix.ui.newconversation.filterWords
import dev.ondt.zulix.ui.newconversation.matching
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.opensHeld
import dev.ondt.zulix.ui.rememberSlices
import dev.ondt.zulix.ui.sliced

/** A form's field for a [channel], for [onOpen] to show the [ChannelPicker]. A long name is cut, and holding it opens the channel's sheet. */
@Composable
fun ChannelField(
    label: String,
    channel: Channel?,
    isEnabled: Boolean,
    onOpen: () -> Unit,
    shape: Shape = TextFieldDefaults.roundedShape,
    problem: String? = null,
) {
    val name = channel?.name ?: stringResource(R.string.move_channel_choose)
    val state = channel?.shownVisibility?.let { stringResource(it.description) }
    Box {
        // The look only: it's one button, which lies over it.
        FormField(
            rememberTextFieldState(),
            label,
            Modifier.fillMaxWidth().focusProperties { canFocus = false }.clearAndSetSemantics {},
            enabled = isEnabled,
            readOnly = true,
            keepsLabelSmall = true,
            // As its text, a name too long for the field would be scrolled and not cut.
            placeholder = { if (channel == null) Text(name) else FieldName(channel, isEnabled) },
            trailingIcon = { AppIcon(R.drawable.ic_symbol_arrow_drop_down) },
            supportingText = problem?.let { { Text(it, color = MaterialTheme.colorScheme.error) } },
            shape = shape,
        )
        Box(
            Modifier.matchParentSize().clip(shape).opensHeld(channel?.let { HasSheet.InChannel(it.id) })
                .clickable(isEnabled, role = Role.DropdownList, onClick = onOpen)
                .semantics { contentDescription = listOfNotNull(label, name, state, problem).joinToString() },
        )
    }
}

@Composable
private fun FieldName(channel: Channel, isEnabled: Boolean) = Row(verticalAlignment = Alignment.CenterVertically) {
    NameIcon(channel)
    val color = if (isEnabled) MaterialTheme.colorScheme.onSurface else LocalContentColor.current
    CompositionLocalProvider(LocalContentColor provides color) { ChannelName(channel) }
}

/** Right in front of the name, as big and as far from it as in a [PathText]. */
@Composable
private fun NameIcon(channel: Channel) = with(LocalDensity.current) {
    // A space's width.
    Box(Modifier.height(LocalTextStyle.current.lineHeight.toDp()).padding(end = 4.sp.toDp()), Alignment.Center) {
        ChannelIcon(channel, size = 18.sp.toDp())
    }
}

/** The [channels] to choose from, and a filter for them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelPicker(channels: List<Channel>, onPick: (Channel) -> Unit, onDismiss: () -> Unit) {
    AppBottomSheet(onDismiss, rememberFullSheetState(), title = stringResource(R.string.move_channel_choose)) {
        val leave = rememberStepBack()
        val field = rememberTextFieldState()
        val query = field.text.toString()
        val choices = remember(channels) { channels.map { Choice(it, it.name.folded()) } }
        val shown = remember(choices, query) { choices.matching(filterWords(query)).map { it.value } }
        val mark = rememberEnterMark(query)
        val list = rememberFilteredListState(query)
        ShowMarked(mark, list)
        val pick = { channel: Channel ->
            onPick(channel)
            leave()
        }
        // As tall whatever the filter leaves, so that the field stays where it is.
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f)) {
            PickField(
                field,
                stringResource(R.string.move_channel_filter),
                shown,
                mark,
                pick,
                Modifier.padding(horizontal = SheetMargin).padding(bottom = 8.dp),
            )
            LazyColumn(Modifier.fillMaxSize().sliced(rememberSlices(list, LocalBuiltInParts.current)), list) {
                items(shown, key = { it.id }) { channel ->
                    PickerRow(
                        channel.name,
                        { pick(channel) },
                        HasSheet.InChannel(channel.id),
                        takesEnter = channel === shown.getOrNull(mark.index),
                        state = channel.shownVisibility,
                    ) {
                        ChannelIcon(channel, size = 20.dp)
                    }
                }
                if (shown.isEmpty()) item { NoMatches() }
            }
        }
    }
}
