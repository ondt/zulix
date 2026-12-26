package dev.ondt.zulix.ui.bots

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.BotType
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.WebhookFormat
import dev.ondt.zulix.core.model.isBotShortName
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.creatableBots
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.ChoiceGroup
import dev.ondt.zulix.ui.components.FormField
import dev.ondt.zulix.ui.components.FormPage
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupChoice
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.JoinedFields
import dev.ondt.zulix.ui.components.MainButton
import dev.ondt.zulix.ui.components.ServerContentView
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.avatarShape
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.settings.PictureCropper
import dev.ondt.zulix.ui.settings.rememberPicturePicker

/** The limits of the server (UserProfile.MAX_NAME_LENGTH, Django's URLValidator). */
private const val MAX_NAME = 100
private const val MAX_URL = 2083

/** Creates a bot, or changes the one with [botId]. */
@Composable
fun BotFormScreen(
    botId: Int?,
    onClose: () -> Unit,
    viewModel: BotFormViewModel = hiltViewModel<BotFormViewModel, BotFormViewModel.Factory> { it.create(botId) },
) {
    LaunchedEffect(viewModel.saving.isDone) { if (viewModel.saving.isDone) onClose() }
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val bot = if (botId == null) null else realm.users[botId] ?: return
    BotForm(bot, realm, viewModel, onClose)
}

@Composable
private fun BotForm(bot: User?, realm: RealmState, viewModel: BotFormViewModel, onClose: () -> Unit) {
    val saving = viewModel.saving
    val isBusy = saving.isRunning || saving.isDone
    val types = realm.creatableBots
    var chosenType by rememberSaveable { mutableStateOf(types.firstOrNull() ?: BotType.INCOMING_WEBHOOK) }
    val type = if (bot == null) chosenType else bot.botType
    val emailEnd = realm.botRules.emailEnd
    val oldShortName = remember(bot?.email, emailEnd) { bot?.email?.removeSuffix(emailEnd)?.substringBefore('@').orEmpty() }
    val name = rememberTextFieldState(bot?.name.orEmpty())
    val shortName = rememberTextFieldState(oldShortName)
    val url = rememberTextFieldState()
    var format by rememberSaveable { mutableStateOf(WebhookFormat.ZULIP) }
    val hasWebhook = type == BotType.OUTGOING_WEBHOOK
    var isWebhookKnown by rememberSaveable { mutableStateOf(bot == null) }
    val entries = BotEntries(
        name.text.trim().toString(),
        shortName.text.trim().toString(),
        url.text.trim().toString().takeIf { hasWebhook && isWebhookKnown },
        format.takeIf { hasWebhook && isWebhookKnown },
    )
    val hasShortName = isBotShortName(entries.shortName) || (bot != null && entries.shortName == oldShortName)
    val isComplete = entries.name.isNotEmpty() && hasShortName && (entries.url == null || isWebAddress(entries.url))
    var cropped by rememberSaveable { mutableStateOf<String?>(null) }
    FormPage(
        title = stringResource(if (bot == null) R.string.bot_add_title else R.string.bot_edit_title),
        action = stringResource(if (bot == null) R.string.bot_add_action else R.string.save),
        canConfirm = isComplete && !isBusy,
        isBusy = isBusy,
        error = saving.error?.let { AnnotatedString(errorMessage(it)) },
        onConfirm = {
            when {
                bot == null -> viewModel.create(chosenType, entries)
                else -> viewModel.save(bot, oldShortName, entries)
            }
        },
        onClose = onClose,
    ) {
        if (bot == null && types.size > 1) TypeChoice(types, chosenType, isEnabled = !isBusy) { chosenType = it }
        NameFields(name, shortName, entries, oldShortName.takeIf { bot != null }, emailEnd, hasMore = hasWebhook, isEnabled = !isBusy)
        PictureRow(bot, viewModel, isEnabled = !isBusy) { cropped = it }
        if (hasWebhook) {
            if (isWebhookKnown) {
                WebhookFields(url, format, isEnabled = !isBusy) { format = it }
            } else {
                val failure = stringResource(R.string.bot_webhook_failed)
                ServerContentView(viewModel.webhook, Modifier.fillMaxWidth(), failure, isCompact = true) {
                    LaunchedEffect(it) {
                        url.setTextAndPlaceCursorAtEnd(it.url)
                        format = WebhookFormat.of(it.format)
                        isWebhookKnown = true
                    }
                }
            }
        }
    }
    cropped?.let {
        PictureCropper(it.toUri(), stringResource(R.string.bot_crop_done), { cropped = null }) { picture ->
            viewModel.choosePicture(picture)
            cropped = null
        }
    }
}

private fun isWebAddress(text: String) = listOf("https://", "http://").any { text.startsWith(it) && text.length > it.length }

@Composable
private fun TypeChoice(types: List<BotType>, chosen: BotType, isEnabled: Boolean, onChoose: (BotType) -> Unit) = Column {
    GroupHeading(stringResource(R.string.bot_type))
    Group(Modifier.selectableGroup()) {
        for (type in types) {
            val summary = when (type) {
                BotType.GENERIC -> R.string.bot_type_generic_summary
                BotType.INCOMING_WEBHOOK -> R.string.bot_type_incoming_summary
                BotType.OUTGOING_WEBHOOK -> R.string.bot_type_outgoing_summary
                BotType.EMBEDDED -> continue
            }
            GroupChoice(stringResource(typeName(type)), type == chosen, { onChoose(type) }, stringResource(summary), isEnabled = isEnabled)
        }
    }
}

/** [oldShortName] is the bot's own, if it has one already. */
@Composable
private fun NameFields(
    name: TextFieldState,
    shortName: TextFieldState,
    entries: BotEntries,
    oldShortName: String?,
    emailEnd: String,
    hasMore: Boolean,
    isEnabled: Boolean,
) = JoinedFields(
    { shape ->
        FormField(
            name,
            stringResource(R.string.bot_name),
            Modifier.fillMaxWidth(),
            enabled = isEnabled,
            inputTransformation = InputTransformation.maxLength(MAX_NAME),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Words, imeAction = ImeAction.Next),
            shape = shape,
        )
    },
    { shape ->
        val typed = entries.shortName
        val isWrong = typed.isNotEmpty() && typed != oldShortName && !isBotShortName(typed)
        FormField(
            shortName,
            stringResource(R.string.bot_short_name),
            Modifier.fillMaxWidth(),
            enabled = isEnabled,
            supportingText = {
                val address = typed + emailEnd
                Text(
                    when {
                        isWrong -> stringResource(R.string.bot_short_name_problem)
                        oldShortName != null && typed != oldShortName -> stringResource(R.string.bot_email_changes, address)
                        else -> address
                    },
                )
            },
            isError = isWrong,
            inputTransformation = InputTransformation.maxLength(MAX_NAME),
            keyboardOptions = KeyboardOptions(
                KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                KeyboardType.Email,
                if (hasMore) ImeAction.Next else ImeAction.Done,
            ),
            shape = shape,
        )
    },
    modifier = Modifier.padding(horizontal = GroupMargin),
)

@Composable
private fun PictureRow(bot: User?, viewModel: BotFormViewModel, isEnabled: Boolean, onChosen: (String) -> Unit) = Group {
    val choose = rememberPicturePicker { onChosen(it.toString()) }
    val new = viewModel.picture
    GroupRow(
        lead = {
            when {
                new != null -> Image(remember(new) { new.asImageBitmap() }, null, Modifier.size(PictureSize).clip(avatarShape(PictureSize)))
                bot != null -> Avatar(bot.avatarUrl?.let { absoluteUrl(it) }, PictureSize)
                else -> Box(Modifier.size(PictureSize), Alignment.Center) { AppIcon(R.drawable.ic_bot, size = 32.dp) }
            }
        },
        below = {
            Column {
                Text(
                    stringResource(
                        when {
                            new != null -> R.string.bot_picture_new
                            bot != null -> R.string.bot_picture_now
                            else -> R.string.bot_picture_made
                        },
                    ),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MainButton(stringResource(R.string.profile_picture_choose), choose, enabled = isEnabled)
                    if (new != null) TextAction(stringResource(R.string.bot_picture_undo), viewModel::forgetPicture, enabled = isEnabled)
                }
            }
        },
    ) { Text(stringResource(R.string.bot_picture)) }
}

private val PictureSize = 80.dp

@Composable
private fun WebhookFields(url: TextFieldState, format: WebhookFormat, isEnabled: Boolean, onFormat: (WebhookFormat) -> Unit) = Column {
    GroupHeading(stringResource(R.string.bot_webhook_heading))
    val typed = url.text.trim()
    val isWrong = typed.isNotEmpty() && !isWebAddress(typed.toString()) && listOf("https://", "http://").none { it.startsWith(typed) }
    FormField(
        url,
        stringResource(R.string.bot_webhook_url),
        Modifier.fillMaxWidth().padding(horizontal = GroupMargin),
        enabled = isEnabled,
        supportingText = if (isWrong) ({ Text(stringResource(R.string.bot_webhook_url_problem)) }) else null,
        isError = isWrong,
        inputTransformation = InputTransformation.maxLength(MAX_URL),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
    )
    GroupHeading(stringResource(R.string.bot_webhook_format))
    ChoiceGroup(
        listOf(
            WebhookFormat.ZULIP to stringResource(R.string.bot_webhook_zulip),
            WebhookFormat.SLACK to stringResource(R.string.bot_webhook_slack),
        ),
        format,
        { if (isEnabled) onFormat(it) },
        Modifier.padding(horizontal = GroupMargin),
    )
}
