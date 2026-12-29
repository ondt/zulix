package dev.ondt.zulix.ui.compose

import dev.ondt.zulix.core.compose.CodeLanguages
import dev.ondt.zulix.core.compose.DEFAULT_LIST_NAME
import dev.ondt.zulix.core.compose.SPOILER
import dev.ondt.zulix.core.compose.SPOILER_HEADER
import dev.ondt.zulix.core.content.channelLinkMarkdown
import dev.ondt.zulix.core.content.topicLinkMarkdown
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.EmojiCategory
import dev.ondt.zulix.core.model.EmojiChoice
import dev.ondt.zulix.core.model.EmojiSection
import dev.ondt.zulix.core.model.ProfileField
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.model.allChoices
import dev.ondt.zulix.core.model.memberCount
import dev.ondt.zulix.core.model.search
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canMention
import dev.ondt.zulix.core.session.canMentionMany
import dev.ondt.zulix.core.session.canRead
import dev.ondt.zulix.core.store.ShownTopics
import java.text.Normalizer

/** Something to finish what's being typed with. */
sealed interface Suggestion {
    /** Replaces what's typed. */
    val insertion: String

    /** The words of [insertion] only standing in for your own, which are selected after it. */
    val placeholder: String get() = ""

    /** Goes after the cursor. */
    val closing: String get() = ""

    data class Person(val user: User, val detail: String?, val pronouns: String?, override val insertion: String) : Suggestion
    data class Group(val group: UserGroup, val name: String, val size: Int, override val insertion: String) : Suggestion

    /** Everyone in the conversation, by one of the words for them. */
    data class Everyone(val word: String, val isDirect: Boolean, override val insertion: String) : Suggestion {
        val isTopic get() = word == TOPIC
    }

    data class InChannel(val channel: Channel, override val insertion: String) : Suggestion

    /** With a null [topic], just the channel. */
    data class InTopic(val channel: Channel, val topic: String?, val isNew: Boolean, override val insertion: String) : Suggestion
    data class AnEmoji(val emoji: Emoji, override val insertion: String) : Suggestion
    data class Do(val command: Command) : Suggestion {
        override val insertion get() = "/${command.word} ${command.hint.orEmpty()}"
        override val placeholder get() = command.hint.orEmpty()
    }

    data class Language(val name: String, val isDefault: Boolean, override val insertion: String, override val closing: String) :
        Suggestion {
        override val placeholder get() = if (name == SPOILER) SPOILER_HEADER else ""
    }

    /** Opens a picker instead of writing something. */
    data object Time : Suggestion {
        override val insertion get() = ""
    }
}

/**
 * What a message can start with to be something else. [hint] is what to write after it, in English like the web app's, or null for
 * what's the whole message.
 */
enum class Command(
    val word: String,
    val hint: String? = null,
    /** What has a form of its own instead. */
    val widget: Widget? = null,
    /** Another word for it. */
    val alias: String? = null,
) {
    ME("me", "is …"),
    POLL("poll", "Question", Widget.POLL),
    TODO("todo", DEFAULT_LIST_NAME, Widget.TODO_LIST),

    // The web app suggests these two only to its developers.
    DARK("dark", alias = "night"),
    LIGHT("light", alias = "day"),
    AUTO("auto"),
    ;

    internal fun matches(typed: String) = typed in word || alias?.startsWith(typed) == true
}

/** What's being typed, from [start] to the cursor at [end], such as "@aar". [text] is what to look for. */
data class Query(
    val start: Int,
    val end: Int,
    val kind: Kind,
    val text: String,
    val channel: ChannelRef? = null,
    val hasMoreAfter: Boolean = false,
) {
    enum class Kind { MENTION, SILENT_MENTION, CHANNEL, TOPIC, EMOJI, COMMAND, LANGUAGE, TIME }

    /** The channel whose topic is being typed: its name, or null for the one being written in. */
    data class ChannelRef(val name: String?)
}

/** The longest name of a channel or topic, and what's around it. */
private const val MAX_QUERY = 86
private const val MAX_SUGGESTIONS = 20

private const val ENDS = ",.;?!()[]> \u00A0\"'\n\t"
private const val STARTS = "\"'(/<[{"
private val EMOTICON = Regex("^:-.?$|^:[^+a-z]$")
private val TIME = Regex("<time(?::[^>]*>?)?$")

private val TYPED_TOPIC = Regex("""#\*\*([^*>]+)>([^*\n]*)$""")
private val TOPIC_HERE = Regex("""#>([^*\n]*)$""")
private val TOPIC_OF_LINK = Regex("""\[#([^*>]+)]\(#[^)]*\)>([^*\n]*)$""")
private val WHOLE_CHANNEL = Regex("""#\*\*([^*>]+)\*\*((?!\s)[^*>\n]*)$""")
private val WHOLE_CHANNEL_LINK = Regex("""\[#([^*>]+)]\(#[^)]*\)((?!\s)[^*>\n]*)$""")

/** Where the last thing before the cursor that suggestions may finish starts, or -1 (composebox_typeahead.ts tokenize_compose_str). */
private fun tokenStart(before: CharSequence): Int {
    for (index in before.length - 1 downTo (before.length - MAX_QUERY).coerceAtLeast(0)) {
        val isAtStart = index == 0 || before[index - 1].let { it.isWhitespace() || it in STARTS }
        when (before[index]) {
            // The third of a fence at the start of a line.
            '`', '~' -> if (index == 2 || (index > 2 && before[index - 3] == '\n')) return index - 2

            '/' -> if (index == 0) return 0

            '#', '@', ':', '_' -> if (isAtStart) return index

            '<' -> if (before.startsWith("<time", index)) return index
        }
    }
    return -1
}

/**
 * What's being typed right before the cursor, as composebox_typeahead.ts get_candidates. [isAsked] says that
 * suggestions were asked for, or have just been given: then a code block needs no letter yet, and a whole
 * link to a channel can go on with a topic. Unlike there, # and : alone are enough, as @ is.
 */
fun findQuery(text: CharSequence, cursor: Int, isAsked: Boolean = false): Query? {
    // The cursor is inside of something finished.
    if (cursor < text.length && text[cursor] !in ENDS) return null
    val before = text.substring(0, cursor)
    val start = tokenStart(before)
    if (start < 0) return null
    val token = before.substring(start)
    fun query(kind: Query.Kind, name: String, from: Int = start, channel: Query.ChannelRef? = null) =
        Query(from, cursor, kind, name, channel, hasMoreAfter = cursor < text.length)

    if (token.startsWith("```") || token.startsWith("~~~")) {
        val typed = token.drop(3)
        if (typed == " " || (typed.isEmpty() && !isAsked) || '\n' in typed) return null
        val name = typed.removePrefix(" ")
        return query(Query.Kind.LANGUAGE, name, from = cursor - name.length)
    }
    when (token[0]) {
        ':' -> {
            val name = token.drop(1)
            // A name may have spaces, but not right after the colon or an emoticon, which is one letter too.
            val word = token.takeWhile { !it.isWhitespace() }
            val isEmoticon = EMOTICON.matches(word) || (word.length == 2 && word.length < token.length)
            val isOver = name.firstOrNull()?.isWhitespace() == true || name.endsWith(' ') || '\n' in name || ':' in name
            return if (isEmoticon || isOver) null else query(Query.Kind.EMOJI, name)
        }

        '@' -> {
            val isSilent = token.startsWith("@_")
            val name = token.drop(if (isSilent) 2 else 1).removePrefix("*").removePrefix("*")
            if ('*' in name || name.startsWith(' ') || '\n' in name) return null
            return query(if (isSilent) Query.Kind.SILENT_MENTION else Query.Kind.MENTION, name)
        }

        '/' -> return query(Query.Kind.COMMAND, token.drop(1))
    }
    val whole = if (isAsked) WHOLE_CHANNEL.find(before) ?: WHOLE_CHANNEL_LINK.find(before) else null
    val match = TYPED_TOPIC.find(before) ?: TOPIC_HERE.find(before) ?: TOPIC_OF_LINK.find(before)
        ?: whole?.takeUnless { ENDS_TOPIC.containsMatchIn(it.groupValues.last()) }
    if (match != null) {
        val typed = match.groupValues.last()
        if (typed.startsWith(' ')) return null
        val name = match.groupValues[1].takeIf { match.groupValues.size > 2 }
        return query(Query.Kind.TOPIC, typed, match.range.first, Query.ChannelRef(name?.let(::unescaped)))
    }
    if (token[0] == '#') {
        val name = token.drop(1).removePrefix("**")
        return if (name.startsWith(' ') || '\n' in name) null else query(Query.Kind.CHANNEL, name)
    }
    return if (TIME.containsMatchIn(before)) query(Query.Kind.TIME, "") else null
}

/** Punctuation right after a link to a channel isn't the start of a topic. */
private val ENDS_TOPIC = Regex("""^\p{P}""")

private val ENTITY = Regex("&#(\\d+);")

/** The name of a channel as [channelLinkMarkdown] wrote it. */
private fun unescaped(name: String) = ENTITY.replace(name) { it.groupValues[1].toInt().toChar().toString() }

/** What suggestions need to know besides the organization. */
class SuggestionSource(
    /** Where the message goes. */
    val conversation: Conversation? = null,
    /** Whether it's still to be sent, not one that's being edited. */
    val isNew: Boolean = true,
    /** Who wrote there, the last first. */
    val recentSenders: List<Int> = emptyList(),
    /** Who is in its channel. Empty until that's known. */
    val subscribers: Set<Int> = emptySet(),
    /** The topics known of a channel, the newest first. */
    val topics: (channelId: Int) -> ShownTopics? = { null },
    val emoji: List<EmojiChoice> = emptyList(),
    val frequentEmoji: Set<Emoji> = emptySet(),
    /** When you last wrote or read in a channel, by its ID: greater is later. Asked for only while nothing narrows them down. */
    val channelUse: (RealmState) -> Map<Int, Long> = { emptyMap() },
    /** What a group is called, which for the built-in ones isn't their name. */
    val groupName: (UserGroup) -> String = { it.name },
)

/** What could finish [query], the best first. */
fun RealmState.suggest(query: Query, source: SuggestionSource = SuggestionSource()): List<Suggestion> = when (query.kind) {
    Query.Kind.MENTION -> suggestMentions(query.text, isSilent = false, source)

    Query.Kind.SILENT_MENTION -> suggestMentions(query.text, isSilent = true, source)

    Query.Kind.CHANNEL -> suggestChannels(query.text, source)

    Query.Kind.TOPIC -> suggestTopicLinks(query, source)

    Query.Kind.EMOJI -> suggestEmoji(query, source)

    Query.Kind.COMMAND ->
        Command.entries
            .filter { it.matches(query.text.lowercase()) && (it.hint != null || (source.isNew && !query.hasMoreAfter)) }
            .sortedBy { !it.word.startsWith(query.text.lowercase()) }.map(Suggestion::Do)

    Query.Kind.LANGUAGE -> {
        val custom = codePlaygrounds.map { it.pygmentsLanguage }
        CodeLanguages.find(query.text, defaultCodeLanguage, custom).take(MAX_SUGGESTIONS).map { name ->
            val header = if (name == SPOILER) " $SPOILER_HEADER" else ""
            // The end of the block, unless something is there that may have it.
            Suggestion.Language(
                name,
                isDefault = name == defaultCodeLanguage,
                insertion = name + header + if (query.hasMoreAfter) "" else "\n",
                closing = if (query.hasMoreAfter) "" else "\n" + FENCE_MARK,
            )
        }
    }

    Query.Kind.TIME -> listOf(Suggestion.Time)
}.let { if (query.kind == Query.Kind.EMOJI) it else it.take(MAX_SUGGESTIONS) }

/** In [Suggestion.closing], the fence that the block started with. */
internal const val FENCE_MARK = "\uE000"

/** 0 for a name that starts with [wanted], 1 for one with a word that does, null for others. Both are [folded]. */
internal fun rank(name: String, wanted: String): Int? = when {
    name.startsWith(wanted) -> 0
    name.indices.any { it > 0 && name[it - 1] in " _/-" && name.startsWith(wanted, it) } -> 1
    else -> null
}

/** A query of one word may be anywhere in [name], one of several has to start at a word. */
private fun fits(name: String, wanted: String) = if (' ' in wanted) name.startsWith(wanted) || " $wanted" in name else wanted in name

private const val TOPIC = "topic"

/** Fewer people than this are joined by those whose accounts are deactivated (composebox_typeahead.ts max_num_items). */
private const val FEW_PEOPLE = 8

/** After everything else that's found. */
private const val DEACTIVATED = 20

/** Whether there's still someone behind the name to mention, active or not. */
private val User.isOffered get() = !isDeleted && !isInaccessible

/** More people than this only some may mention at once (compose_validate.ts wildcard_mention_threshold). */
private const val MANY = 15

/**
 * People, groups and everyone, in the web app's order (typeahead_helper.ts sort_recipients): those whose
 * name fits, groups, bots, people whose address fits, and the rest.
 */
private fun RealmState.suggestMentions(typed: String, isSilent: Boolean, source: SuggestionSource): List<Suggestion> {
    val wanted = typed.replace('\u00A0', ' ').folded()
    val conversation = source.conversation
    val matching = profileFields.filter { it.findsPeople }

    class Found(val tier: Int, val connection: Int, val order: Int, val name: String, val suggestion: () -> Suggestion)

    val found = ArrayList<Found>()

    val newestDirect = HashMap<Int, Long>()
    for ((direct, id) in recentDirect) for (user in direct.otherUserIds) newestDirect.merge(user, id, ::maxOf)
    val directOrder = newestDirect.entries.sortedByDescending { it.value }.withIndex().associate { it.value.key to it.index }
    val senderOrder = source.recentSenders.withIndex().associate { it.value to it.index }
    val other = (conversation as? Conversation.Direct)?.otherUserIds?.singleOrNull()
    // Two people can share a name. The ID says which one is meant.
    val names = users.values.filter { it.isOffered }.groupingBy { it.name }.eachCount()

    fun find(user: User) {
        // People you muted aren't offered.
        if (user.id in mutedUserIds) return
        val name = user.name.folded()
        val field = matching.firstNotNullOfOrNull { field -> user.profile[field.id]?.value?.takeIf { fits(it.folded(), wanted) } }
        val hasAddress = user.deliveryEmail?.let { fits(it.lowercase(), wanted) } == true
        if (!fits(name, wanted) && field == null && !hasAddress) return
        val tier = when {
            !user.isActive -> DEACTIVATED
            rank(name, wanted) != null -> (if (user.isBot) 4 else 0) + rank(name, wanted)!!
            rank(user.email.lowercase(), wanted) != null -> (if (user.isBot) 8 else 6) + rank(user.email.lowercase(), wanted)!!
            else -> if (user.isBot) 12 else 10
        }
        val connection = when {
            user.id in source.subscribers -> 0
            user.id in senderOrder -> 1
            user.id in directOrder -> 2
            else -> 4
        }
        found += Found(tier, connection, senderOrder[user.id] ?: (senderOrder.size + (directOrder[user.id] ?: directOrder.size)), name) {
            val pronouns = profileFields.firstOrNull { it.type == ProfileField.PRONOUNS }?.let { user.profile[it.id]?.value }
            // Only one of them has room: what was found, or else the address.
            val detail = field?.takeIf { it != pronouns && !hasAddress } ?: user.deliveryEmail
            // Nobody needs a notification of a message that's to them alone, except bots, which often act on mentions.
            val mention = mention(user.id, isSilent || (user.id == other && !user.isBot), isShared = names.getValue(user.name) > 1)
            Suggestion.Person(user, detail?.ifBlank { null }, pronouns?.ifBlank { null }, "$mention ")
        }
    }
    for (user in users.values) if (user.isActive && user.isOffered) find(user)
    // After those, whose accounts are deactivated, if there are few others.
    val isShort = found.size < FEW_PEOPLE
    if (isShort) for (user in users.values) if (!user.isActive && user.isOffered) find(user)
    for (group in userGroups.values.sortedBy { it.id }) {
        val isOffered = if (isSilent) group.name != "role:internet" else !group.isSystemGroup && canMention(group)
        if (group.isDeactivated || !isOffered) continue
        val name = source.groupName(group)
        if (wanted !in name.folded()) continue
        val size = memberCount(userGroups, group).takeIf { it > 0 } ?: continue
        found += Found(rank(name.folded(), wanted)?.plus(2) ?: 11, 0, 0, name.folded()) {
            Suggestion.Group(group, name, size, (if (isSilent) "@_*" else "@*") + group.name + "* ")
        }
    }
    if (!isSilent) {
        val isDirect = conversation !is Conversation.Topic
        val subscriberCount = (conversation as? Conversation.Topic)?.let { channel(it.channelId)?.subscriberCount } ?: 0
        val words = when {
            isDirect -> listOf("all", "everyone")
            canMentionMany || subscriberCount <= MANY -> listOf("all", "everyone", "stream", "channel", TOPIC)
            source.recentSenders.size <= MANY -> listOf(TOPIC)
            else -> emptyList()
        }.filter { fits(it, wanted) }
        // They're the same, except for the topic.
        for (word in listOfNotNull(words.firstOrNull { it != TOPIC }, TOPIC.takeIf { it in words })) {
            found += Found(rank(word, wanted) ?: 10, 3, 0, word) {
                Suggestion.Everyone(word, isDirect, "@**${if (word == "stream") "channel" else word}** ")
            }
        }
    }
    return found.sortedWith(compareBy({ it.tier }, { it.connection }, { it.order }, { it.name })).take(MAX_SUGGESTIONS)
        .map { it.suggestion() }
}

/**
 * Those whose name fits, then those whose description does (typeahead_helper.ts sort_streams). With nothing typed, where all of
 * them fit, those you used last come first.
 */
private fun RealmState.suggestChannels(typed: String, source: SuggestionSource): List<Suggestion> {
    val wanted = typed.replace('\u00A0', ' ').folded()
    val here = (source.conversation as? Conversation.Topic)?.channelId
    val lastUse = if (wanted.isEmpty()) source.channelUse(this) else emptyMap()
    return (channels.values + otherChannels.values.filter { canRead(it) }).mapNotNull { channel ->
        val byName = rank(channel.name.folded(), wanted)
        val byDescription = rank(channel.description.folded(), wanted)
        val tier =
            byName ?: byDescription?.plus(2)
                ?: 4.takeIf { fits(channel.name.folded(), wanted) || (wanted.isNotEmpty() && fits(channel.description.folded(), wanted)) }
        tier?.let { it to channel }
    }.sortedWith(
        compareBy<Pair<Int, Channel>> { it.first }
            .thenBy { (_, channel) -> channel.id != here }
            .thenBy { (_, channel) -> channel.isArchived }
            .thenBy { (_, channel) -> channel.id !in channels }
            .thenByDescending { (_, channel) -> lastUse[channel.id] ?: 0L }
            .thenBy { (_, channel) -> !channel.isPinned }
            .thenBy { (_, channel) -> !channel.hasRecentActivity }
            .thenBy { (_, channel) -> channel.isMuted }
            .thenBy { (_, channel) -> channel.name.lowercase() },
    ).take(MAX_SUGGESTIONS).map { (_, channel) ->
        // Its topics are offered next.
        Suggestion.InChannel(channel, channelLinkMarkdown(channel.id, channel.name))
    }
}

/** The channel of a [Query.Kind.TOPIC], which source.topics are needed for. */
fun RealmState.topicChannel(query: Query, conversation: Conversation?): Channel? {
    val ref = query.channel ?: return null
    if (ref.name == null) return (conversation as? Conversation.Topic)?.let { channel(it.channelId) }
    return channels.values.find { it.name == ref.name } ?: otherChannels.values.find { it.name == ref.name }
}

private fun RealmState.suggestTopicLinks(query: Query, source: SuggestionSource): List<Suggestion> {
    val channel = topicChannel(query, source.conversation) ?: return emptyList()
    fun suggestion(topic: String, isNew: Boolean = false) = Suggestion.InTopic(
        channel,
        topic,
        isNew,
        topicLinkMarkdown(channel.id, channel.name, topic, topicName(topic)) + " ",
    )
    if (channel.isGeneralChatOnly) return listOf(suggestion(""))
    val wanted = query.text.replace('\u00A0', ' ').folded()
    val shown = source.topics(channel.id)
    val known = shown?.topics.orEmpty().map { it.name }
    val isUnknown = query.text.isNotBlank() && known.none { it.equals(query.text, ignoreCase = true) }
    val fitting = known.map { it to topicName(it).folded() }.filter { (_, name) -> fits(name, wanted) }
        .sortedBy { (_, name) -> if (name == wanted) -1 else rank(name, wanted) ?: 2 }
    return buildList {
        if (query.text.isEmpty()) add(Suggestion.InTopic(channel, null, false, channelLinkMarkdown(channel.id, channel.name) + " "))
        fitting.mapTo(this) { (topic, _) -> suggestion(topic) }
        // After the best of those there are, unlike in the web app: half of a name would link to a topic that doesn't exist.
        if (isUnknown && shown != null) add(minOf(size, 1), suggestion(query.text.trim(), isNew = !shown.isFromHistory))
    }
}

/** All that are found, as in the picker. With nothing typed, those you use most. */
private fun suggestEmoji(query: Query, source: SuggestionSource): List<Suggestion> {
    val found = if (query.text.isEmpty()) {
        (source.frequentEmoji + source.emoji.take(MAX_SUGGESTIONS).map { it.emoji }).take(MAX_SUGGESTIONS)
    } else {
        source.emoji.find(query.text.replace(' ', '_'), source.frequentEmoji)
    }
    return found.map { Suggestion.AnEmoji(it, ":${it.name}: ") }
}

/** The emoji that [typed] finds, the best first, each with the name that fits, as it's also what you get. */
internal fun List<EmojiChoice>.find(typed: String, frequent: Set<Emoji>): List<Emoji> {
    val words = typed.trim().trim(':').lowercase()
    val wanted = words.replace(' ', '_')
    return search(words, frequent).map { (emoji, names) ->
        val name = names.find { it == wanted } ?: names.find { it.startsWith(wanted) } ?: names.find { wanted in it }
            ?: names.find { name -> words.split(' ').all { it in name } } ?: emoji.name
        Emoji(emoji.type, emoji.code, name)
    }
}

/** The same in what a picker has. */
internal fun List<EmojiSection>.find(typed: String): List<Emoji> =
    allChoices().find(typed, find { it.category == EmojiCategory.FREQUENT }?.choices.orEmpty().mapTo(HashSet()) { it.emoji })

/**
 * The topics among [topics] that fit what's typed for one's name, as the web app's composebox_typeahead.ts
 * initialize_topic_edit_typeahead: best matches first, and otherwise in the order they come. Not
 * the topic that's typed in full already.
 */
fun RealmState.suggestTopics(topics: List<String>, typed: String): List<String> {
    val wanted = typed.trim().folded()
    fun rank(name: String): Int? = name.folded().let {
        when {
            it == wanted -> null
            it.startsWith(wanted) -> 0
            " $wanted" in it -> 1
            else -> null
        }
    }
    return topics.mapNotNull { topic -> rank(topicName(topic))?.let { it to topic } }
        .sortedBy { it.first }
        .take(MAX_TOPICS)
        .map { it.second }
}

private const val MAX_TOPICS = 8

private val ACCENTS = Regex("\\p{M}+")

/** Lowercase without accents, so "zofie" finds "Žofie". */
internal fun String.folded() = Normalizer.normalize(this, Normalizer.Form.NFD).replace(ACCENTS, "").lowercase()

fun composeTarget(conversation: Conversation, realm: RealmState): String = when (conversation) {
    is Conversation.Topic -> "#${realm.channel(conversation.channelId)?.name ?: "?"} > ${realm.topicName(conversation.topic)}"
    is Conversation.Direct -> realm.directName(conversation)
}
