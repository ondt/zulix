package dev.ondt.zulix.core.content

import dev.ondt.zulix.core.model.AccountSettings
import dev.ondt.zulix.core.model.isTextByDefault
import dev.ondt.zulix.core.session.RealmState
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/** What a message will look like, before the server has rendered it. */
class LocalRendering(
    val html: String,
    /** Those of its flags that come from what it says, such as "mentioned". */
    val flags: Set<String>,
    val isMeMessage: Boolean,
) {
    val content: MessageContent by lazy { parseMessageContent(html) }
}

/** The standard emoji by their codes, with their names, the first of which is shown. */
class EmojiNames(private val byCode: Map<String, List<String>>) {
    private val codes: Map<String, String> by lazy {
        HashMap<String, String>().apply { for ((code, names) in byCode) for (name in names) put(name, code) }
    }

    /** The characters that emoji are made of. */
    internal val characters: Set<Int> by lazy {
        byCode.keys.flatMapTo(HashSet()) { code -> code.split('-').mapNotNull { it.toIntOrNull(16) } }
    }

    internal fun code(name: String): String? = codes[name]
    internal fun name(code: String): String? = byCode[code]?.firstOrNull()
}

/**
 * Renders the Markdown of your own messages as the server will, to show them before it answers. Null for
 * what only the server can, as in the web app (echo.ts): previews of links, and commands such as /poll. Also for math, which the
 * web app does itself with KaTeX but is drawn from the server's layout here, and for emoji as long as [emoji] is null.
 *
 * The blocks are read as the web app's changed copy of marked does, and what's in them by the server's own rules
 * (zerver/lib/markdown), which differ in details.
 */
fun renderLocally(markdown: String, realm: RealmState, emoji: EmojiNames?): LocalRendering? {
    val text = markdown.trimEnd().trimStart('\n')
    if (text.isEmpty() || (text.startsWith("/") && !text.startsWith("/me"))) return null
    if (NEEDS_PREVIEW.containsMatchIn(text) || YOUTUBE in text || "@**topic**" in text) return null
    return try {
        LocalMarkdown(realm, emoji).render(text)
    } catch (_: NeedsServer) {
        null
    } catch (_: StackOverflowError) {
        // Regular expressions recurse. Nobody writes such a message by hand.
        null
    }
}

private val NEEDS_PREVIEW = Regex("""\.(?:bmp|gif|jpg|jpeg|png|webp|mp4|webm|aac|flac|mp3|mpeg|wav)\)?(?:\s|\z)""")
private const val YOUTUBE = "youtube.com/"

private class NeedsServer : RuntimeException() {
    override fun fillInStackTrace(): Throwable = this
}

private class LocalMarkdown(private val realm: RealmState, private val emoji: EmojiNames?) {
    private val flags = HashSet<String>()

    /** Finished HTML, which stands in the text as its number between [STASH] and [STASH_END]. */
    private val stash = ArrayList<String>()

    fun render(text: String): LocalRendering? {
        val lines = expandTabs(text.replace(LINE_END, "\n").replace(STASH, ' ').replace(STASH_END, ' ')).split("\n")
        val html =
            unstashed(
                blocks(outsideFences(withRoomForLists(lines)).joinToString("\n") + "\n\n", isTop = true, isQuoted = false).html(
                    isTight = false,
                ),
            )
        if (html.isBlank()) return null
        val isMeMessage = text.startsWith("/me ") && html.startsWith("<p>") && html.trimEnd().endsWith("</p>")
        return LocalRendering(html.trim(), flags, isMeMessage)
    }

    private fun stashed(html: String): String {
        stash += html
        return "$STASH${stash.lastIndex}$STASH_END"
    }

    private fun unstashed(html: String): String {
        if (stash.isEmpty()) return html
        val whole = STASHED_PARAGRAPH.replace(html) { stash[it.groupValues[1].toInt()] }
        return STASHED.replace(whole) { stash[it.groupValues[1].toInt()] }
    }

    // region Fences (fenced_code.py)

    private class Fence(val mark: String, val kind: String, val language: String, val header: String) {
        val lines = ArrayList<String>()
        val hasMarkdown get() = kind == QUOTE || kind == SPOILER
    }

    /** With quotes as lines that start with ">", and code and the frames of spoilers stashed. */
    private fun outsideFences(lines: List<String>): List<String> {
        val output = ArrayList<String>()
        val open = ArrayList<Fence>()
        fun close(isEnded: Boolean) {
            val fence = open.removeAt(open.lastIndex)
            if (fence.lines.isEmpty() && (isEnded || fence.kind == QUOTE)) return
            val into = open.lastOrNull()?.lines ?: output
            into += ""
            when (fence.kind) {
                QUOTE -> fence.lines.forEach { line -> line.split("\n").mapTo(into) { "> $it" } }

                SPOILER -> {
                    into += stashed(SPOILER_START)
                    into += listOf("", fence.header, "")
                    into += stashed(SPOILER_MIDDLE)
                    into += ""
                    into += fence.lines
                    into += ""
                    into += stashed(SPOILER_END)
                }

                else -> into += stashed(code(fence.lines.joinToString("\n"), fence.language))
            }
            into += ""
        }
        for (line in lines) {
            val inside = open.lastOrNull()
            if (inside != null && line.trimEnd() == inside.mark) {
                close(isEnded = true)
                continue
            }
            val start = if (inside == null || inside.hasMarkdown) FENCE.matchEntire(line) else null
            if (start == null) {
                (inside?.lines ?: output).add(if (inside == null) line else line.trimEnd())
                continue
            }
            val language = start.groupValues[2].ifEmpty { realm.defaultCodeLanguage }
            val kind = when (language.lowercase()) {
                "quote", "quoted" -> QUOTE
                "spoiler" -> SPOILER
                "math" -> throw NeedsServer()
                else -> ""
            }
            open += Fence(start.groupValues[1], kind, language, start.groupValues[3])
        }
        while (open.isNotEmpty()) close(isEnded = false)
        return output
    }

    private fun code(text: String, language: String): String {
        val named = if (language.isEmpty()) "" else " data-code-language=\"${escaped(language)}\""
        return "<div class=\"codehilite\"$named><pre><span></span><code>${escapedCode(text.trim('\n'))}\n</code></pre></div>"
    }

    // endregion

    // region Blocks (marked.cjs, and MarkdownListPreprocessor and python-markdown for lists)

    /** With an empty line where a list follows something else, or one of the other kind, as only that starts one. */
    private fun withRoomForLists(lines: List<String>): List<String> {
        val output = ArrayList<String>()
        val open = ArrayList<Pair<String, Boolean>>()
        for ((index, line) in lines.withIndex()) {
            output += line
            FENCE.matchEntire(line)?.let { fence ->
                val (mark, language) = fence.destructured
                if (language.isEmpty() && open.lastOrNull()?.first == mark) {
                    open.removeAt(open.lastIndex)
                } else {
                    open += mark to (language != "quote" && language != "quoted")
                }
            }
            if (line.isEmpty() || open.any { (_, isCode) -> isCode }) continue
            val next = LIST_LINE.matchAt(lines.getOrNull(index + 1) ?: break, 0) ?: continue
            val bullet = LIST_LINE.matchAt(line, 0)
            if (bullet == null || (bullet.groupValues[1].length == 1) != (next.groupValues[1].length == 1)) output += ""
        }
        return output
    }

    /** A line, a finished block, or a list, whose items are only known to have paragraphs once all of it is read. */
    private sealed interface Node {
        class Line(val text: String, val isQuoted: Boolean) : Node
        class Finished(val html: String) : Node
    }

    /** [isTight] in a list without blank lines, where text isn't a paragraph. */
    private fun List<Node>.html(isTight: Boolean): String = buildString {
        var index = 0
        while (index < this@html.size) {
            when (val node = this@html[index]) {
                is Node.Finished -> {
                    append(node.html)
                    index++
                }

                is Node.Line -> {
                    val isApart = index > 0 && (this@html[index - 1] as? Node.Finished)?.html == ""
                    val lines = this@html.drop(index).takeWhile { it is Node.Line }.map { (it as Node.Line).text }
                    index += lines.size
                    val text = lines.joinToString("\n")
                    append(if (isTight && !isApart) inline(text, node.isQuoted) else paragraph(text, node.isQuoted))
                }
            }
        }
    }

    private fun paragraph(text: String, isQuoted: Boolean) = "<p>${inline(text.trimStart(' '), isQuoted)}</p>\n"

    private fun blocks(source: String, isTop: Boolean, isQuoted: Boolean): List<Node> {
        val nodes = ArrayList<Node>()
        var rest = source.replace(BLANK_LINE, "")
        fun take(match: MatchResult) {
            rest = rest.substring(match.range.last + 1)
        }
        while (rest.isNotEmpty()) {
            val withoutLines = rest.trimStart('\n')
            // Text on both sides of an empty line isn't one paragraph.
            if (rest.length - withoutLines.length > 1) nodes += Node.Finished("")
            rest = withoutLines
            if (rest.isEmpty()) break
            INDENTED.matchAt(rest, 0)?.takeIf { nodes.lastOrNull() !is Node.Line }?.let { match ->
                take(match)
                nodes += Node.Finished(code(match.value.replace(CODE_INDENT, "").trimEnd('\n'), realm.defaultCodeLanguage) + "\n")
            } ?: HEADING.matchAt(rest, 0)?.let { match ->
                take(match)
                val level = match.groupValues[1].length
                nodes += Node.Finished("<h$level>${inline(match.groupValues[2], isQuoted)}</h$level>\n")
            } ?: (if (isTop) BARE_TABLE.matchAt(rest, 0) ?: TABLE.matchAt(rest, 0) else null)?.let { match ->
                take(match)
                nodes += Node.Finished(table(match, isQuoted))
            } ?: RULE.matchAt(rest, 0)?.let { match ->
                take(match)
                nodes += Node.Finished("<hr>\n")
            } ?: quoteAt(rest)?.let { quote ->
                rest = rest.substring(quote.length)
                val inner = blocks(quote.replace(QUOTE_MARK, ""), isTop, isQuoted = true).html(isTight = false)
                nodes += Node.Finished("<blockquote>\n$inner</blockquote>\n")
            } ?: listAt(rest)?.let { lines ->
                rest = rest.substring(minOf(lines.sumOf { it.length + 1 }, rest.length))
                nodes += Node.Finished(list(lines, isQuoted))
            } ?: if (isTop) {
                val text = paragraphAt(rest)
                rest = rest.substring(text.length)
                nodes += Node.Finished(paragraph(text.removeSuffix("\n"), isQuoted))
            } else {
                val line = rest.substringBefore('\n')
                rest = rest.substring(line.length)
                nodes += Node.Line(line, isQuoted)
            }
        }
        return nodes
    }

    /** The lines of a quote, the last of them maybe without a ">", or null if none starts here or there's nothing in it. */
    private fun quoteAt(text: String): String? {
        if (!QUOTE_LINE.matchesAt(text, 0)) return null
        val quote = text.lineSequence().takeWhile { it.isNotEmpty() }.toList()
        if (quote.all { QUOTE_LINE.matchesAt(it, 0) && it.trimStart(' ').drop(1).isBlank() }) return null
        val length = quote.sumOf { it.length + 1 }
        return text.substring(0, minOf(length, text.length))
    }

    /** Up to an empty line, or one that starts something else. */
    private fun paragraphAt(text: String): String {
        var end = 0
        while (end < text.length) {
            val lineEnd = text.indexOf('\n', end)
            if (lineEnd < 0) return text
            end = lineEnd + 1
            if (end == text.length || text[end] == '\n') break
            if (HEADING.matchesAt(text, end) || RULE.matchesAt(text, end)) break
            if (QUOTE_LINE.matchesAt(text, end) && quoteAt(text.substring(end)) != null) break
        }
        return text.substring(0, end)
    }

    /** The lines of the list that starts [text], or null if none does. */
    private fun listAt(text: String): List<String>? {
        val isOrdered = (LIST_START.matchAt(text, 0) ?: return null).groupValues[1].length > 1
        val lines = text.split("\n")
        var end = 0
        while (end < lines.size) {
            val line = lines[end]
            if (end > 0 && line.isNotEmpty()) {
                if (HEADING_START.matchesAt(line, 0) || RULE.matches(line)) break
                if (lines[end - 1].isEmpty() && !line.startsWith("  ")) {
                    val start = LIST_START.matchAt(line, 0) ?: break
                    if ((start.groupValues[1].length > 1) != isOrdered) break
                }
            }
            end++
        }
        return lines.subList(0, end)
    }

    /** An item is a paragraph if there's an empty line before or after it, or before more of its own text. */
    private fun list(lines: List<String>, isQuoted: Boolean): String {
        val items = ArrayList<ArrayList<String>>()
        for (line in lines) {
            val start = LIST_START.matchAt(line, 0)
            if (start != null) {
                items += arrayListOf(line.substring(start.value.length))
            } else {
                items.last() += line.removePrefix(if (line.startsWith("  ")) "  " else " ")
            }
        }
        val html = items.withIndex().joinToString("") { (index, item) ->
            val isApart = (index > 0 && items[index - 1].last().isEmpty()) || (index < items.lastIndex && item.last().isEmpty())
            val hasMore = item.zipWithNext().any { (line, next) -> line.isEmpty() && next.isNotEmpty() && !next.startsWith("  ") }
            val nodes = blocks(item.joinToString("\n") + "\n", isTop = false, isQuoted)
            "<li>${nodes.html(isTight = !isApart && !hasMore)}</li>\n"
        }
        val number = LIST_START.matchAt(lines.first(), 0)!!.groupValues[1].dropLast(1)
        return when (number.toIntOrNull() ?: 1) {
            1 -> if (number.isEmpty()) "<ul>\n$html</ul>\n" else "<ol>\n$html</ol>\n"
            else -> "<ol start=\"$number\">\n$html</ol>\n"
        }
    }

    private fun table(match: MatchResult, isQuoted: Boolean): String {
        fun cells(row: String): List<String> {
            val inside = row.trim(' ').removePrefix("|").removeSuffix("|")
            val codes = CODE.findAll(inside).map { it.range }.toList()
            val bars = inside.indices.filter { inside[it] == '|' && codes.none { code -> it in code } }
            return (listOf(-1) + bars).zip(bars + inside.length) { start, end -> inside.substring(start + 1, end).trim(' ') }
        }
        val (head, line, body) = match.destructured
        val header = cells(head)
        val aligned = cells(line).map { cell ->
            when {
                cell.startsWith(":") && cell.endsWith(":") -> "center"
                cell.startsWith(":") -> "left"
                cell.endsWith(":") -> "right"
                else -> null
            }
        }
        fun row(cells: List<String>, tag: String) = header.indices.joinToString("", "<tr>\n", "</tr>\n") { column ->
            val style = aligned.getOrNull(column)?.let { " style=\"text-align: $it;\"" }.orEmpty()
            "<$tag$style>${inline(cells.getOrElse(column) { "" }, isQuoted)}</$tag>\n"
        }
        val rows = body.trimEnd('\n').split("\n").filter { it.isNotEmpty() }.joinToString("") { row(cells(it), "td") }
        return "<table>\n<thead>\n${row(header, "th")}</thead>\n<tbody>\n$rows</tbody>\n</table>\n"
    }

    // endregion

    // region In a line (markdown/__init__.py)

    private class Linked(val start: Int, val end: Int, val html: String)

    /** [isInside] of asterisks, next to which the server sees no address. */
    private fun inline(text: String, isQuoted: Boolean, isInside: Boolean = false): String = buildString {
        fun address(start: Int) = if (isInside && start == 0) {
            null
        } else {
            linkAt(text, start)?.takeIf { !isInside || text.substring(it.end).any { c -> c !in BEHIND_ADDRESS } }
        }
        var position = 0
        val linkifiers = realm.linkifiers.map { LinkifierFinds(it, text) }
        while (position < text.length) {
            val found = address(position) ?: linkifiers.firstNotNullOfOrNull { it.at(position) } ?: partAt(text, position, isQuoted)
            if (found != null) {
                append(found.html)
                position = found.end
                continue
            }
            when (val c = text[position]) {
                '\n' -> append("<br>\n")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '&' -> append(if (ENTITY.matchesAt(text, position)) "&" else "&amp;")
                else -> append(c)
            }
            position++
        }
    }

    /** What one of the organization's linkifiers finds, looked for only as far as it's needed. */
    private class LinkifierFinds(private val linkifier: Linkifier, private val text: String) {
        private var next: Linkifier.Find? = linkifier.findIn(text, 0)

        fun at(position: Int): Linked? {
            while (true) {
                val find = next ?: return null
                if (find.start > position) return null
                if (find.start ==
                    position
                ) {
                    return Linked(find.start, find.end, anchor(find.url, escaped(text.substring(find.start, find.end))))
                }
                next = linkifier.findIn(text, position)
                if (next?.start == find.start) return null
            }
        }
    }

    private fun partAt(text: String, start: Int, isQuoted: Boolean): Linked? {
        val before = text.getOrNull(start - 1)
        fun Regex.here(html: (MatchResult) -> String?): Linked? =
            matchAt(text, start)?.let { match -> html(match)?.let { Linked(start, match.range.last + 1, it) } }
        return when (val c = text[start]) {
            '`' -> if (before == '\\') null else CODE.here { "<code>${escapedCode(it.groupValues[2])}</code>" }

            '*' -> STRONG_EMPHASIS.here { "<strong><em>${inline(it.groupValues[1], isQuoted, isInside = true)}</em></strong>" }
                ?: STRONG.here { "<strong>${inline(it.groupValues[1], isQuoted, isInside = true)}</strong>" }
                ?: EMPHASIS.here { "<em>${inline(it.groupValues[1], isQuoted, isInside = true)}</em>" }

            '~' -> if (before == '~') null else STRUCK.here { "<del>${inline(it.groupValues[1], isQuoted, isInside = true)}</del>" }

            '[' -> if (before == '!') null else markdownLink(text, start)

            '$' -> if (before != '$' && MATH.matchesAt(text, start)) throw NeedsServer() else null

            '@' -> if (before != null && !before.isWhitespace() && before !in "'\"({[/<") {
                null
            } else {
                USER.here { userMention(it.groupValues[2], isQuoted || it.groupValues[1].isNotEmpty()) }
                    ?: GROUP.here { groupMention(it.groupValues[2], isQuoted || it.groupValues[1].isNotEmpty()) }
            }

            '#' -> if (before != null && !before.isWhitespace() && before !in "'\"({/<") {
                emojiAt(text, start)
            } else {
                TOPIC_MESSAGE.here { topicLink(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }
                    ?: TOPIC.here { topicLink(it.groupValues[1], it.groupValues[2], messageId = null) }
                    ?: CHANNEL.here { channelLink(it.groupValues[1]) }
                    ?: emojiAt(text, start)
            }

            ':' -> EMOJI_NAME.here { named(it.groupValues[1]) } ?: emoticonAt(text, start)

            '<' -> TIME.here { time(it.groupValues[1]) } ?: emoticonAt(text, start)

            '(', ';' -> emoticonAt(text, start)

            else -> if (c in '0'..'9' || c.code >= 0x80) emojiAt(text, start) else null
        }
    }

    private fun named(name: String): String? {
        realm.customEmoji.values.find { it.isActive && it.name == name }?.let { return picture(it.url, name) }
        if (name == "zulip") return picture("/static/generated/emoji/images/emoji/unicode/zulip.png", name)
        val code = (emoji ?: throw NeedsServer()).code(name) ?: return null
        return standard(code, name)
    }

    private fun picture(url: String, name: String) =
        "<img alt=\":$name:\" class=\"emoji\" src=\"${escaped(url)}\" title=\"${name.replace('_', ' ')}\">"

    private fun standard(code: String, name: String): String {
        val title = name.replace('_', ' ')
        return "<span aria-label=\"$title\" class=\"emoji emoji-$code\" role=\"img\" title=\"$title\">:$name:</span>"
    }

    private fun emoticonAt(text: String, start: Int): Linked? {
        if (realm.settings[AccountSettings.CONVERTS_EMOTICONS] != true) return null
        if (start > 0 && text[start - 1] !in AROUND_EMOTICON) return null
        val end = start + 2
        val name = EMOTICONS[text.substring(start, minOf(end, text.length))] ?: return null
        if (end < text.length && text[end] !in AROUND_EMOTICON) return null
        return named(name)?.let { Linked(start, end, it) }
    }

    /** Emoji as characters. Those that Unicode shows as text, such as arrows, only with the character that makes them emoji. */
    private fun emojiAt(text: String, start: Int): Linked? {
        val first = text.codePointAt(start)
        if (first < 0x80) {
            val next = text.getOrNull(start + 1)
            if (next != EMOJI_LOOK && next != KEYCAP) return null
        } else if (first.isLetterLike()) {
            return null
        }
        val names = emoji ?: throw NeedsServer()
        fun unitEnd(from: Int): Int? {
            if (from >= text.length) return null
            val point = text.codePointAt(from)
            var end = from + Character.charCount(point)
            if (point in REGIONS) {
                return if (end < text.length && text.codePointAt(end) in REGIONS) end + 2 else null
            }
            if (point >= 0x80 && point !in names.characters && !isTextByDefault(point)) return null
            if (end >= text.length) return end
            val next = text.codePointAt(end)
            when {
                next in SKIN_TONES -> end += 2

                next == EMOJI_LOOK.code -> {
                    end++
                    if (text.getOrNull(end) == KEYCAP) end++
                }

                next in TAGS -> {
                    var last = end
                    while (last < text.length && text.codePointAt(last) in TAGS) last += 2
                    if (last < text.length && text.codePointAt(last) == TAGS_END) end = last + 2
                }
            }
            return end
        }
        var end = unitEnd(start) ?: return null
        while (text.getOrNull(end) == JOINER) end = unitEnd(end + 1) ?: break
        val found = text.substring(start, end)
        val points = found.codePoints().toArray()
        val isText = points.size == 1 && (first < 0x80 || isTextByDefault(first))
        val code = points.filter { it != EMOJI_LOOK.code }.joinToString("-") { "%04x".format(it) }
        val name = if (isText) null else names.name(code)
        return Linked(start, end, if (name == null) escaped(found) else standard(code, name))
    }

    private fun Int.isLetterLike() = Character.isLetter(this) && this !in LETTER_EMOJI

    private fun userMention(name: String, isSilent: Boolean): String? {
        val at = if (isSilent) "" else "@"
        val silent = if (isSilent) " silent" else ""
        if (name in CHANNEL_WILDCARDS) {
            if (!isSilent) flags += "stream_wildcard_mentioned"
            return "<span class=\"user-mention channel-wildcard-mention$silent\" data-user-id=\"*\">$at$name</span>"
        }
        if (name == "topic") return "<span class=\"topic-mention$silent\">$at$name</span>"
        val withId = USER_WITH_ID.matchEntire(name)
        val user = if (withId != null) {
            val (fullName, id) = withId.destructured
            id.toIntOrNull()?.let(realm.users::get)?.takeIf { fullName.isEmpty() || it.name == fullName }
        } else {
            val named = realm.users.values.filter { it.name.equals(name, ignoreCase = true) }
            named.find { it.isActive } ?: named.firstOrNull()
        } ?: return null
        val isQuiet = isSilent || !user.isActive
        if (!isQuiet && user.id == realm.selfUserId) flags += MENTIONED
        val kind = if (isQuiet) "user-mention silent" else "user-mention"
        return "<span class=\"$kind\" data-user-id=\"${user.id}\">${if (isQuiet) "" else "@"}${escaped(user.name)}</span>"
    }

    private fun groupMention(name: String, isSilent: Boolean): String? {
        val group = realm.userGroups.values.find { it.name == name } ?: return null
        val isQuiet = isSilent || group.isDeactivated
        if (!isQuiet && group.id in realm.selfGroupIds) flags += MENTIONED
        val kind = if (isQuiet) "user-group-mention silent" else "user-group-mention"
        return "<span class=\"$kind\" data-user-group-id=\"${group.id}\">${if (isQuiet) "" else "@"}${escaped(ROLES[name] ?: name)}</span>"
    }

    private fun channelNamed(name: String) =
        realm.channels.values.find { it.name == name } ?: realm.otherChannels.values.find { it.name == name }

    private fun channelLink(name: String): String? {
        val channel = channelNamed(name) ?: return null
        val url = "/#narrow/channel/${channelOperand(channel.id, name)}"
        return "<a class=\"stream\" data-stream-id=\"${channel.id}\" href=\"$url\">#${escaped(name)}</a>"
    }

    private fun topicLink(name: String, topic: String, messageId: String?): String? {
        val channel = channelNamed(name) ?: return null
        if (topic.isNotEmpty() && channel.isGeneralChatOnly) return null
        val url = "/#narrow/channel/${channelOperand(channel.id, name)}/topic/${encodeHashComponent(topic)}"
        val shown = if (topic.isEmpty()) "<em>general chat</em>" else escaped(topic)
        return if (messageId == null) {
            "<a class=\"stream-topic\" data-stream-id=\"${channel.id}\" href=\"$url\">#${escaped(name)} &gt; $shown</a>"
        } else {
            "<a class=\"message-link\" href=\"$url/near/$messageId\">#${escaped(name)} &gt; $shown @ \uD83D\uDCAC</a>"
        }
    }

    private fun time(written: String): String {
        val time = parsedTime(written) ?: return escaped("<time:$written>")
        return "<time datetime=\"$time\">${escaped(written)}</time>"
    }

    private fun parsedTime(written: String): String? = try {
        val time = when {
            'T' !in written && ' ' !in written -> LocalDate.parse(written).atStartOfDay(ZoneOffset.UTC).toOffsetDateTime()

            else -> written.replaceFirst(' ', 'T').let { text ->
                if (ZONE.containsMatchIn(text)) OffsetDateTime.parse(text) else LocalDateTime.parse(text).atOffset(ZoneOffset.UTC)
            }
        }.withOffsetSameInstant(ZoneOffset.UTC)
        "${time.truncatedTo(ChronoUnit.SECONDS).toLocalDateTime().let { if (it.second == 0) "$it:00" else "$it" }}Z"
    } catch (_: DateTimeException) {
        null
    }

    /** "[text](address "title")", with parentheses in the address as long as each is closed (LinkInlineProcessor). */
    private fun markdownLink(text: String, start: Int): Linked? {
        val textEnd = closing(text, start + 1, '[', ']') ?: return null
        if (text.getOrNull(textEnd + 1) != '(') return null
        var from = textEnd + 2
        while (from < text.length && text[from].isWhitespace()) from++
        val address: String
        val title: String
        val end: Int
        if (text.getOrNull(from) == '<') {
            val close = text.indexOf('>', from).takeIf { it >= 0 } ?: return null
            val ending = LINK_END.matchAt(text, close + 1) ?: return null
            address = text.substring(from + 1, close)
            title = ending.groupValues[2]
            end = ending.range.last + 1
        } else {
            val close = closing(text, from, '(', ')')
            val quote = LINK_TITLE.find(text, from)?.takeIf { close == null || it.range.first < close }
            val ending = quote?.let { LINK_END.matchAt(text, it.range.first) }
            if (ending != null) {
                address = text.substring(from, ending.range.first)
                title = ending.groupValues[2]
                end = ending.range.last + 1
            } else {
                address = text.substring(from, close ?: return null)
                title = ""
                end = close + 1
            }
        }
        val url = safeAddress(address.trim()) ?: return null
        val shown = text.substring(start + 1, textEnd)
        // The server makes nothing of what's in it but code.
        val label = if (shown.isBlank()) escaped(url) else linkText(shown)
        return Linked(start, end, anchor(url, label, title))
    }

    private fun linkText(text: String): String = buildString {
        var position = 0
        for (match in CODE.findAll(text)) {
            append(escaped(text.substring(position, match.range.first)))
            append("<code>").append(escapedCode(match.groupValues[2])).append("</code>")
            position = match.range.last + 1
        }
        append(escaped(text.substring(position)).replace("\n", "<br>\n"))
    }

    // endregion

    private companion object {
        const val STASH = '\u0002'
        const val STASH_END = '\u0003'
        val STASHED = Regex("$STASH([0-9]+)$STASH_END")
        val STASHED_PARAGRAPH = Regex("<p>$STASH([0-9]+)$STASH_END</p>")
        val LINE_END = Regex("\\r\\n?")

        const val QUOTE = "quote"
        const val SPOILER = "spoiler"
        const val SPOILER_START = "<div class=\"spoiler-block\"><div class=\"spoiler-header\">\n"
        const val SPOILER_MIDDLE = "</div><div class=\"spoiler-content\" aria-hidden=\"true\">\n"
        const val SPOILER_END = "</div></div>\n"
        val FENCE = Regex("""(~{3,}|`{3,}) *(?:\{?\.?([a-zA-Z0-9_+\-./#]*) *([^ ~`][^~`]*)?\}?)?""")

        val BLANK_LINE = Regex("(?<=\\A|\\n) +(?=\\n|\\z)")
        val INDENTED = Regex("(?: {4}[^\\n]+\\n*)+")
        val CODE_INDENT = Regex("(?<=\\A|\\n) {4}")
        val RULE = Regex("(?: *[-*_]){3,} *(?:\\n+|\\z)")
        val HEADING = Regex("(#{1,6}) +([^\\n]*?)(?: +#+)? *(?:\\n+|\\z)")
        val QUOTE_LINE = Regex(" *>")
        val QUOTE_MARK = Regex("(?<=\\A|\\n) *> ?")
        val HEADING_START = Regex("#{1,6} ")
        val LIST_LINE = Regex(" *([*+-]|[0-9]\\.) +")

        /** With at most one space before it. More of them are only in the item of another list, which takes two off. */
        val LIST_START = Regex(" ?([*+-]|[0-9]+\\.) +")
        val BARE_TABLE = Regex(" *(\\S[^\\n]*\\|[^\\n]*)\\n *([-:]+ *\\|[-| :]*)\\n((?:[^\\n]+(?:\\n|\\z))*)\\n*")
        val TABLE = Regex(" *\\|([^\\n]+)\\n *\\|( *[-:]+[-| :]*)\\n((?:[^\\n]+(?:\\n|\\z))*)\\n*")

        val ENTITY = Regex("&(?:#[0-9]+|#x[0-9a-fA-F]+|[0-9a-zA-Z]+);")
        val CODE = Regex("(`+)([\\s\\S]+?)(?<!`)\\1(?!`)")
        val STRONG_EMPHASIS = Regex("\\*\\*\\*(?!\\s)([^*^\\n]+)(?<!\\s)\\*\\*\\*")
        val STRONG = Regex("\\*\\*([^\\n]+?)\\*\\*")
        val EMPHASIS = Regex("\\*(?!\\s)((?:[^*^\\n]|\\*\\*[^*\\n]+\\*\\*)+)(?<!\\s)\\*")
        val STRUCK = Regex("~~([^~\\n]+)~~(?!~)")
        val MATH = Regex("\\$\\$[^\\n_$](?:\\\\\\$|[^$\\n])*\\$\\$(?!\\$)")
        val USER = Regex("@(_?)\\*\\*([^*]+)\\*\\*")
        val GROUP = Regex("@(_?)\\*([^*]+)\\*")
        val USER_WITH_ID = Regex("([^\\n]+)?\\|([0-9]+)")
        val CHANNEL_WILDCARDS = setOf("all", "everyone", "stream", "channel")
        const val MENTIONED = "mentioned"

        /** What the server calls the groups that stand for roles (SystemGroups), in English. */
        val ROLES = mapOf(
            "role:nobody" to "Nobody",
            "role:owners" to "Owners",
            "role:administrators" to "Administrators",
            "role:moderators" to "Moderators",
            "role:fullmembers" to "Full members",
            "role:members" to "Members",
            "role:everyone" to "Everyone",
            "role:internet" to "Everyone on the internet",
        )
        val TOPIC_MESSAGE = Regex("#\\*\\*([^*>]+)>([^*]*)@([0-9]+)\\*\\*")
        val TOPIC = Regex("#\\*\\*([^*>]+)>([^*]*)\\*\\*")
        val CHANNEL = Regex("#\\*\\*([^*]+)\\*\\*")
        val TIME = Regex("<time:([^>]*)>")
        val ZONE = Regex("(?:Z|[+-][0-9]{2}:[0-9]{2})\\z")
        val LINK_END = Regex("(?:\\s+(['\"])([\\s\\S]*?)\\1)?\\s*\\)")
        val LINK_TITLE = Regex("\\s+['\"]")

        const val BEHIND_ADDRESS = "!:;?),.'\">"
        val EMOJI_NAME = Regex(":([A-Za-z0-9_+-]+):")
        const val AROUND_EMOTICON = ",.;?!()[] \"'\n\t"
        val EMOTICONS = mapOf(
            ":)" to "slight_smile", "(:" to "slight_smile", ":(" to "frown", "<3" to "heart", ":|" to "neutral", ":/" to "confused",
            ";)" to "wink", ":D" to "smile", ":o" to "open_mouth", ":O" to "open_mouth", ":p" to "stuck_out_tongue",
            ":P" to "stuck_out_tongue",
        )
        const val EMOJI_LOOK = '\uFE0F'
        const val KEYCAP = '\u20E3'
        const val JOINER = '\u200D'
        val SKIN_TONES = 0x1F3FB..0x1F3FF
        val REGIONS = 0x1F1E6..0x1F1FF
        val TAGS = 0xE0020..0xE007E
        const val TAGS_END = 0xE007F

        /** The ones Unicode counts as letters or marks: the information source, the circled M, and squared letters. */
        val LETTER_EMOJI = setOf(0x2139, 0x24C2, 0x1F170, 0x1F171, 0x1F17E, 0x1F17F)

        /** To the next multiple of 4, as Python does. */
        fun expandTabs(text: String): String = if ('\t' !in text) {
            text
        } else {
            buildString {
                var column = 0
                for (c in text) {
                    if (c == '\t') {
                        val spaces = 4 - column % 4
                        repeat(spaces) { append(' ') }
                        column += spaces
                    } else {
                        append(c)
                        column = if (c == '\n') 0 else column + 1
                    }
                }
            }
        }

        /** Where the bracket that was opened before [from] is closed. */
        fun closing(text: String, from: Int, open: Char, close: Char): Int? {
            var depth = 0
            for (index in from..<text.length) {
                when (text[index]) {
                    open -> depth++
                    close -> if (depth-- == 0) return index
                }
            }
            return null
        }

        fun escapedCode(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

        fun escaped(text: String) = AMPERSAND.replace(text, "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

        private val AMPERSAND = Regex("&(?!(?:#[0-9]+|#x[0-9a-fA-F]+|[0-9a-zA-Z]+);)")

        fun anchor(url: String, html: String, title: String = ""): String {
            val titled = if (title.isEmpty()) "" else " title=\"${escaped(title)}\""
            return "<a href=\"${escaped(url)}\"$titled>$html</a>"
        }

        /** An address written out, with its scheme or without. */
        fun linkAt(text: String, start: Int): Linked? {
            val end = messageAddressEnd(text, start) ?: return null
            val address = text.substring(start, end)
            val url = safeAddress(address) ?: return null
            return Linked(start, end, anchor(url, escaped(address)))
        }
    }
}
