package dev.ondt.zulix.ui.bots

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.BotType
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.creatableBots
import dev.ondt.zulix.data.FileDownloads
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.bots.BotsViewModel.MadeFile
import dev.ondt.zulix.ui.components.ChoiceGroup
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.NAME
import dev.ondt.zulix.ui.components.PersonName
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.TextWithNames
import dev.ondt.zulix.ui.components.UserPicture
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.personInText
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.send
import dev.ondt.zulix.ui.home.NothingFiltered
import dev.ondt.zulix.ui.person.roleName
import dev.ondt.zulix.ui.settings.ApiKeyDialog
import dev.ondt.zulix.ui.settings.DialogChoiceRow
import dev.ondt.zulix.ui.settings.FILTERED_FROM
import dev.ondt.zulix.ui.settings.ListFilterField
import dev.ondt.zulix.ui.settings.ListPage

private enum class BotOrder(@param:StringRes val label: Int) {
    NAME(R.string.bots_sort_name),
    EMAIL(R.string.bots_sort_email),
    TYPE(R.string.bots_sort_type),
    ROLE(R.string.bots_sort_role),
    OWNER(R.string.bots_sort_owner),
}

internal enum class BotQuestion { NEW_KEY, DEACTIVATE, REACTIVATE }

/** Your bots, to add and change them, and everyone's to look at. */
@Composable
fun BotsScreen(onBack: () -> Unit, onNavigate: (Screen) -> Unit, viewModel: BotsViewModel = hiltViewModel()) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    val filter = rememberTextFieldState()
    var showsAll by rememberSaveable { mutableStateOf(false) }
    var showsActive by rememberSaveable { mutableStateOf(true) }
    var order by rememberSaveable { mutableStateOf(BotOrder.NAME) }
    var openedId by rememberSaveable { mutableStateOf<Int?>(null) }
    var question by rememberSaveable { mutableStateOf<BotQuestion?>(null) }
    val openPerson = LocalContentEnvironment.current.onOpenPerson
    val query = filter.text.trim().toString()
    ListPage(stringResource(R.string.bots), onBack, filter) {
        val state = realm
        if (state == null) {
            item(key = "connecting") { GroupNote(stringResource(R.string.settings_connecting)) }
            return@ListPage
        }
        val bots = state.users.values.filter { it.isBot && (showsAll || it.botOwnerId == state.selfUserId) }
        item(key = "whose") {
            Box(Modifier.padding(start = GroupMargin, end = GroupMargin, bottom = GroupMargin)) {
                val choices = listOf(false to stringResource(R.string.bots_yours), true to stringResource(R.string.bots_all))
                ChoiceGroup(choices, showsAll, { showsAll = it })
            }
        }
        if (!showsAll) item(key = "add") { AddRow(state.creatableBots) { onNavigate(Screen.BotForm()) } }
        if (bots.size >= FILTERED_FROM || query.isNotEmpty()) {
            item(key = "filter") { ListFilterField(filter, stringResource(R.string.bots_filter)) }
        }
        if (bots.isNotEmpty()) {
            item(key = "view") {
                Group {
                    DialogChoiceRow(
                        stringResource(R.string.bots_show),
                        showsActive,
                        listOf(true, false),
                        { stringResource(if (it) R.string.bots_show_active else R.string.bots_show_deactivated) },
                        { showsActive = it },
                    )
                    DialogChoiceRow(
                        stringResource(R.string.bots_sort),
                        order,
                        BotOrder.entries,
                        { stringResource(it.label) },
                        { order = it },
                    )
                }
            }
        }
        val shown = bots.filter { it.isActive == showsActive }
        val matching = shown.filter { it.name.contains(query, ignoreCase = true) || it.email.contains(query, ignoreCase = true) }
        bots(
            matching.sortedWith(state.comparator(order)),
            state,
            showsOwners = showsAll,
            showsRoles = order == BotOrder.ROLE,
            { openPerson(it.id, null) },
        ) {
            if (it.botOwnerId == state.selfUserId) openedId = it.id else openPerson(it.id, null)
        }
        if (matching.isEmpty()) {
            item(key = "nothing") {
                val text = when {
                    shown.isNotEmpty() -> R.string.bots_no_match
                    showsAll -> if (showsActive) R.string.bots_none else R.string.bots_none_deactivated
                    else -> if (showsActive) R.string.bots_none_yours else R.string.bots_none_yours_deactivated
                }
                NothingFiltered(stringResource(text))
            }
        }
        val outgoing = bots.filter { it.isActive && it.botType == BotType.OUTGOING_WEBHOOK }
        if (!showsAll && outgoing.isNotEmpty()) item(key = "botserver") { Botserver(outgoing, viewModel) }
    }
    TellFile(viewModel)
    val state = realm ?: return
    val bot = state.users[openedId]?.takeIf { it.botOwnerId == state.selfUserId } ?: return
    val close = {
        openedId = null
        question = null
        viewModel.closeQuestion()
        viewModel.closeSheet()
    }
    BotSheet(bot, state, viewModel, onNavigate, { question = it }, close)
    val asked = question
    if (asked != null) {
        val closeQuestion = {
            question = null
            viewModel.closeQuestion()
        }
        LaunchedEffect(viewModel.asked.isDone) {
            if (viewModel.asked.isDone) if (asked == BotQuestion.NEW_KEY) closeQuestion() else close()
        }
        QuestionAbout(asked, bot, viewModel, closeQuestion)
    }
    viewModel.shownKey?.let {
        ApiKeyDialog(
            stringResource(R.string.bot_key_title, bot.name),
            it.key,
            it.file,
            stringResource(R.string.bot_key_note),
            viewModel::closeKey,
        )
    }
}

private fun RealmState.comparator(order: BotOrder): Comparator<User> {
    val byName = compareBy<User, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
    val chosen: Comparator<User> = when (order) {
        BotOrder.NAME -> return byName

        BotOrder.EMAIL -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.email }

        BotOrder.TYPE -> compareBy { it.botType }

        BotOrder.ROLE -> compareBy { it.role }

        // Those without one are at the end.
        BotOrder.OWNER -> compareBy<User> { it.botOwnerId == null }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { bot -> bot.botOwnerId?.let(::userName).orEmpty() }
    }
    return chosen.then(byName)
}

@Composable
private fun AddRow(types: List<BotType>, onAdd: () -> Unit) {
    if (types.isEmpty()) return GroupNote(stringResource(R.string.bots_add_not_allowed))
    val isLimited = types == listOf(BotType.INCOMING_WEBHOOK)
    Group {
        GroupRow(
            stringResource(R.string.bots_add),
            icon = R.drawable.ic_symbol_add,
            summary = if (isLimited) stringResource(R.string.bots_add_incoming_only) else null,
            onClick = onAdd,
        )
    }
}

/** A role other than a member's always shows. */
private fun LazyListScope.bots(
    bots: List<User>,
    realm: RealmState,
    showsOwners: Boolean,
    showsRoles: Boolean,
    onHold: (User) -> Unit,
    onOpen: (User) -> Unit,
) = groupItems(bots, key = { it.id }, contentType = { "bot" }, modifier = { Modifier.animateItem() }) { bot, shapes ->
    GroupRow(
        onClick = { onOpen(bot) },
        onLongClick = { onHold(bot) },
        onLongClickLabel = stringResource(R.string.bot_open_card),
        shapes = shapes,
        lead = { UserPicture(bot, 40.dp) },
        below = {
            Column {
                Text(bot.email)
                val type = stringResource(typeName(bot))
                val owner = bot.botOwnerId?.takeIf { showsOwners }
                // The row is the bot's, so holding it opens that.
                val names = listOfNotNull(owner?.let { personInText(it, realm).copy(held = null) })
                TextWithNames(if (owner == null) type else stringResource(R.string.bots_type_and_owner, type, NAME), names)
                if (showsRoles || bot.role != User.ROLE_MEMBER) Text(stringResource(R.string.bots_role, stringResource(roleName(bot))))
            }
        },
    ) { PersonName(bot.id, realm) }
}

/** The server doesn't say it of its own bots, which are generic ones. */
@StringRes
internal fun typeName(bot: User): Int = typeName(bot.botType ?: BotType.GENERIC)

@StringRes
internal fun typeName(type: BotType): Int = when (type) {
    BotType.GENERIC -> R.string.bot_type_generic
    BotType.INCOMING_WEBHOOK -> R.string.bot_type_incoming
    BotType.OUTGOING_WEBHOOK -> R.string.bot_type_outgoing
    BotType.EMBEDDED -> R.string.bot_type_embedded
}

@Composable
private fun Botserver(outgoing: List<User>, viewModel: BotsViewModel) = Column {
    val isBusy = viewModel.request.isRunning
    GroupHeading(stringResource(R.string.bots_server_heading))
    Group {
        if (FileDownloads.canSave) {
            GroupRow(
                stringResource(R.string.bots_server_save),
                icon = R.drawable.ic_symbol_download,
                onClick = { viewModel.makeBotserverFile(outgoing, isShared = false) },
                isEnabled = !isBusy,
            )
        }
        GroupRow(
            stringResource(R.string.bots_server_share),
            icon = R.drawable.ic_symbol_share,
            onClick = { viewModel.makeBotserverFile(outgoing, isShared = true) },
            isEnabled = !isBusy,
        )
    }
    viewModel.request.error?.let { RequestError(errorMessage(it), Modifier.padding(horizontal = 32.dp).padding(bottom = GroupMargin)) }
    GroupNote(stringResource(R.string.bots_server_note))
}

/** Says where a file was saved, or hands it to the app that's chosen. */
@Composable
private fun TellFile(viewModel: BotsViewModel) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val made = viewModel.madeFile ?: return
    val saved = (made as? MadeFile.Saved)?.let { stringResource(R.string.file_saved, it.folder) }
    LaunchedEffect(made) {
        when (made) {
            is MadeFile.Saved -> Toast.makeText(context, saved, Toast.LENGTH_LONG).show()
            is MadeFile.Shared -> made.file.send(context, made.name, lifecycle)
        }
        viewModel.onFileTold()
    }
}

@Composable
private fun QuestionAbout(question: BotQuestion, bot: User, viewModel: BotsViewModel, onDismiss: () -> Unit) {
    val asked = viewModel.asked
    val (title, action, text) = remember(question) {
        when (question) {
            BotQuestion.NEW_KEY -> Triple(R.string.bot_key_renew_title, R.string.login_key_renew_action, R.string.bot_key_renew_text)
            BotQuestion.DEACTIVATE -> Triple(R.string.bot_deactivate_title, R.string.bot_deactivate, R.string.bot_deactivate_text)
            BotQuestion.REACTIVATE -> Triple(R.string.bot_reactivate_title, R.string.bot_reactivate, R.string.bot_reactivate_text)
        }
    }
    QuestionDialog(
        when (question) {
            BotQuestion.NEW_KEY -> Question.RENEW_BOT_KEY
            BotQuestion.DEACTIVATE -> Question.DEACTIVATE_BOT
            BotQuestion.REACTIVATE -> Question.REACTIVATE_BOT
        },
        // Either the title or the text has its name.
        stringResource(title, bot.name),
        stringResource(action),
        {
            when (question) {
                BotQuestion.NEW_KEY -> viewModel.renewKey(bot)
                BotQuestion.DEACTIVATE -> viewModel.deactivate(bot)
                BotQuestion.REACTIVATE -> viewModel.reactivate(bot)
            }
        },
        onDismiss,
        isDestructive = question != BotQuestion.REACTIVATE,
        isBusy = asked.isRunning,
        hasFailed = asked.error != null,
    ) {
        Text(stringResource(text, bot.name))
        asked.error?.let { RequestError(errorMessage(it)) }
    }
}
