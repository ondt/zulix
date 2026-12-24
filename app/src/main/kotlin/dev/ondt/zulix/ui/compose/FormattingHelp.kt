package dev.ondt.zulix.ui.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.content.MessageContentView
import dev.ondt.zulix.ui.settings.SettingsPage
import dev.ondt.zulix.ui.theme.SourceCode
import dev.ondt.zulix.ui.theme.messageTextStyle

/** What's [typed], and as the server would send what comes out, [html], or in words what it does. */
private class Example(val typed: String, val html: String? = null, val effect: Int? = null)

/** Those of the web app (info_overlay.ts markdown_help_rows). */
private val EXAMPLES = listOf(
    Example("**bold**", "<p><strong>bold</strong></p>"),
    Example("*italic*", "<p><em>italic</em></p>"),
    Example("~~strikethrough~~", "<p><del>strikethrough</del></p>"),
    Example("`code`", "<p><code>code</code></p>"),
    Example("[Zulip](https://zulip.com)", """<p><a href="https://zulip.com">Zulip</a></p>"""),
    Example("#**design**", effect = R.string.help_channel),
    Example("#**design>icons**", effect = R.string.help_topic),
    Example("@**Mei Tan**", """<p><span class="user-mention">@Mei Tan</span></p>""", R.string.help_mention),
    Example("@_**Mei Tan**", """<p><span class="user-mention silent">Mei Tan</span></p>""", R.string.help_silent),
    Example("@*support*", """<p><span class="user-group-mention">@support</span></p>""", R.string.help_group),
    Example("@**all**", effect = R.string.help_all),
    Example(":tada:", """<p><span aria-label="tada" class="emoji emoji-1f389" role="img" title="tada">:tada:</span></p>"""),
    Example("* milk\n* tea\n  * green tea", "<ul><li>milk</li><li>tea<ul><li>green tea</li></ul></li></ul>"),
    Example("1. milk\n1. tea", "<ol><li>milk</li><li>tea</li></ol>"),
    Example("> quote", "<blockquote><p>quote</p></blockquote>"),
    Example("```quote\nquoted block\n```", "<blockquote><p>quoted block</p></blockquote>"),
    Example(
        "```spoiler heading\nhidden text\n```",
        """<div class="spoiler-block"><div class="spoiler-header"><p>heading</p></div>""" +
            """<div class="spoiler-content" aria-hidden="true"><p>hidden text</p></div></div>""",
    ),
    Example(
        "```python\nprint(\"Hi\")\n```",
        """<div class="codehilite" data-code-language="Python"><pre><span></span><code><span class="nb">print</span>""" +
            """<span class="p">(</span><span class="s2">"Hi"</span><span class="p">)</span></code></pre></div>""",
    ),
    Example("$$ x^2 $$", effect = R.string.help_math),
    Example("```math\nx^2\n```", effect = R.string.help_math_block),
    Example("/me is on the train", effect = R.string.help_me),
    Example("/poll Lunch?\nSoup\nPizza", effect = R.string.suggest_poll),
    Example("/todo Today\nBuy milk", effect = R.string.suggest_todo),
    Example("<time:2026-05-28T13:30:00+02:00>", """<p><time datetime="2026-05-28T11:30:00Z">2026-05-28T13:30:00+02:00</time></p>"""),
    Example("---", "<hr>"),
)

@Composable
fun FormattingHelpScreen(onBack: () -> Unit) = SettingsPage(stringResource(R.string.help_title), onBack) {
    val style = messageTextStyle.copy(color = MaterialTheme.colorScheme.onSurface)
    Group {
        for (example in EXAMPLES) {
            GroupRow {
                val typed = @Composable {
                    Text(
                        example.typed,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontFamily = SourceCode,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                val result = @Composable {
                    Column {
                        example.html?.let { html ->
                            val content = remember { parseMessageContent(html) }
                            CompositionLocalProvider(LocalTextStyle provides style) { MessageContentView(content) }
                        }
                        example.effect?.let {
                            Text(
                                stringResource(it),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
                if (isLargeFont()) {
                    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
                        typed()
                        result()
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { typed() }
                        Box(Modifier.weight(1f)) { result() }
                    }
                }
            }
        }
    }
    GroupNote(stringResource(R.string.help_tables))
}
