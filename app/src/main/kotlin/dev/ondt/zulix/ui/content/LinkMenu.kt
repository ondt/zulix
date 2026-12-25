package dev.ondt.zulix.ui.content

import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.content.plainText
import dev.ondt.zulix.core.content.resolveRealmUrl
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.PlainRow
import dev.ondt.zulix.ui.components.SheetDivider
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.rememberCopy
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberSheetCloser

/**
 * A link in a message, for its menu. The [address] is whole and works anywhere: for an upload it's the file's own, never the
 * short-lived one that opens it without a login.
 */
data class HeldLink(val address: String, val text: String)

internal fun ContentEnvironment.held(link: Inline.Link) = held(link.url, linkText(link))

internal fun ContentEnvironment.held(preview: Block.LinkPreview) = held(preview.url, preview.title)

private fun ContentEnvironment.held(url: String, text: String) = HeldLink(resolveRealmUrl(realmUrl, url), text.trim())

/** As it reads in the message, see [InlineText]: links to channels have the channel's current name. */
private fun ContentEnvironment.linkText(link: Inline.Link): String {
    val target = link.channel ?: return link.children.withoutPictures().plainText()
    val channel = directory.channel(target.channelId) ?: return link.children.withoutPictures().plainText()
    val topic = target.topic?.let { " > " + it.ifEmpty { directory.emptyTopicName } }.orEmpty()
    return "#" + channel.name + topic + if (target.isMessage) " @ 💬" else ""
}

private fun List<Inline>.withoutPictures(): List<Inline> = mapNotNull {
    when (it) {
        is Inline.Picture -> null
        is Inline.Styled -> it.copy(children = it.children.withoutPictures())
        else -> it
    }
}

/** The links in [content] that have a menu, in their order. */
internal fun ContentEnvironment.heldLinks(content: MessageContent): List<HeldLink> = buildList {
    fun inlines(list: List<Inline>) {
        for (inline in list) {
            when (inline) {
                is Inline.Link -> if (inline.children.withoutPictures().isNotEmpty()) add(held(inline))
                is Inline.Styled -> inlines(inline.children)
                else -> {}
            }
        }
    }
    fun blocks(list: List<Block>) {
        for (block in list) {
            when (block) {
                is Block.Paragraph -> inlines(block.inlines)
                is Block.Heading -> inlines(block.inlines)
                is Block.Quote -> blocks(block.blocks)
                is Block.ItemList -> block.items.forEach(::blocks)
                is Block.Spoiler -> blocks(block.header + block.content)
                is Block.Table -> (listOf(block.header) + block.rows).forEach { row -> row.forEach { inlines(it.inlines) } }
                is Block.LinkPreview -> if (block.title.isNotEmpty()) add(held(block))
                else -> {}
            }
        }
    }
    blocks(content.blocks)
}

/** What a long press on a link's text opens. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LinkMenuSheet(link: HeldLink, onDismiss: () -> Unit) {
    val copy = rememberCopy()
    val context = LocalContext.current
    AppBottomSheet(onDismiss, rememberFullSheetState(), title = stringResource(R.string.link)) {
        val close = rememberSheetCloser()
        // An address can be longer than the screen.
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).fillMaxWidth().padding(bottom = 8.dp)) {
            Text(
                link.address,
                Modifier.padding(horizontal = SheetMargin).padding(bottom = 12.dp).semantics { heading() },
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr),
            )
            SheetDivider()
            PlainRow(
                stringResource(R.string.link_copy_address),
                { close { copy(link.address) } },
                icon = R.drawable.ic_symbol_link,
            )
            PlainRow(
                stringResource(R.string.link_copy_text),
                { close { copy(link.text) } },
                icon = R.drawable.ic_symbol_content_copy,
            )
            PlainRow(
                stringResource(R.string.link_share),
                {
                    close {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link.address)
                        context.startActivity(Intent.createChooser(send, null))
                    }
                },
                icon = R.drawable.ic_symbol_share,
            )
        }
    }
}
