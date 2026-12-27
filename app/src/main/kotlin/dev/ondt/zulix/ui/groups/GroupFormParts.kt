package dev.ondt.zulix.ui.groups

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.FormField
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.JoinedFields
import dev.ondt.zulix.ui.components.OneParagraph
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.rememberLengthLimit
import dev.ondt.zulix.ui.content.LocalContentEnvironment

// What the first pages of the form for a new group and of the settings of one that exists share.

/** What's wrong with the name, with the group that has it, if one does. */
internal class NameProblem(val text: String, val group: UserGroup? = null)

/** What's wrong with the name in [form], if anything is, by the server's rules (user_groups.py). The group with [ownId] may have it. */
@Composable
internal fun nameProblem(form: GroupForm, realm: RealmState, wasMissing: Boolean, ownId: Int? = null): NameProblem? {
    val name = form.name.text.trim().toString()
    val same = remember(name, realm.userGroups) {
        realm.userGroups.values.find { it.id != ownId && it.name.equals(name, ignoreCase = true) }
    }
    val prefix = FORBIDDEN_PREFIXES.find(name::startsWith)
    return when {
        same?.isDeactivated == true -> NameProblem(stringResource(R.string.group_name_taken_deactivated), same)
        same != null -> NameProblem(stringResource(R.string.group_name_taken), same)
        prefix != null -> NameProblem(stringResource(R.string.group_name_prefix, prefix))
        name.isEmpty() && wasMissing -> NameProblem(stringResource(R.string.group_name_missing))
        else -> null
    }
}

/** Mentions would take a name with these for something else. */
private val FORBIDDEN_PREFIXES = listOf("@", "role:", "user:", "stream:", "channel:")

/** In Unicode code points. */
private const val MAX_NAME_LENGTH = 100

@Composable
internal fun NameFields(form: GroupForm, problem: NameProblem?, focus: FocusRequester, isEnabled: Boolean) = JoinedFields(
    { shape ->
        FormField(
            form.name,
            stringResource(R.string.group_name),
            Modifier.fillMaxWidth().focusRequester(focus),
            enabled = isEnabled,
            supportingText = problem?.let { { ProblemText(it) } },
            isError = problem != null,
            inputTransformation = rememberLengthLimit(MAX_NAME_LENGTH),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            shape = shape,
        )
    },
    { shape ->
        FormField(
            form.description,
            stringResource(R.string.group_description),
            Modifier.fillMaxWidth(),
            enabled = isEnabled,
            inputTransformation = OneParagraph,
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 6),
            shape = shape,
        )
    },
    modifier = Modifier.padding(horizontal = GroupMargin),
    isSplitAfter = { it == 0 && problem != null },
)

/** Ends with a link to the group that has the name, as that may be the one you want. */
@Composable
private fun ProblemText(problem: NameProblem) {
    val group = problem.group ?: return RequestError(problem.text)
    val open = LocalContentEnvironment.current.onOpenGroup
    val show = stringResource(R.string.group_name_show)
    RequestError(
        buildAnnotatedString {
            append(problem.text)
            append(' ')
            withLink(
                LinkAnnotation.Clickable("group", TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))) {
                    open(group.id, null)
                },
            ) { append(show) }
        },
    )
}

@Composable
internal fun MembersRow(text: String, isEnabled: Boolean, onOpen: () -> Unit) = GroupRow(
    stringResource(R.string.group_members_title),
    icon = R.drawable.ic_symbol_group,
    summary = text,
    onClick = onOpen,
    isEnabled = isEnabled,
    end = { AppIcon(R.drawable.ic_symbol_chevron_right) },
)

@Composable
internal fun PermissionsRow(form: GroupForm, realm: RealmState, isEnabled: Boolean, onOpen: () -> Unit) {
    val changed = form.countChanged(realm)
    GroupRow(
        stringResource(R.string.group_permissions),
        icon = R.drawable.ic_symbol_tune,
        summary = if (changed == 0) {
            stringResource(R.string.group_permissions_usual)
        } else {
            pluralStringResource(R.plurals.new_channel_permissions_changed, changed, changed)
        },
        onClick = onOpen,
        isEnabled = isEnabled,
        end = { AppIcon(R.drawable.ic_symbol_chevron_right) },
    )
}
