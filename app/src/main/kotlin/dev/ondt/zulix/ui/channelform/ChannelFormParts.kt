package dev.ondt.zulix.ui.channelform

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.then
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.ChannelKind
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.channel.ChannelSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.FormField
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupChoice
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupMenu
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.GroupSwitch
import dev.ondt.zulix.ui.components.JoinedFields
import dev.ondt.zulix.ui.components.OneParagraph
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.channelSymbol
import dev.ondt.zulix.ui.components.rememberLengthLimit
import dev.ondt.zulix.ui.components.rowDetailsColor
import dev.ondt.zulix.ui.home.ChannelTaps

// What the first pages of the form for a new channel and of the settings of one that exists share.

/** What's wrong with the name, with the channel that has it, if you know that one. */
internal class NameProblem(val text: Int, val channel: Channel? = null)

/** What's wrong with the name in [form], if anything is. The channel with [ownId] may have it. */
@Composable
internal fun nameProblem(
    form: ChannelForm,
    realm: RealmState,
    /** It was to be saved without one, which [missing] says. */
    wasMissing: Boolean,
    /** The server says that another channel has it. */
    isRefused: Boolean,
    @StringRes missing: Int,
    ownId: Int? = null,
): NameProblem? {
    val name = form.name.text.trim().toString()
    val same = remember(name, realm.channels, realm.otherChannels) {
        if (name.isEmpty()) return@remember null
        (realm.channels.values.asSequence() + realm.otherChannels.values)
            .find { it.id != ownId && it.name.equals(name, ignoreCase = true) }
    }
    return when {
        same?.isArchived == true -> NameProblem(R.string.new_channel_name_archived, same)
        same != null -> NameProblem(R.string.new_channel_name_taken, same)
        name.isEmpty() && wasMissing -> NameProblem(missing)
        isRefused -> NameProblem(R.string.new_channel_name_taken_hidden)
        else -> null
    }
}

@Composable
internal fun NameFields(
    form: ChannelForm,
    realm: RealmState,
    problem: NameProblem?,
    focus: FocusRequester,
    isEnabled: Boolean,
    onNavigate: (Screen) -> Unit,
) {
    var shown by rememberSaveable { mutableStateOf<Int?>(null) }
    JoinedFields(
        { shape ->
            FormField(
                form.name,
                stringResource(R.string.new_channel_name),
                Modifier.fillMaxWidth().focusRequester(focus),
                enabled = isEnabled,
                supportingText = problem?.let { { ProblemText(it) { channel -> shown = channel.id } } },
                isError = problem != null,
                inputTransformation = rememberLengthLimit(realm.newChannelRules.maxNameLength),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                shape = shape,
            )
        },
        { shape ->
            FormField(
                form.description,
                stringResource(R.string.new_channel_description),
                Modifier.fillMaxWidth(),
                enabled = isEnabled,
                inputTransformation = OneParagraph.then(rememberLengthLimit(realm.newChannelRules.maxDescriptionLength)),
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 6),
                shape = shape,
            )
        },
        modifier = Modifier.padding(horizontal = GroupMargin),
        isSplitAfter = { it == 0 && problem != null },
    )
    shown?.let { ChannelSheet(it, realm, onNavigate, { shown = null }, ChannelTaps.views) }
}

/** Ends with a link to the channel that has the name, as that may be the one you want. */
@Composable
private fun ProblemText(problem: NameProblem, onShow: (Channel) -> Unit) {
    val text = stringResource(problem.text)
    val channel = problem.channel ?: return RequestError(text)
    val show = stringResource(R.string.new_channel_name_show)
    RequestError(
        buildAnnotatedString {
            append(text)
            append(' ')
            withLink(
                LinkAnnotation.Clickable("channel", TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))) {
                    onShow(channel)
                },
            ) { append(show) }
        },
    )
}

@Composable
internal fun KindChoice(form: ChannelForm, realm: RealmState, isEnabled: Boolean) = Column {
    val chosen = form.kind(realm)
    GroupHeading(stringResource(R.string.new_channel_kind))
    Group(Modifier.selectableGroup()) {
        for (kind in form.kinds(realm)) {
            val (name, text) = when (kind) {
                ChannelKind.PUBLIC -> R.string.channel_public to R.string.new_channel_public_text
                ChannelKind.PRIVATE -> R.string.channel_private to R.string.new_channel_private_text
                ChannelKind.WEB_PUBLIC -> R.string.channel_web_public to R.string.new_channel_web_public_text
            }
            GroupChoice(
                stringResource(name),
                kind == chosen,
                { form.chooseKind(kind, realm) },
                stringResource(text),
                isEnabled = isEnabled,
                icon = channelSymbol(kind == ChannelKind.PRIVATE, kind == ChannelKind.WEB_PUBLIC, isArchived = false),
            )
        }
    }
}

@Composable
internal fun HistorySwitch(form: ChannelForm, realm: RealmState, isEnabled: Boolean) = Group {
    val canChange = form.canProtectHistory(realm)
    GroupSwitch(
        stringResource(R.string.new_channel_history),
        !form.isHistoryProtected(realm),
        { form.shareHistory(it, realm) },
        // To be read, unlike the rest of a row that's off.
        below = if (canChange) null else ({ Text(stringResource(R.string.new_channel_history_fixed), color = rowDetailsColor) }),
        isEnabled = isEnabled && canChange,
        icon = R.drawable.ic_symbol_history,
    )
}

@Composable
internal fun FolderRow(form: ChannelForm, realm: RealmState, isEnabled: Boolean) {
    val folders = remember(realm.folders) { realm.folders.values.filter { !it.isArchived }.sortedBy { it.order } }
    if (folders.isEmpty()) return
    val none = stringResource(R.string.new_channel_no_folder)
    GroupMenu(
        stringResource(R.string.new_channel_folder),
        listOf(null to none) + folders.map { it.id to it.name },
        form.folderId(realm).takeIf { id -> folders.any { it.id == id } },
        { form.chooseFolder(it, realm) },
        isEnabled = isEnabled,
        icon = R.drawable.ic_symbol_folder,
    )
}

@Composable
internal fun PermissionsRow(form: ChannelForm, realm: RealmState, isEnabled: Boolean, onOpen: () -> Unit) {
    val changed = form.countChanged(realm)
    GroupRow(
        stringResource(R.string.new_channel_permissions),
        icon = R.drawable.ic_symbol_tune,
        summary = if (changed == 0) {
            stringResource(R.string.new_channel_permissions_usual)
        } else {
            pluralStringResource(R.plurals.new_channel_permissions_changed, changed, changed)
        },
        onClick = onOpen,
        isEnabled = isEnabled,
        end = { AppIcon(R.drawable.ic_symbol_chevron_right) },
    )
}
