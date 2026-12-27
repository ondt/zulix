package dev.ondt.zulix.ui.components

import android.content.res.Resources
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.shownVisibility
import dev.ondt.zulix.ui.compose.composeTarget
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.rememberHold
import dev.ondt.zulix.ui.theme.ZulixTheme

// The names of channels, topics, people and groups in a sentence, a question or a warning.

/** Stands for one of the names of a [TextWithNames], such as in a string resource. It's invisible, so nobody's name has it. */
const val NAME = CHANNEL_SYMBOL

/** A name in a [TextWithNames]: made by [channelInText], [topicInText], [personInText] or [groupInText]. */
@Immutable
data class NameInText(
    val text: AnnotatedString,
    /** What holding the name opens the sheet of. */
    val held: HasSheet? = null,
    /** Whose symbol is in front of it. */
    val channel: Channel? = null,
    /** Behind the last word, as is the robot of one that [isBot]. */
    val state: TopicVisibility? = null,
    val isBot: Boolean = false,
)

/** "# channel". */
@Composable
fun channelInText(channel: Channel): NameInText = channelInText(channel, stringResource(R.string.archived_mark))

fun channelInText(channel: Channel, archived: String) =
    NameInText(AnnotatedString(channel.nameWith(archived)), HasSheet.InChannel(channel.id), channel, channel.shownVisibility)

private fun Channel.nameWith(archived: String) = if (isArchived) "$name $archived" else name

/** "# channel > topic", or null in a channel that isn't known. */
@Composable
fun topicInText(topic: Conversation.Topic, realm: RealmState): NameInText? {
    val follows = ZulixTheme.differences.topicsFollowChannel
    return topicInText(topic, realm, stringResource(R.string.archived_mark), follows)
}

fun topicInText(topic: Conversation.Topic, realm: RealmState, archived: String, topicsFollowChannel: Boolean): NameInText? {
    val channel = realm.channel(topic.channelId) ?: return null
    val name = "${channel.nameWith(archived)} > ${realm.topicName(topic.topic)}".withTopicCheck(topic.topic)
    return NameInText(name, HasSheet.Talk(topic), channel, realm.shownVisibility(topic, topicsFollowChannel))
}

/** Someone, with "(you)" behind your own name. */
@Composable
fun personInText(id: Int, realm: RealmState): NameInText = personInText(id, realm, stringResource(R.string.you_marker))

fun personInText(id: Int, realm: RealmState, you: String): NameInText {
    val user = realm.users[id]
    val name = if (id == realm.selfUserId) "${realm.userName(id)} $you" else realm.userName(id)
    return NameInText(AnnotatedString(name), user?.let { HasSheet.Person(id) }, isBot = user?.isBot == true)
}

/** Makes the names of whole conversations where nothing is drawn, such as for a [NameSnackbar]. */
class ConversationNamer(private val resources: Resources, private val topicsFollowChannel: Boolean) {
    /** A [NAME] for each of the names in it, and those. */
    fun of(conversation: Conversation, realm: RealmState): Pair<String, List<NameInText>> {
        val names = when (conversation) {
            is Conversation.Topic ->
                topicInText(conversation, realm, resources.getString(R.string.archived_mark), topicsFollowChannel)?.let(::listOf)
                    ?: return composeTarget(conversation, realm) to emptyList()

            is Conversation.Direct -> conversation.otherUserIds.ifEmpty { listOf(realm.selfUserId) }
                .map { personInText(it, realm, resources.getString(R.string.you_marker)) }.sortedBy { it.text.text.lowercase() }
        }
        return names.joinToString { NAME } to names
    }
}

@Composable
fun rememberConversationNamer(): ConversationNamer {
    val resources = LocalResources.current
    val follows = ZulixTheme.differences.topicsFollowChannel
    return remember(resources, follows) { ConversationNamer(resources, follows) }
}

@Composable
fun groupInText(group: UserGroup): NameInText =
    NameInText(AnnotatedString(LocalContentEnvironment.current.directory.groupName(group)), HasSheet.Group(group.id))

/**
 * For every text of the app's own with names in it: a [NAME] in the [text] stands for each of the [names], in their order. They
 * have their icons, and holding one opens its sheet, but not in a dialog, which that would come under.
 */
@Composable
fun TextWithNames(
    text: AnnotatedString,
    names: List<NameInText>,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = LocalTextStyle.current,
    nameWeight: FontWeight? = null,
    /** What it's on, if that isn't one of the usual backgrounds: the icons then fit to it. */
    fill: Color = Color.Unspecified,
    /** Cut at the end of these. */
    maxLines: Int = Int.MAX_VALUE,
) {
    if (names.isEmpty()) return Text(text, modifier, color, overflow = TextOverflow.Ellipsis, maxLines = maxLines, style = style)
    val (written, places) = remember(text, names, nameWeight) { text.withNames(names, nameWeight) }
    val tint = if (fill.isSpecified) color.takeOrElse { LocalContentColor.current } else Color.Unspecified
    val icons = names.mapNotNull { it.state }.distinct().associate { it.key to stateSymbol(it, tint) } +
        if (names.any { it.isBot }) mapOf(BOT to botSymbol(tint)) else emptyMap()
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val holds = if (LocalIsInDialog.current) emptyList() else names.map { rememberHold(it.held) }
    val held = if (holds.all { it == null }) {
        Modifier
    } else {
        Modifier.onHoldAt { at -> layout?.let { shown -> places.indexOfFirst { shown.has(it, at) } }?.let(holds::getOrNull)?.onHold }
            .semantics {
                customActions = names.zip(holds).mapNotNull { (name, hold) ->
                    if (hold == null) return@mapNotNull null
                    CustomAccessibilityAction("${hold.label}: ${name.text}") {
                        hold.onHold()
                        true
                    }
                }
            }
    }
    Text(
        written,
        modifier.then(held),
        color,
        overflow = TextOverflow.Ellipsis,
        maxLines = maxLines,
        onTextLayout = { layout = it },
        inlineContent = channelSymbols(names.mapNotNull { it.channel }, fill) + icons,
        style = style,
    )
}

@Composable
fun TextWithNames(text: String, names: List<NameInText>, modifier: Modifier = Modifier) =
    TextWithNames(AnnotatedString(text), names, modifier)

/** The text to draw, and where each name is in it. */
private fun AnnotatedString.withNames(names: List<NameInText>, weight: FontWeight?): Pair<AnnotatedString, List<TextRange>> {
    val places = ArrayList<TextRange>(names.size)
    val written = buildAnnotatedString {
        var at = 0
        for (name in names) {
            val next = indexOf(NAME, at)
            if (next < 0) break
            append(this@withNames.subSequence(at, next))
            val start = length
            withStyle(SpanStyle(fontWeight = weight)) { append(name) }
            places += TextRange(start, length)
            at = next + 1
        }
        append(this@withNames.subSequence(at, this@withNames.length))
    }
    return written to places
}

private fun AnnotatedString.Builder.append(name: NameInText) {
    name.channel?.let(::appendSymbol)
    append(name.text)
    listOfNotNull(name.state?.key, BOT.takeIf { name.isBot }).forEach {
        append('\u00A0')
        appendInlineContent(it, CHANNEL_SYMBOL)
    }
}

private fun TextLayoutResult.has(place: TextRange, at: Offset): Boolean {
    val offset = getOffsetForPosition(at)
    if (offset < place.min || offset > place.max) return false
    val line = getLineForVerticalPosition(at.y)
    return at.y in getLineTop(line)..getLineBottom(line) && at.x in getLineLeft(line)..getLineRight(line)
}

private val TopicVisibility.key get() = "state $name"
private const val BOT = "bot"
private val InText = Placeholder(1.125.em, 1.125.em, PlaceholderVerticalAlign.TextCenter)

private fun stateSymbol(state: TopicVisibility, tint: Color) = InlineTextContent(InText) {
    BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) {
        AppIcon(
            state.symbol,
            size = maxHeight,
            tint = tint.takeOrElse { rowIconColor },
            contentDescription = stringResource(state.description),
        )
    }
}

private fun botSymbol(tint: Color) = InlineTextContent(InText) {
    BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) {
        AppIcon(
            R.drawable.ic_bot,
            size = maxHeight,
            tint = tint.takeOrElse { ZulixTheme.colors.botIcon },
            contentDescription = stringResource(R.string.bot),
        )
    }
}
