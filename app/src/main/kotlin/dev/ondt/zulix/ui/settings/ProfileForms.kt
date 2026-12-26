package dev.ondt.zulix.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.ProfileField
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.userIds
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppDatePicker
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.ConfirmDialog
import dev.ondt.zulix.ui.components.FormField
import dev.ondt.zulix.ui.components.NoMatches
import dev.ondt.zulix.ui.components.NoSidePadding
import dev.ondt.zulix.ui.components.PickField
import dev.ondt.zulix.ui.components.PlainChoice
import dev.ondt.zulix.ui.components.PlainPick
import dev.ondt.zulix.ui.components.PlainRow
import dev.ondt.zulix.ui.components.RequestButton
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.SheetButtons
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.ShowMarked
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.rememberEnterMark
import dev.ondt.zulix.ui.components.rememberFilteredListState
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberSheetCloser
import dev.ondt.zulix.ui.compose.folded
import dev.ondt.zulix.ui.newconversation.Choice
import dev.ondt.zulix.ui.newconversation.filterWords
import dev.ondt.zulix.ui.newconversation.matching
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** The server's limits (UserProfile.MAX_NAME_LENGTH, check_short_string, check_long_string and the web app's for links). */
private const val MAX_NAME = 100
private const val MAX_SHORT = 50
private const val MAX_LONG = 500
private const val MAX_LINK = 2048

@Composable
internal fun NameDialog(name: String, viewModel: EditProfileViewModel, onDismiss: () -> Unit) = TextDialog(
    title = stringResource(R.string.profile_name),
    start = name,
    hint = stringResource(R.string.profile_name),
    maxLength = MAX_NAME,
    viewModel,
    onDismiss,
    keyboard = KeyboardOptions(KeyboardCapitalization.Words, imeAction = ImeAction.Done),
    problem = { if (it.isEmpty()) stringResource(R.string.profile_name_empty) else null },
    onSave = viewModel::setName,
)

/** Asks for one line, or several for a [isLong] text. An empty one clears it, unless there's a [problem] with it. */
@Composable
private fun TextDialog(
    title: String,
    start: String,
    hint: String,
    maxLength: Int,
    viewModel: EditProfileViewModel,
    onDismiss: () -> Unit,
    keyboard: KeyboardOptions,
    isLong: Boolean = false,
    problem: @Composable (String) -> String? = { null },
    onSave: (String) -> Unit,
) {
    val field = rememberTextFieldState(start)
    val focus = remember { FocusRequester() }
    val written = field.text.trim().toString()
    val wrong = problem(written)
    val saving = viewModel.saving
    fun save() {
        if (wrong != null) return
        if (written == start) onDismiss() else onSave(written)
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    ConfirmDialog(title, stringResource(R.string.save), ::save, onDismiss, isBusy = saving.isRunning) {
        FormField(
            field,
            hint,
            Modifier.fillMaxWidth().focusRequester(focus),
            enabled = !saving.isRunning,
            supportingText = wrong?.let { { Text(it) } },
            isError = wrong != null,
            inputTransformation = InputTransformation.maxLength(maxLength),
            keyboardOptions = keyboard,
            onKeyboardAction = if (isLong) null else ({ save() }),
            lineLimits = if (isLong) TextFieldLineLimits.MultiLine(minHeightInLines = 3) else TextFieldLineLimits.SingleLine,
        )
        saving.error?.let { RequestError(errorMessage(it)) }
    }
}

/** Fills in [field], which has [value] now, or clears it. */
@Composable
internal fun ProfileFieldForm(
    field: ProfileField,
    value: String,
    realm: RealmState,
    viewModel: EditProfileViewModel,
    onDismiss: () -> Unit,
) {
    val save = { new: String -> viewModel.setField(field, new) }
    when (field.type) {
        ProfileField.DROPDOWN -> DropdownDialog(field, value, viewModel, onDismiss)

        ProfileField.DATE -> DateForm(field, value, viewModel, onDismiss)

        ProfileField.USER -> PeopleSheet(field, userIds(value), realm, viewModel, onDismiss)

        else -> {
            val isLong = field.type == ProfileField.PARAGRAPH
            val isLink = field.type == ProfileField.URL
            TextDialog(
                field.name,
                value,
                field.hint.ifEmpty { field.name },
                when {
                    isLong -> MAX_LONG
                    isLink -> MAX_LINK
                    else -> MAX_SHORT
                },
                viewModel,
                onDismiss,
                keyboard = when {
                    isLong -> KeyboardOptions(KeyboardCapitalization.Sentences)

                    isLink -> KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done)

                    field.type == ProfileField.EXTERNAL_ACCOUNT ->
                        KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done)

                    else -> KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done)
                },
                isLong = isLong,
                problem = {
                    val isBad = isLink && it.isNotEmpty() && !it.startsWith("https://") && !it.startsWith("http://")
                    if (isBad) stringResource(R.string.profile_field_link) else null
                },
                onSave = save,
            )
        }
    }
}

@Composable
private fun DropdownDialog(field: ProfileField, value: String, viewModel: EditProfileViewModel, onDismiss: () -> Unit) {
    var chosen by rememberSaveable { mutableStateOf(value) }
    val saving = viewModel.saving
    ConfirmDialog(
        field.name,
        stringResource(R.string.save),
        { if (chosen == value) onDismiss() else viewModel.setField(field, chosen) },
        onDismiss,
        isBusy = saving.isRunning,
    ) {
        if (field.hint.isNotEmpty()) Text(field.hint)
        Column(Modifier.selectableGroup()) {
            PlainChoice(stringResource(R.string.profile_field_nothing), chosen.isEmpty(), { chosen = "" }, contentPadding = NoSidePadding)
            for ((key, text) in field.choices) {
                PlainChoice(text, chosen == key, { chosen = key }, contentPadding = NoSidePadding)
            }
        }
        saving.error?.let { RequestError(errorMessage(it)) }
    }
}

/** A birthday can be long ago. */
private val AnyDay = LocalDate.of(1900, 1, 1)..LocalDate.of(2100, 12, 31)

/** The calendar, or first a question whether to change or clear a date that's filled in. */
@Composable
private fun DateForm(field: ProfileField, value: String, viewModel: EditProfileViewModel, onDismiss: () -> Unit) {
    val date = remember(value) { dateOf(value) }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    var isPicking by rememberSaveable { mutableStateOf(date == null) }
    val saving = viewModel.saving
    if (isPicking) {
        AppDatePicker(
            field.name,
            date,
            AnyDay,
            stringResource(R.string.save),
            onPick = {
                picked = it.toString()
                isPicking = false
                viewModel.setField(field, it.toString())
            },
            onDismiss,
        )
        return
    }
    // Also while a new date is being saved, and to say that it wasn't.
    ConfirmDialog(
        field.name,
        stringResource(R.string.profile_date_change),
        { isPicking = true },
        onDismiss,
        isBusy = saving.isRunning,
    ) {
        Text((picked ?: value).let { shown -> dateOf(shown)?.let { Times.recentDate(it, withYear = true) } ?: shown })
        if (date != null) {
            PlainRow(
                stringResource(R.string.profile_field_clear),
                { viewModel.setField(field, null) },
                icon = R.drawable.ic_symbol_delete,
                isEnabled = !saving.isRunning,
            )
        }
        saving.error?.let { RequestError(errorMessage(it)) }
    }
}

/** Any number of people, but no bots, as in the web app. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PeopleSheet(field: ProfileField, now: List<Int>, realm: RealmState, viewModel: EditProfileViewModel, onDismiss: () -> Unit) {
    var chosen by rememberSaveable { mutableStateOf(now.filter { it in realm.users }) }
    val saving = viewModel.saving
    AppBottomSheet(onDismiss, rememberFullSheetState(), title = field.name) {
        val filter = rememberTextFieldState()
        val query = filter.text.toString()
        val people = remember(realm.users) {
            // Those chosen before are at the top, and stay there.
            val first = now.toSet()
            realm.users.values.filter { (it.isActive && !it.isBot && !it.isInaccessible) || it.id in first }
                .sortedWith(compareBy<User> { it.id !in first }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
                .map { Choice(it, it.name.folded()) }
        }
        val shown = remember(people, query) { people.matching(filterWords(query)).map { it.value } }
        val mark = rememberEnterMark(query)
        val list = rememberFilteredListState(query)
        val toggle = { user: User -> if (!saving.isRunning) chosen = if (user.id in chosen) chosen - user.id else chosen + user.id }
        ShowMarked(mark, list)
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f)) {
            SheetTitle(field.name)
            if (field.hint.isNotEmpty()) Text(field.hint, Modifier.padding(horizontal = SheetMargin).padding(bottom = 12.dp))
            PickField(
                filter,
                stringResource(R.string.muted_people_filter),
                shown,
                mark,
                toggle,
                Modifier.padding(horizontal = SheetMargin).padding(bottom = 8.dp),
            )
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), list) {
                items(shown, key = { it.id }) { user ->
                    PlainPick(
                        user.name,
                        user.id in chosen,
                        { toggle(user) },
                        isOneOfMany = true,
                        takesEnter = user === shown.getOrNull(mark.index),
                    ) { Avatar(user.avatarUrl?.let { absoluteUrl(it) }, 32.dp) }
                }
                if (shown.isEmpty()) item { NoMatches() }
            }
            saving.error?.let { RequestError(errorMessage(it), Modifier.padding(horizontal = SheetMargin, vertical = 8.dp)) }
            SheetButtons {
                RequestButton(
                    stringResource(R.string.save),
                    saving.isRunning,
                    { if (chosen == now) onDismiss() else viewModel.setPeople(field, chosen) },
                )
            }
        }
    }
}

/** The zones the web app lists: places, not the old names of countries nor fixed offsets. */
private val ZONES: List<String> by lazy {
    ZoneId.getAvailableZoneIds().filter { '/' in it && !it.startsWith("Etc/") && !it.startsWith("SystemV/") }.plus("UTC").sorted()
}

private fun offsetOf(zone: String, now: Instant): String? = try {
    val offset = ZoneId.of(zone).rules.getOffset(now)
    if (offset == ZoneOffset.UTC) "UTC" else "UTC$offset"
} catch (_: DateTimeException) {
    null
}

/** "Europe/Berlin (UTC+01:00)". */
internal fun zoneName(zone: String): String {
    val name = zone.replace('_', ' ')
    return offsetOf(zone, Instant.now())?.takeIf { it != zone }?.let { "$name ($it)" } ?: name
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimeZoneSheet(zone: String, onDismiss: () -> Unit, onPick: (String) -> Unit) =
    AppBottomSheet(onDismiss, rememberFullSheetState(), title = stringResource(R.string.profile_time_zone)) {
        val close = rememberSheetCloser()
        val filter = rememberTextFieldState()
        val query = filter.text.toString()
        // The one that's set may be an old name, such as Etc/GMT.
        val zones = remember { if (zone.isEmpty() || zone in ZONES) ZONES else (ZONES + zone).sorted() }
        val choices = remember { zones.map { Choice(it, zoneName(it).folded()) } }
        val shown = remember(query) { choices.matching(filterWords(query)).map { it.value } }
        val mark = rememberEnterMark(query)
        val list = rememberFilteredListState(query)
        ShowMarked(mark, list)
        LaunchedEffect(Unit) { zones.indexOf(zone).takeIf { it > 0 }?.let { list.scrollToItem(it - 1) } }
        val pick = { picked: String ->
            close { if (picked != zone) onPick(picked) }
        }
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f)) {
            PickField(
                filter,
                stringResource(R.string.profile_time_zone_filter),
                shown,
                mark,
                pick,
                Modifier.padding(horizontal = SheetMargin).padding(bottom = 8.dp),
            )
            LazyColumn(Modifier.fillMaxSize().selectableGroup(), list) {
                items(shown, key = { it }) { choice ->
                    PlainPick(
                        choice.replace('_', ' '),
                        choice == zone,
                        { pick(choice) },
                        isOneOfMany = false,
                        takesEnter = choice == shown.getOrNull(mark.index),
                        summary = remember(choice) { offsetOf(choice, Instant.now()) },
                    )
                }
                if (shown.isEmpty()) item { NoMatches() }
            }
        }
    }
