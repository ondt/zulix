package dev.ondt.zulix.ui.compose

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import dev.ondt.zulix.BuildConfig
import dev.ondt.zulix.R
import dev.ondt.zulix.core.compose.pollMessage
import dev.ondt.zulix.core.compose.timeMarkdown
import dev.ondt.zulix.core.compose.todoMessage
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.ProfileField
import dev.ondt.zulix.core.model.ProfileValue
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.widget.Poll
import dev.ondt.zulix.core.widget.Submessage
import dev.ondt.zulix.core.widget.TodoList
import dev.ondt.zulix.core.widget.Widgets
import dev.ondt.zulix.ui.components.currentMinute
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.LocalMessageContext
import dev.ondt.zulix.ui.content.LocalSelectable
import dev.ondt.zulix.ui.content.MessageContentView
import dev.ondt.zulix.ui.content.MessageContext
import dev.ondt.zulix.ui.content.SelectableTexts
import dev.ondt.zulix.ui.feed.MeMessage
import dev.ondt.zulix.ui.person.MadeUpPerson
import dev.ondt.zulix.ui.widget.PollView
import dev.ondt.zulix.ui.widget.SendWidgetEvent
import dev.ondt.zulix.ui.widget.TodoView
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** What's [typed], and what comes out of it. */
internal open class Example(
    val typed: String,
    /** As a server at 13.5 sends it. Empty for a poll or a to-do list, which a message has beside its text. */
    val html: String = "",
    /** What it does, where its look doesn't tell. */
    @param:StringRes val effect: Int? = null,
    /** Whether half the width is too little for it. */
    val isWide: Boolean = false,
    val view: @Composable (MessageContent) -> Unit = { MessageContentView(it) },
) {
    /** How it is now, for one that changes. */
    @Composable
    open fun current(): Example = this
}

/** The time it is, in the phone's time zone. */
private object TimeExample : Example("", isWide = true) {
    @Composable
    override fun current(): Example {
        val now = currentMinute().truncatedTo(ChronoUnit.MINUTES)
        val typed = timeMarkdown(now.atZone(ZoneId.systemDefault()))
        val sent = typed.removeSurrounding("<time:", ">")
        return remember(typed) { Example(typed, """<p><time datetime="$now">$sent</time></p>""") }
    }
}

/** Examples of one kind. Beside each narrow one there has to be another, or its row has a hole. */
internal class ExampleGroup(@param:StringRes val title: Int, vararg val examples: Example)

/** What someone does, typed after "/me". */
private const val ACTION = "is napping under his desk"

/** The person in the examples. The server's IDs are all above 0. */
internal val ART_VANDELAY = MadeUpPerson(
    User(
        id = -1,
        name = "Art Vandelay",
        avatarUrl = "android.resource://${BuildConfig.APPLICATION_ID}/${R.drawable.art_vandelay}",
        isBot = false,
        deliveryEmail = "art@example.com",
        timeZone = "America/New_York",
        profile = mapOf(
            1 to ProfileValue("Importer/exporter", "<p>Importer/exporter</p>"),
            2 to ProfileValue("Vandelay Industries", "<p>Vandelay Industries</p>"),
        ),
    ),
    listOf(
        ProfileField(1, "Job title", ProfileField.SHORT_TEXT, isOnCard = true),
        ProfileField(2, "Company", ProfileField.SHORT_TEXT, isOnCard = true),
    ),
)

/** The channel the examples link to. */
internal val EXAMPLE_CHANNEL = Channel(
    id = 1, name = "design", description = "", color = "#76ce90", isPrivate = false, isWebPublic = false, isMuted = false,
    isPinned = false, isArchived = false, isRecentlyActive = true, folderId = null,
)

private const val QUESTION = "Lunch?"
private val OPTIONS = listOf("Soup", "Cheeseburger", "Bread")

private const val LIST = "Today"
private val TASKS = listOf("Buy milk" to "Two bottles", "Water the plants" to "")

/** The poll as a server makes it from what's typed, and a vote for the last option. */
private val POLL = listOf(
    buildJsonObject {
        put("widget_type", "poll")
        putJsonObject("extra_data") {
            put("question", QUESTION)
            putJsonArray("options") { OPTIONS.forEach { add(it) } }
        }
    },
    buildJsonObject {
        put("type", "vote")
        put("key", "canned,${OPTIONS.lastIndex}")
        put("vote", 1)
    },
)

/** The to-do list as a server makes it from what's typed, and its first task checked. */
private val TODO = listOf(
    buildJsonObject {
        put("widget_type", "todo")
        putJsonObject("extra_data") {
            put("task_list_title", LIST)
            putJsonArray("tasks") {
                TASKS.forEach { (name, description) ->
                    addJsonObject {
                        put("task", name)
                        put("desc", description)
                    }
                }
            }
        }
    },
    buildJsonObject {
        put("type", "strike")
        put("key", "0,canned")
    },
)

/**
 * A poll or to-do list that [ART_VANDELAY] sent, with everything done to it done as that person. It works as in a
 * message, except that what's done stays here, until the screen closes.
 */
@Composable
private fun WorkingWidget(sent: List<JsonObject>) {
    val me = ART_VANDELAY.user
    var done by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val widget = remember(sent, done) {
        val contents = sent.map { it.toString() } + done
        Widgets.of(me.id, contents.mapIndexed { index, content -> Submessage(index.toLong(), me.id, "widget", content) }, me.id)
    }
    val send = SendWidgetEvent { event, _ -> done += event.toString() }
    when (widget) {
        is Poll -> PollView(widget, names = { me.name }, send)
        is TodoList -> TodoView(widget, send)
        else -> Unit
    }
}

/** Shows links that lead nowhere, so they aren't there to press, for TalkBack either. */
@Composable
private fun WithDeadLinks(content: MessageContent) =
    CompositionLocalProvider(LocalSelectable provides remember { SelectableTexts() }) { MessageContentView(content) }

/** Shows a mention of [ART_VANDELAY], which a tap opens the card from, as in a message of a conversation. */
@Composable
private fun WithPerson(content: MessageContent) =
    CompositionLocalProvider(LocalMessageContext provides MessageContext(conversation = Conversation.Topic(EXAMPLE_CHANNEL.id, "icons"))) {
        MessageContentView(content, Modifier.opensPerson())
    }

/** For TalkBack, which doesn't know of the tap. */
@Composable
private fun Modifier.opensPerson(): Modifier {
    val label = stringResource(R.string.person_open, ART_VANDELAY.user.name)
    val open = LocalContentEnvironment.current.onOpenPerson
    return semantics(mergeDescendants = true) {
        customActions = listOf(
            CustomAccessibilityAction(label) {
                open(ART_VANDELAY.user.id, null)
                true
            },
        )
    }
}

/** Those of the web app (info_overlay.ts markdown_help_rows), and a table, which it only links to. */
internal val EXAMPLE_GROUPS = listOf(
    ExampleGroup(
        R.string.help_group_text,
        Example("**bold**", "<p><strong>bold</strong></p>"),
        Example("*italic*", "<p><em>italic</em></p>"),
        Example("~~strikethrough~~", "<p><del>strikethrough</del></p>"),
        Example("`code`", "<p><code>code</code></p>"),
        Example("[Zulip](https://zulip.com)", """<p><a href="https://zulip.com">Zulip</a></p>"""),
        Example(":tada:", """<p><span aria-label="tada" class="emoji emoji-1f389" role="img" title="tada">:tada:</span></p>"""),
    ),
    ExampleGroup(
        R.string.help_group_mentions,
        Example(
            "@**Art Vandelay**",
            """<p><span class="user-mention" data-user-id="-1">@Art Vandelay</span></p>""",
            R.string.help_mention,
        ) { WithPerson(it) },
        Example(
            "@_**Art Vandelay**",
            """<p><span class="user-mention silent" data-user-id="-1">Art Vandelay</span></p>""",
            R.string.help_silent,
        ) { WithPerson(it) },
        Example(
            "@**all**",
            """<p><span class="user-mention channel-wildcard-mention" data-user-id="*">@all</span></p>""",
            R.string.help_all,
        ),
        Example("@*support*", """<p><span class="user-group-mention" data-user-group-id="1">@support</span></p>""", R.string.help_group),
        Example("#**design**", """<p><a class="stream" data-stream-id="1" href="/#narrow/channel/1-design">#design</a></p>""") {
            WithDeadLinks(it)
        },
        Example(
            "#**design>icons**",
            """<p><a class="stream-topic" data-stream-id="1" href="/#narrow/channel/1-design/topic/icons">""" +
                "#design &gt; icons</a></p>",
        ) { WithDeadLinks(it) },
    ),
    ExampleGroup(
        R.string.help_group_lists,
        Example("* milk\n* tea\n  * green tea", "<ul>\n<li>milk</li>\n<li>tea<ul>\n<li>green tea</li>\n</ul>\n</li>\n</ul>"),
        Example("1. milk\n1. tea", "<ol>\n<li>milk</li>\n<li>tea</li>\n</ol>"),
        Example("> quote", "<blockquote>\n<p>quote</p>\n</blockquote>"),
        Example("---", "<hr>"),
        Example("```quote\nquoted block\n```", "<blockquote>\n<p>quoted block</p>\n</blockquote>"),
        Example(
            "```spoiler heading\nhidden text\n```",
            "<div class=\"spoiler-block\"><div class=\"spoiler-header\">\n<p>heading</p>\n</div>" +
                "<div class=\"spoiler-content\" aria-hidden=\"true\">\n<p>hidden text</p>\n</div></div>",
        ),
    ),
    ExampleGroup(
        R.string.help_group_code,
        Example("```\nprint(\"Hi\")\n```", "<div class=\"codehilite\"><pre><span></span><code>print(\"Hi\")\n</code></pre></div>"),
        Example(
            "```python\nprint(\"Hi\")\n```",
            """<div class="codehilite" data-code-language="Python"><pre><span></span><code><span class="nb">print</span>""" +
                "<span class=\"p\">(</span><span class=\"s2\">\"Hi\"</span><span class=\"p\">)</span>\n</code></pre></div>",
        ),
        Example(
            "\$\$ e^{i \\pi} + 1 = 0 \$\$",
            """<p><span class="katex"><span class="katex-mathml"><math xmlns="http://www.w3.org/1998/Math/MathML">""" +
                "<semantics><mrow><msup><mi>e</mi><mrow><mi>i</mi><mi>π</mi></mrow></msup><mo>+</mo><mn>1</mn><mo>=</mo>" +
                """<mn>0</mn></mrow><annotation encoding="application/x-tex"> e^{i \pi} + 1 = 0 </annotation></semantics>""" +
                """</math></span><span class="katex-html" aria-hidden="true"><span class="base">""" +
                """<span class="strut" style="height:0.908em;vertical-align:-0.0833em;"></span><span class="mord">""" +
                """<span class="mord mathnormal">e</span><span class="msupsub"><span class="vlist-t"><span class="vlist-r">""" +
                """<span class="vlist" style="height:0.8247em;"><span style="top:-3.063em;margin-right:0.05em;">""" +
                """<span class="pstrut" style="height:2.7em;"></span><span class="sizing reset-size6 size3 mtight">""" +
                """<span class="mord mtight"><span class="mord mathnormal mtight" style="margin-right:0.0359em;">iπ</span>""" +
                "</span></span></span></span></span></span></span></span>" +
                """<span class="mspace" style="margin-right:0.2222em;"></span><span class="mbin">+</span>""" +
                """<span class="mspace" style="margin-right:0.2222em;"></span></span><span class="base">""" +
                """<span class="strut" style="height:0.6444em;"></span><span class="mord">1</span>""" +
                """<span class="mspace" style="margin-right:0.2778em;"></span><span class="mrel">=</span>""" +
                """<span class="mspace" style="margin-right:0.2778em;"></span></span><span class="base">""" +
                """<span class="strut" style="height:0.6444em;"></span><span class="mord">0</span></span></span></span></p>""",
        ),
        Example(
            "```math\n\\int_{0}^{1} f(x) dx\n```",
            """<p><span class="katex-display"><span class="katex"><span class="katex-mathml">""" +
                """<math xmlns="http://www.w3.org/1998/Math/MathML" display="block"><semantics><mrow><msubsup><mo>∫</mo><mn>""" +
                """0</mn><mn>1</mn></msubsup><mi>f</mi><mo stretchy="false">(</mo><mi>x</mi><mo stretchy="false">)</mo><mi>d""" +
                """</mi><mi>x</mi></mrow><annotation encoding="application/x-tex">\int_{0}^{1} f(x) dx</annotation>""" +
                """</semantics></math></span><span class="katex-html" aria-hidden="true"><span class="base">""" +
                """<span class="strut" style="height:2.476em;vertical-align:-0.9119em;"></span><span class="mop">""" +
                """<span class="mop op-symbol large-op" style="margin-right:0.4445em;position:relative;top:-0.0011em;">∫""" +
                """</span><span class="msupsub"><span class="vlist-t vlist-t2"><span class="vlist-r">""" +
                """<span class="vlist" style="height:1.564em;">""" +
                """<span style="top:-1.7881em;margin-left:-0.4445em;margin-right:0.05em;">""" +
                """<span class="pstrut" style="height:2.7em;"></span><span class="sizing reset-size6 size3 mtight">""" +
                """<span class="mord mtight"><span class="mord mtight">0</span></span></span></span>""" +
                """<span style="top:-3.8129em;margin-right:0.05em;"><span class="pstrut" style="height:2.7em;"></span>""" +
                """<span class="sizing reset-size6 size3 mtight"><span class="mord mtight"><span class="mord mtight">1""" +
                "</span></span></span></span></span><span class=\"vlist-s\">\u200b</span></span><span class=\"vlist-r\">" +
                """<span class="vlist" style="height:0.9119em;"><span></span></span></span></span></span></span>""" +
                """<span class="mspace" style="margin-right:0.1667em;"></span>""" +
                """<span class="mord mathnormal" style="margin-right:0.1076em;">f</span><span class="mopen">(</span>""" +
                """<span class="mord mathnormal">x</span><span class="mclose">)</span><span class="mord mathnormal">d</span>""" +
                """<span class="mord mathnormal">x</span></span></span></span></span></p>""",
        ),
    ),
    ExampleGroup(
        R.string.help_group_table,
        Example(
            "| Snack | Left | Reason |\n| --- | ---: | :---: |\n| Cookies | 12 | Hidden too well |\n| Willpower | 0 | Went after the cookies |",
            "<table>\n<thead>\n<tr>\n<th>Snack</th>\n<th style=\"text-align: right;\">Left</th>\n" +
                "<th style=\"text-align: center;\">Reason</th>\n</tr>\n</thead>\n<tbody>\n<tr>\n<td>Cookies</td>\n" +
                "<td style=\"text-align: right;\">12</td>\n<td style=\"text-align: center;\">Hidden too well</td>\n</tr>\n<tr>\n" +
                "<td>Willpower</td>\n<td style=\"text-align: right;\">0</td>\n" +
                "<td style=\"text-align: center;\">Went after the cookies</td>\n</tr>\n</tbody>\n</table>",
            isWide = true,
        ),
        TimeExample,
    ),
    ExampleGroup(
        R.string.help_group_commands,
        Example("/me $ACTION", "<p>/me $ACTION</p>", isWide = true) {
            val open = LocalContentEnvironment.current.onOpenPerson
            with(ART_VANDELAY.user) { MeMessage(name, avatarUrl, it, Modifier.opensPerson()) { open(id, null) } }
        },
        Example(pollMessage(QUESTION, OPTIONS), isWide = true) { WorkingWidget(POLL) },
        Example(todoMessage(LIST, TASKS), isWide = true) { WorkingWidget(TODO) },
    ),
)
