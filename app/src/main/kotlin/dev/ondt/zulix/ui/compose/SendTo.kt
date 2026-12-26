package dev.ondt.zulix.ui.compose

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TextFieldLabelPosition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.model.allMembers
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.TopicProblem
import dev.ondt.zulix.core.session.canCreateTopics
import dev.ondt.zulix.core.session.canPostIn
import dev.ondt.zulix.core.session.topicProblem
import dev.ondt.zulix.core.session.topicToSend
import dev.ondt.zulix.data.SessionState
import dev.ondt.zulix.ui.LocalBuiltInParts
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.channel.RestOfTopics
import dev.ondt.zulix.ui.channel.knownTopics
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.BackspaceInterceptor
import dev.ondt.zulix.ui.components.ChannelField
import dev.ondt.zulix.ui.components.ChannelPicker
import dev.ondt.zulix.ui.components.ChoiceGroup
import dev.ondt.zulix.ui.components.EnterMark
import dev.ondt.zulix.ui.components.FormField
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.JoinedFields
import dev.ondt.zulix.ui.components.MainButton
import dev.ondt.zulix.ui.components.NameWithState
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.ShowMarked
import dev.ondt.zulix.ui.components.TopicCheckOutput
import dev.ondt.zulix.ui.components.UnfinishedForms
import dev.ondt.zulix.ui.components.WithPresence
import dev.ondt.zulix.ui.components.formFieldColors
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.groupRowColor
import dev.ondt.zulix.ui.components.pickFrom
import dev.ondt.zulix.ui.components.putBack
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberSheetCloser
import dev.ondt.zulix.ui.components.rememberTopicLimit
import dev.ondt.zulix.ui.components.shownVisibility
import dev.ondt.zulix.ui.components.takesEnter
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.feed.LoadingMore
import dev.ondt.zulix.ui.feed.StatusEmojiView
import dev.ondt.zulix.ui.feed.statusEmojiOf
import dev.ondt.zulix.ui.home.ConversationPath
import dev.ondt.zulix.ui.home.HomeStates
import dev.ondt.zulix.ui.home.RecentBase
import dev.ondt.zulix.ui.home.annotatedStringResource
import dev.ondt.zulix.ui.newconversation.Choice
import dev.ondt.zulix.ui.newconversation.PickerChoices
import dev.ondt.zulix.ui.newconversation.filterWords
import dev.ondt.zulix.ui.newconversation.matching
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.opensHeld
import dev.ondt.zulix.ui.person.rememberHold
import dev.ondt.zulix.ui.person.returnsFocus
import dev.ondt.zulix.ui.person.sheet
import dev.ondt.zulix.ui.rememberSlices
import dev.ondt.zulix.ui.sliced
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import javax.inject.Inject

/** Makes the forms that ask where a message goes. */
class SendToForms @Inject constructor(private val states: HomeStates) {
    /**
     * For [login], whoever is logged in by now. Starts at [to], or in [channelId] with [topic] written already, or with nothing
     * chosen, unless it was left with something else filled in: [key] says what it's about. [except] isn't among the recent
     * conversations. [scope] ends it, unless it's closed before.
     */
    fun create(
        login: SessionState.LoggedIn,
        scope: CoroutineScope,
        unfinished: UnfinishedForms.OfAccount,
        key: String,
        to: Conversation? = null,
        channelId: Int? = (to as? Conversation.Topic)?.channelId,
        topic: String = (to as? Conversation.Topic)?.topic.orEmpty(),
        except: Conversation? = null,
        goesOn: Boolean = false,
        onChoose: (Conversation) -> Unit,
    ) = SendToForm(login, states, scope, unfinished, key, to as? Conversation.Direct, channelId, topic, except, goesOn, onChoose)
}

/** A channel's topics, the newest first, how it goes with the [rest] of them, and whether they're surely all it has. */
internal class TopicChoices(val channelId: Int, val names: List<Choice<String>>, val rest: RestOfTopics?, val isComplete: Boolean)

/** Where a message goes, while that's being chosen. */
@Stable
class SendToForm internal constructor(
    login: SessionState.LoggedIn,
    states: HomeStates,
    scope: CoroutineScope,
    unfinished: UnfinishedForms.OfAccount,
    key: String,
    direct: Conversation.Direct?,
    channelId: Int?,
    /** What's in the topic's field at first. */
    internal val firstTopic: String,
    except: Conversation?,
    /** There's something to ask after this, in the same sheet. */
    internal val goesOn: Boolean,
    private val onChoose: (Conversation) -> Unit,
) {
    private val session = login.session
    private val scope = scope + Job(scope.coroutineContext[Job])

    var isDirect by mutableStateOf(direct != null)

    /** Null until one is chosen. */
    var channelId by mutableStateOf(channelId)
    val topic = TextFieldState(firstTopic)

    /** Who a direct message goes to. */
    var people by mutableStateOf(direct?.recipientIds(login.account.userId).orEmpty())

    /** What's typed to find someone. */
    val person = TextFieldState()

    /** The list of channels is open. */
    internal var choosesChannel by mutableStateOf(false)

    /** Nothing is asked after this after all. */
    internal var isOver by mutableStateOf(false)
        private set

    fun end() {
        isOver = true
    }

    private fun filledIn() =
        listOf("$isDirect", this.channelId?.toString().orEmpty(), topic.text.toString(), people.joinToString(" "), person.text.toString())

    private val unfinished = filledIn().let { start -> unfinished.open(key, start) { filledIn().takeIf { it != start } } }

    internal var topics by mutableStateOf<TopicChoices?>(null)
        private set

    /** The conversations you may write in, the newest first. As they were when the form opened, so nothing moves under a finger. */
    internal var recent by mutableStateOf<List<Choice<Conversation>>>(emptyList())
        private set

    internal val choices: StateFlow<PickerChoices?> = states.picker(login)
    internal val presence = session.presence

    init {
        this.unfinished.before?.let { (direct, channel, topic, people, person) ->
            isDirect = direct.toBoolean()
            this.channelId = channel.toIntOrNull()
            this.topic.putBack(topic)
            this.people = people.split(" ").mapNotNull(String::toIntOrNull)
            this.person.putBack(person)
        }
        this.scope.launch(Dispatchers.Default) {
            val base = states.recentBase(login).filterNotNull()
            recent = base.first().choices(except)
            // Right after a login, there are none before the first messages.
            if (recent.isEmpty()) recent = base.map { it.choices(except) }.first { it.isNotEmpty() }
        }
        this.scope.launch { snapshotFlow { this@SendToForm.channelId }.collectLatest { if (it != null) followTopics(it) } }
    }

    private suspend fun followTopics(channelId: Int) {
        val emptyName = session.state.filterNotNull().map { it.emptyTopicName }.distinctUntilChanged()
        combine(session.knownTopics(channelId), emptyName) { known, empty ->
            val names = known.shown.topics.map { Choice(it.name, it.name.ifEmpty { empty }.folded()) }
            TopicChoices(channelId, names, known.rest, isComplete = known.isCurrent)
        }.flowOn(Dispatchers.Default).collect { topics = it }
    }

    /** What's wrong with the topic, or null if nothing is or it isn't known yet. */
    internal fun problem(realm: RealmState): TopicProblem? {
        val channel = channelId?.let(realm::channel)?.takeIf { !isDirect && !it.isGeneralChatOnly } ?: return null
        val known = topics?.takeIf { it.channelId == channel.id }
        return realm.topicProblem(
            channel,
            topicToSend(topic.text.toString()),
            known?.names.orEmpty().map { it.value },
            known?.isComplete == true,
        )
    }

    /** What's chosen, or null as long as a message can't go there. */
    fun target(realm: RealmState): Conversation? {
        if (isDirect) return if (people.isEmpty()) null else Conversation.Direct.of(people, realm.selfUserId)
        val channel = channelId?.let(realm::channel)?.takeIf(realm::canPostIn) ?: return null
        if (problem(realm) != null) return null
        val typed = if (channel.isGeneralChatOnly) "" else topicToSend(topic.text.toString())
        // Topics that differ only in case are one, under the name it has.
        val known = topics?.takeIf { it.channelId == channel.id }?.names.orEmpty()
        return Conversation.Topic(channel.id, known.find { it.value.equals(typed, ignoreCase = true) }?.value ?: typed)
    }

    fun choose(conversation: Conversation) {
        unfinished.done()
        if (!goesOn) close()
        onChoose(conversation)
    }

    /** Over, whether anything was chosen or not. */
    fun close() {
        unfinished.leave()
        scope.cancel()
    }
}

/** The conversations you may write in, with the channel's and the topic's name or the people's to match. */
private fun RecentBase.choices(except: Conversation?): List<Choice<Conversation>> = conversations.mapNotNull { recent ->
    val conversation = recent.conversation
    val name = when (conversation) {
        is Conversation.Topic -> {
            val channel = realm.channels[conversation.channelId]?.takeIf(realm::canPostIn) ?: return@mapNotNull null
            "${channel.name} ${realm.topicName(conversation.topic)}"
        }

        is Conversation.Direct -> realm.directName(conversation)
    }
    if (conversation == except) null else Choice(conversation, name.folded())
}

/** One of the rows under the fields. */
private sealed interface Offer {
    val key: String

    data class Recent(val conversation: Conversation) : Offer {
        override val key get() = "recent $conversation"
    }

    data class NewTopic(val name: String) : Offer {
        override val key get() = "new"
    }

    data class InTopic(val name: String) : Offer {
        override val key get() = "topic $name"
    }

    data class Person(val user: User) : Offer {
        override val key get() = "person ${user.id}"
    }

    data class People(val group: UserGroup, val name: String, val added: List<Int>) : Offer {
        override val key get() = "group ${group.id}"
    }
}

/**
 * Asks where a message goes: to a channel's topic or to people. A tap on a topic or on a recent conversation is the whole
 * answer, and what's typed is confirmed with the button above the keyboard. If the form goes on after that, [next] is the step
 * it goes to.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SendToSheet(form: SendToForm, realm: RealmState, next: @Composable () -> Unit = {}, onDismiss: () -> Unit) = AppBottomSheet(
    {
        form.close()
        onDismiss()
    },
    rememberFullSheetState(),
    title = stringResource(R.string.send_to_title),
) { SendToContent(form, realm, next = next) }

/** What's in the [SendToSheet], for another sheet that asks the same, with a [header] below the title. */
@Composable
internal fun SendToContent(
    form: SendToForm,
    realm: RealmState,
    header: (@Composable () -> Unit)? = null,
    next: @Composable () -> Unit = {},
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val channel = form.channelId?.let(realm::channel)
    val target = form.target(realm)
    val rows = if (form.isDirect) peopleRows(form, realm) else topicRows(form, channel, realm)
    val typed = (if (form.isDirect) form.person else form.topic).text.toString()
    val rest = form.topics?.takeIf { !form.isDirect && it.channelId == channel?.id && channel.isListed(realm) }?.rest
    val close = rememberSheetCloser()
    fun choose(conversation: Conversation?) {
        if (conversation == null) return
        keyboard?.hide()
        form.choose(conversation)
        if (!form.goesOn) close {}
    }
    LaunchedEffect(form.isOver) { if (form.isOver) close {} }
    fun pick(row: Offer) = when (row) {
        is Offer.Recent -> choose(row.conversation)

        is Offer.NewTopic -> choose(target)

        is Offer.InTopic -> choose(channel?.let { Conversation.Topic(it.id, row.name) })

        is Offer.Person -> if (form.isDirect) {
            form.people += row.user.id
            form.person.clearText()
        } else {
            choose(Conversation.Direct.of(listOf(row.user.id), realm.selfUserId))
        }

        is Offer.People -> {
            form.people += row.added
            form.person.clearText()
        }
    }

    val best = bestOf(rows, form, target, typed)
    val mark = remember(typed, best) { EnterMark(best) }
    val marked = rows.getOrNull(mark.index)
    val list = rememberLazyListState()
    // Below the title, the choice and the fields.
    ShowMarked(mark, list, before = if (header == null) 3 else 4)
    val keys = Modifier.takesEnter(rows, mark, ::pick)
    val onEnter = { if (!mark.pickFrom(rows, ::pick)) choose(target) }
    // As tall whatever there is to choose from, so that the fields stay where they are.
    Column(Modifier.fillMaxWidth().fillMaxHeight(SEND_TO_HEIGHT)) {
        // The fields scroll too: beside the keyboard in landscape there's no room for them and the list.
        LazyColumn(Modifier.weight(1f).sliced(rememberSlices(list, LocalBuiltInParts.current)), list) {
            item(key = "title") { SheetTitle(stringResource(R.string.send_to_title)) }
            if (header != null) item(key = "header") { header() }
            item(key = "kind") {
                ChoiceGroup(
                    listOf(false to stringResource(R.string.send_to_channel), true to stringResource(R.string.send_to_direct)),
                    form.isDirect,
                    { form.isDirect = it },
                    Modifier.padding(horizontal = GroupMargin).padding(bottom = 16.dp),
                    icon = { if (it) R.drawable.ic_symbol_group else R.drawable.ic_hashtag },
                )
            }
            item(key = "fields ${form.isDirect}") {
                Box(Modifier.padding(horizontal = GroupMargin).padding(bottom = 16.dp)) {
                    if (form.isDirect) {
                        PeopleField(form, realm, keys, onEnter)
                    } else {
                        TopicFields(form, channel, realm, keys, onEnter)
                    }
                }
            }
            groupItems(rows, key = { it.key }) { row, shapes ->
                val onClick = { pick(row) }
                val takesEnter = row === marked
                when (row) {
                    is Offer.Recent -> GroupRow(onClick = onClick, hold = rememberHold(HasSheet.Talk(row.conversation)), shapes = shapes) {
                        ConversationPath(row.conversation, realm)
                    }

                    is Offer.NewTopic -> GroupRow(
                        onClick = onClick,
                        shapes = shapes,
                        takesEnter = takesEnter,
                        lead = {
                            if (rest == null) {
                                AppIcon(R.drawable.ic_symbol_add, tint = MaterialTheme.colorScheme.primary)
                            } else {
                                AppIcon(R.drawable.ic_symbol_topic)
                            }
                        },
                        // It may be one of those that aren't known yet.
                        end = if (rest != null) {
                            null
                        } else {
                            { Text(stringResource(R.string.send_to_new_topic), style = MaterialTheme.typography.labelMedium) }
                        },
                    ) { Text(row.name, maxLines = 2, overflow = TextOverflow.Ellipsis) }

                    is Offer.InTopic -> GroupRow(
                        onClick = onClick,
                        hold = rememberHold(channel?.let { HasSheet.Talk(Conversation.Topic(it.id, row.name)) }),
                        shapes = shapes,
                        takesEnter = takesEnter,
                        lead = { AppIcon(R.drawable.ic_symbol_topic) },
                    ) {
                        NameWithState(
                            topicNameText(row.name, realm).marked(if (typed == form.firstTopic) "" else typed),
                            channel?.let { shownVisibility(Conversation.Topic(it.id, row.name), realm) },
                            maxLines = 2,
                            fontStyle = if (row.name.isEmpty()) FontStyle.Italic else null,
                        )
                    }

                    is Offer.Person -> PersonRow(row.user, typed, realm, form, shapes, takesEnter, onClick)

                    is Offer.People -> GroupRow(
                        onClick = onClick,
                        hold = rememberHold(HasSheet.Group(row.group.id)),
                        shapes = shapes,
                        takesEnter = takesEnter,
                        lead = { AppIcon(R.drawable.ic_symbol_group) },
                        below = { Text(pluralStringResource(R.plurals.send_to_adds, row.added.size, row.added.size)) },
                    ) { Line(row.name.marked(typed)) }
                }
            }
            if (rest != null) item(key = "rest") { LoadingMore(rest.text) }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = GroupMargin, vertical = 8.dp), Alignment.CenterEnd) {
            val label = if (form.goesOn) R.string.tool_schedule else R.string.send_to_write
            MainButton(stringResource(label), { choose(target) }, enabled = target != null)
        }
    }
    if (form.choosesChannel) {
        ChannelPicker(
            remember(realm.channels) { realm.channels.values.filter { !it.isArchived }.sortedBy { it.name.lowercase() } },
            onPick = { form.channelId = it.id },
        ) { form.choosesChannel = false }
    }
    next()
}

/**
 * The row that Enter takes. What's typed may be the name of a new topic, so it's a topic that only starts like that just
 * where it can't be.
 */
private fun bestOf(rows: List<Offer>, form: SendToForm, target: Conversation?, typed: String): Int = when {
    typed.isBlank() -> EnterMark.NONE
    form.isDirect -> if (rows.isEmpty()) EnterMark.NONE else 0
    typed.trim() == form.firstTopic.trim() -> EnterMark.NONE
    target == null -> rows.indexOfFirst { it is Offer.InTopic }
    else -> rows.indexOfFirst { it is Offer.NewTopic || (it is Offer.InTopic && it.name == (target as? Conversation.Topic)?.topic) }
}

@Composable
private fun PersonRow(
    user: User,
    typed: String,
    realm: RealmState,
    form: SendToForm,
    shapes: ListItemShapes,
    takesEnter: Boolean,
    onClick: () -> Unit,
) {
    val presence = form.presence.collectAsStateWithLifecycle(null)
    GroupRow(
        onClick = onClick,
        hold = rememberHold(user.sheet()),
        shapes = shapes,
        takesEnter = takesEnter,
        lead = {
            WithPresence(remember(user) { { presence.value?.of(user) } }, groupRowColor(takesEnter)) {
                Avatar(user.avatarUrl?.let { absoluteUrl(it) }, 32.dp)
            }
        },
        below = if (form.isDirect) null else ({ Text(stringResource(R.string.send_to_direct)) }),
    ) { PersonLine(user, typed, realm) }
}

/** Whether its topics are offered. */
private fun Channel.isListed(realm: RealmState) = !isGeneralChatOnly && realm.canPostIn(this)

@Composable
private fun topicRows(form: SendToForm, channel: Channel?, realm: RealmState): List<Offer> {
    if (channel == null) return remember(form.recent) { form.recent.take(MAX_RECENT).map { Offer.Recent(it.value) } }
    if (!channel.isListed(realm)) return emptyList()
    val choices by form.choices.collectAsStateWithLifecycle()
    val typed = form.topic.text.trim().toString()
    // Until you type, all of them.
    val query = if (typed == form.firstTopic.trim()) "" else typed
    val topics = form.topics?.takeIf { it.channelId == channel.id }
    return remember(topics, query, choices, realm.emptyTopicName) {
        val words = filterWords(query)
        val names = topics?.names.orEmpty()
        val isNew = topicToSend(query).isNotEmpty() && names.none { it.value.equals(query, ignoreCase = true) }
        buildList {
            if (isNew && topics != null && (!topics.isComplete || realm.canCreateTopics(channel))) add(Offer.NewTopic(query))
            names.matching(words).mapTo(this) { Offer.InTopic(it.value) }
            if (words.isNotEmpty()) {
                choices?.people.orEmpty().matching(words).take(MAX_PEOPLE).mapTo(this) {
                    Offer.Person(it.value)
                }
            }
        }
    }
}

@Composable
private fun peopleRows(form: SendToForm, realm: RealmState): List<Offer> {
    val choices by form.choices.collectAsStateWithLifecycle()
    val directory = LocalContentEnvironment.current.directory
    val query = form.person.text.toString()
    return remember(choices, query, form.people, form.recent, realm.userGroups) {
        val words = filterWords(query)
        buildList {
            if (words.isEmpty() && form.people.isEmpty()) {
                form.recent.asSequence().map { it.value }.filter { it is Conversation.Direct }.take(MAX_RECENT).mapTo(this) {
                    Offer.Recent(it)
                }
            }
            choices?.people.orEmpty().matching(words).filter { it.value.id !in form.people }.mapTo(this) { Offer.Person(it.value) }
            if (words.isNotEmpty()) {
                for (group in realm.userGroups.values) {
                    if (group.isDeactivated || group.isSystemGroup) continue
                    val name = directory.groupName(group)
                    if (words.any { it !in name.folded() }) continue
                    val members = allMembers(realm.userGroups, group).filter { realm.users[it]?.isActive == true }
                    val added = members - form.people.toSet()
                    if (members.size <= MAX_GROUP && added.isNotEmpty()) add(Offer.People(group, name, added))
                }
            }
        }
    }
}

/** The channel, and the topic in it. */
@Composable
private fun TopicFields(form: SendToForm, channel: Channel?, realm: RealmState, keys: Modifier, onDone: () -> Unit) {
    val mayPost = channel == null || realm.canPostIn(channel)
    val problem = form.problem(realm)
    JoinedFields(
        { shape ->
            ChannelField(
                stringResource(R.string.send_to_channel),
                channel,
                isEnabled = true,
                onOpen = { form.choosesChannel = true },
                shape,
                if (mayPost) null else stringResource(R.string.cannot_post),
            )
        },
        { shape ->
            val hasTopics = channel != null && !channel.isGeneralChatOnly && mayPost
            FormField(
                form.topic,
                stringResource(R.string.new_conversation_topic),
                keys.fillMaxWidth().returnsFocus(),
                enabled = hasTopics,
                keepsLabelSmall = channel != null,
                placeholder = {
                    if (channel?.isGeneralChatOnly == true) {
                        Text(realm.emptyTopicName, fontStyle = FontStyle.Italic)
                    } else if (hasTopics && problem != TopicProblem.REQUIRED) {
                        Text(
                            annotatedStringResource(
                                R.string.send_to_skip,
                                AnnotatedString(realm.emptyTopicName, SpanStyle(fontStyle = FontStyle.Italic)),
                            ),
                        )
                    }
                },
                trailingIcon = if (hasTopics && form.topic.text.isNotEmpty()) {
                    { AppIconButton(R.drawable.ic_symbol_close, stringResource(R.string.move_topic_clear), form.topic::clearText) }
                } else {
                    null
                },
                supportingText = when (problem) {
                    TopicProblem.REQUIRED -> R.string.topic_required
                    TopicProblem.MAY_NOT_START -> R.string.topic_may_not_start
                    null -> null
                }?.let { { Text(stringResource(it)) } },
                isError = problem != null,
                inputTransformation = rememberTopicLimit(realm),
                outputTransformation = TopicCheckOutput,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Go),
                onKeyboardAction = { onDone() },
                shape = shape,
            )
        },
        isSplitAfter = { it == 0 && !mayPost },
    )
}

/** A field with the people chosen as chips, and what's typed to find another behind them. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
private fun PeopleField(form: SendToForm, realm: RealmState, keys: Modifier, onDone: () -> Unit) {
    val focus = remember { FocusRequester() }
    val window = LocalWindowInfo.current
    LaunchedEffect(Unit) {
        if (form.people.isNotEmpty()) return@LaunchedEffect
        snapshotFlow { window.isWindowFocused }.first { it }
        focus.requestFocus()
    }
    val label = stringResource(R.string.send_to_people)
    val interactions = remember { MutableInteractionSource() }

    fun removeLast(): Boolean {
        if (form.person.text.isNotEmpty() || form.people.isEmpty()) return false
        form.people = form.people.dropLast(1)
        return true
    }
    InterceptPlatformTextInput(remember(form) { BackspaceInterceptor(::removeLast) }) {
        BasicTextField(
            form.person,
            keys.fillMaxWidth().focusRequester(focus).returnsFocus().semantics { contentDescription = label }
                .onPreviewKeyEvent { it.key == Key.Backspace && it.type == KeyEventType.KeyDown && removeLast() },
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            onKeyboardAction = { onDone() },
            lineLimits = TextFieldLineLimits.SingleLine,
            interactionSource = interactions,
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            decorator = { field ->
                TextFieldDefaults.decorator(
                    // The label is small and there's no placeholder, so it has no use for the text.
                    form.person,
                    enabled = true,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    outputTransformation = null,
                    interactionSource = interactions,
                    labelPosition = TextFieldLabelPosition.Inside(isAlwaysMinimized = true),
                    label = { Text(label) },
                    colors = formFieldColors(),
                    container = {
                        TextFieldDefaults.Container(
                            enabled = true,
                            isError = false,
                            interactions,
                            colors = formFieldColors(),
                            shape = TextFieldDefaults.roundedShape,
                        )
                    },
                ).Decoration {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                        for (id in form.people) PersonChip(id, realm) { form.people -= id }
                        Box(Modifier.widthIn(min = 80.dp).weight(1f)) { field() }
                    }
                }
            },
        )
    }
}

/** As the web app's input_pill.hbs, with the status emoji after the name. */
@Composable
private fun PersonChip(userId: Int, realm: RealmState, onRemove: () -> Unit) {
    val name = realm.userName(userId)
    val remove = stringResource(R.string.remove_person, name)
    InputChip(
        selected = true,
        onClick = onRemove,
        label = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                realm.statusEmojiOf(userId)?.let { StatusEmojiView(it) }
            }
        },
        shapes = InputChipDefaults.shapes(),
        // Not "selected" by a tap, but gone.
        modifier = Modifier.opensHeld(HasSheet.Person(userId)).semantics { onClick(remove, null) },
        avatar = { Avatar(realm.users[userId]?.avatarUrl?.let { absoluteUrl(it) }, InputChipDefaults.AvatarSize) },
        trailingIcon = { AppIcon(R.drawable.ic_symbol_close, size = InputChipDefaults.IconSize) },
        colors = with(MaterialTheme.colorScheme) {
            InputChipDefaults.inputChipColors(
                selectedContainerColor = primaryContainer,
                selectedLabelColor = onPrimaryContainer,
                selectedTrailingIconColor = onPrimaryContainer,
            )
        },
    )
}

/** Of the screen. */
internal const val SEND_TO_HEIGHT = 0.92f

/** Enough for where you usually write. */
private const val MAX_RECENT = 12

/** Those that a topic's name typed may have been meant for. */
private const val MAX_PEOPLE = 3

/** The web app doesn't offer larger groups for a direct message (typeahead_helper.ts). */
private const val MAX_GROUP = 20
