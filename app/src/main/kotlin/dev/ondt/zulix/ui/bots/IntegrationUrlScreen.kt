package dev.ondt.zulix.ui.bots

import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Integration
import dev.ondt.zulix.core.model.IntegrationChoice
import dev.ondt.zulix.core.model.IntegrationChoice.Target
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canPostIn
import dev.ondt.zulix.core.session.canUseGeneralChat
import dev.ondt.zulix.ui.components.ChannelField
import dev.ondt.zulix.ui.components.ChannelPicker
import dev.ondt.zulix.ui.components.FormField
import dev.ondt.zulix.ui.components.FormPage
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupChoice
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupPick
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.GroupSwitch
import dev.ondt.zulix.ui.components.PickOneSheet
import dev.ondt.zulix.ui.components.ServerContentView
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.rememberTopicLimit
import dev.ondt.zulix.ui.settings.rememberSecretCopy
import kotlinx.coroutines.flow.drop
import kotlinx.serialization.json.Json

private val ChoiceSaver = Saver<IntegrationChoice?, String>({ Json.encodeToString(it) }, { Json.decodeFromString(it) })

/** In place of the key, which is never on the screen here. */
private const val DOTS = "••••••••"

/** Puts together the address at which a service sends messages through the bot with [botId], and copies it. */
@Composable
fun IntegrationUrlScreen(
    botId: Int,
    onClose: () -> Unit,
    viewModel: IntegrationUrlViewModel =
        hiltViewModel<IntegrationUrlViewModel, IntegrationUrlViewModel.Factory> { it.create(botId) },
) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    var choice by rememberSaveable(stateSaver = ChoiceSaver) { mutableStateOf(null) }
    val chosen = choice
    val services = viewModel.integrations.value
    val service = services?.find { it.name == chosen?.integration }
    CopyUrl(viewModel)
    FormPage(
        title = stringResource(R.string.bot_url),
        action = stringResource(R.string.integration_copy),
        canConfirm = service != null && chosen != null && problemWith(chosen, realm) == null,
        isBusy = viewModel.copying.isRunning,
        error = viewModel.copying.error?.let { AnnotatedString(errorMessage(it)) },
        onConfirm = { if (chosen != null && service != null) viewModel.makeUrl(chosen, service) },
        onClose = onClose,
    ) {
        val failure = stringResource(R.string.integration_failed)
        ServerContentView(viewModel.integrations, Modifier.fillMaxWidth(), failure, isCompact = true) { all ->
            Column {
                ServiceRow(all, service) { choice = IntegrationChoice(it) }
                if (service != null && chosen != null) {
                    // What was typed belongs to the service.
                    key(service.name) { Choices(chosen, service, realm) { change -> choice = choice?.let(change) } }
                    GroupHeading(stringResource(R.string.integration_url_heading))
                    val shown = remember(chosen, service) {
                        // Where a line can end, as an address has no spaces.
                        chosen.url(viewModel.realmUrl, service, "KEY").replace("api_key=KEY", "api_key=$DOTS").replace("&", "\u200B&")
                    }
                    Group { GroupRow { Text(shown, fontFamily = FontFamily.Monospace) } }
                    GroupNote(stringResource(R.string.integration_url_note))
                }
            }
        }
    }
}

/** Copies it once it's there. */
@Composable
private fun CopyUrl(viewModel: IntegrationUrlViewModel) {
    val context = LocalContext.current
    val copy = rememberSecretCopy()
    val url = viewModel.url ?: return
    LaunchedEffect(url) {
        copy(url)
        // From then on Android says it itself.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(context, R.string.copied, Toast.LENGTH_SHORT).show()
        viewModel.onCopied()
    }
}

private enum class UrlProblem { NO_CHANNEL, NO_TOPIC, NO_EVENTS }

/** Why there's no address for [choice] yet. */
private fun problemWith(choice: IntegrationChoice, realm: RealmState): UrlProblem? {
    val channel = choice.channelId?.let(realm::channel)
    return when {
        choice.target == Target.CHANNEL && channel == null -> UrlProblem.NO_CHANNEL

        choice.target == Target.CHANNEL && choice.topic == "" && !choice.mapsTopics && channel != null &&
            !realm.canUseGeneralChat(channel, hasGeneralChat = true) -> UrlProblem.NO_TOPIC

        choice.events?.isEmpty() == true -> UrlProblem.NO_EVENTS

        else -> null
    }
}

@Composable
private fun ServiceRow(all: List<Integration>, chosen: Integration?, onChoose: (String) -> Unit) {
    var isChoosing by rememberSaveable { mutableStateOf(false) }
    Group {
        GroupRow(
            stringResource(R.string.integration),
            summary = chosen?.displayName ?: stringResource(R.string.integration_choose),
            onClick = { isChoosing = true },
        )
    }
    if (!isChoosing) return
    val names = remember(all) { all.associate { it.name to it.displayName } }
    PickOneSheet(
        stringResource(R.string.integration),
        stringResource(R.string.integration_filter),
        remember(all) { all.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.displayName }).map { it.name } },
        chosen?.name,
        { names[it].orEmpty() },
        { isChoosing = false },
        onChoose,
    )
}

@Composable
private fun Choices(
    choice: IntegrationChoice,
    service: Integration,
    realm: RealmState,
    onChange: ((IntegrationChoice) -> IntegrationChoice) -> Unit,
) = Column {
    GroupHeading(stringResource(R.string.integration_target))
    Group(Modifier.selectableGroup()) {
        val choose = { target: Target ->
            // An empty topic is one there, elsewhere none is chosen at first.
            onChange { it.copy(target = target, topic = if (target == Target.MATCHING) "" else null) }
        }
        GroupChoice(stringResource(R.string.integration_direct), choice.target == Target.DIRECT, { choose(Target.DIRECT) })
        if (service.mapsChannels) {
            GroupChoice(
                stringResource(R.string.integration_matching),
                choice.target == Target.MATCHING,
                { choose(Target.MATCHING) },
                stringResource(R.string.integration_matching_summary, service.displayName),
            )
        }
        GroupChoice(stringResource(R.string.integration_channel), choice.target == Target.CHANNEL, { choose(Target.CHANNEL) })
    }
    val problem = problemWith(choice, realm)
    when (choice.target) {
        Target.DIRECT -> {}
        Target.MATCHING -> TopicField(realm, problem) { topic -> onChange { it.copy(topic = topic) } }
        Target.CHANNEL -> ChannelChoices(choice, service, realm, problem, onChange)
    }
    Options(choice, service, onChange)
    service.eventTypes?.takeIf { it.isNotEmpty() }?.let { Events(it, choice.events) { events -> onChange { it.copy(events = events) } } }
}

@Composable
private fun ChannelChoices(
    choice: IntegrationChoice,
    service: Integration,
    realm: RealmState,
    problem: UrlProblem?,
    onChange: ((IntegrationChoice) -> IntegrationChoice) -> Unit,
) {
    var isChoosing by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.padding(start = GroupMargin, end = GroupMargin, bottom = GroupMargin)) {
        ChannelField(
            stringResource(R.string.integration_channel_label),
            choice.channelId?.let(realm::channel),
            isEnabled = true,
            onOpen = { isChoosing = true },
        )
    }
    if (isChoosing) {
        val channels = remember(realm.channels) {
            realm.channels.values.filter(realm::canPostIn).sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        }
        ChannelPicker(channels, { channel -> onChange { it.copy(channelId = channel.id) } }) { isChoosing = false }
    }
    if (service.mapsTopics) {
        GroupHeading(stringResource(R.string.integration_topics))
        Group(Modifier.selectableGroup()) {
            GroupChoice(
                stringResource(R.string.integration_topics_mapped, service.displayName),
                choice.mapsTopics,
                { onChange { it.copy(mapsTopics = true, topic = null) } },
            )
            GroupChoice(
                stringResource(R.string.integration_one_topic),
                choice.topic != null,
                { onChange { it.copy(mapsTopics = false, topic = "") } },
            )
        }
    } else {
        Group {
            GroupSwitch(stringResource(R.string.integration_one_topic), choice.topic != null, { isOn ->
                onChange { it.copy(topic = if (isOn) "" else null) }
            })
        }
    }
    if (choice.topic != null) TopicField(realm, problem) { topic -> onChange { it.copy(topic = topic) } }
}

@Composable
private fun TopicField(realm: RealmState, problem: UrlProblem?, onType: (String) -> Unit) {
    val isMissing = problem == UrlProblem.NO_TOPIC
    TypedField(
        "topic",
        stringResource(R.string.integration_topic),
        KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        // Otherwise it's the general chat.
        note = if (isMissing) stringResource(R.string.integration_topic_required) else null,
        hint = realm.emptyTopicName.takeUnless { isMissing },
        limit = rememberTopicLimit(realm),
        onType = onType,
    )
}

/** Tells [onType] what's in it, trimmed. It stays filled in as long as [key] shows. */
@Composable
private fun TypedField(
    key: String,
    label: String,
    keyboard: KeyboardOptions,
    note: String? = null,
    hint: String? = null,
    start: String = "",
    limit: InputTransformation? = null,
    onType: (String) -> Unit,
) = key(key) {
    val field = rememberTextFieldState(start)
    val tell by rememberUpdatedState(onType)
    LaunchedEffect(field) { snapshotFlow { field.text.trim().toString() }.drop(1).collect { tell(it) } }
    FormField(
        field,
        label,
        Modifier.fillMaxWidth().padding(start = GroupMargin, end = GroupMargin, bottom = GroupMargin),
        placeholder = hint?.let { { Text(it) } },
        supportingText = note?.let { { Text(it) } },
        inputTransformation = limit,
        keyboardOptions = keyboard,
    )
}

/** Every service has its own. Their names come from the server. */
@Composable
private fun Options(choice: IntegrationChoice, service: Integration, onChange: ((IntegrationChoice) -> IntegrationChoice) -> Unit) {
    val options = service.otherOptions
    if (!service.hasBranches && options.isEmpty()) return
    GroupHeading(stringResource(R.string.integration_options))
    if (service.hasBranches) {
        Group {
            GroupSwitch(stringResource(R.string.integration_all_branches), choice.branches == null, { isOn ->
                onChange { it.copy(branches = if (isOn) null else FIRST_BRANCH) }
            })
        }
        if (choice.branches != null) {
            TypedField(
                "branches",
                stringResource(R.string.integration_branches),
                KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                note = stringResource(R.string.integration_branches_hint),
                start = FIRST_BRANCH,
            ) { typed -> onChange { it.copy(branches = typed) } }
        }
    }
    val switches = options.filter { it.isSwitch }
    if (switches.isNotEmpty()) {
        Group {
            for (option in switches) {
                GroupSwitch(option.label, choice.switches[option.key] ?: option.isOnAtFirst, { isOn ->
                    onChange { it.copy(switches = it.switches + (option.key to isOn)) }
                })
            }
        }
    }
    for (option in options.filter { it.isText }) {
        val keyboard = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, KeyboardType.Uri, ImeAction.Done)
        TypedField(option.key, option.label, keyboard) { typed -> onChange { it.copy(texts = it.texts + (option.key to typed)) } }
    }
}

/** What the web app suggests. */
private const val FIRST_BRANCH = "main"

@Composable
private fun Events(all: List<String>, chosen: Set<String>?, onChoose: (Set<String>?) -> Unit) {
    Group {
        GroupSwitch(stringResource(R.string.integration_all_events), chosen == null, { onChoose(if (it) null else emptySet()) })
    }
    if (chosen == null) return
    GroupHeading(stringResource(R.string.integration_events))
    Row(Modifier.padding(horizontal = GroupMargin)) {
        TextAction(stringResource(R.string.integration_events_all), { onChoose(all.toSet()) })
        TextAction(stringResource(R.string.integration_events_none), { onChoose(emptySet()) })
    }
    Group {
        for (event in remember(all) { all.sorted() }) {
            val isChosen = event in chosen
            GroupPick(event, isChosen, { onChoose(if (isChosen) chosen - event else chosen + event) }, isOneOfMany = true)
        }
    }
}
