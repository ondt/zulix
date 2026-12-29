package dev.ondt.zulix.ui.content

import android.content.Context
import android.content.Intent
import android.content.res.Resources
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.Image
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.content.MediaKind
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.content.name
import dev.ondt.zulix.core.content.plainText
import dev.ondt.zulix.core.content.resolveRealmUrl
import dev.ondt.zulix.core.content.sendsLoginTo
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.data.FileDownloads
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.rememberCopy
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberSheetCloser
import dev.ondt.zulix.ui.feed.EmojiView
import dev.ondt.zulix.ui.theme.SourceCode
import java.time.Instant

/** What in a message has a menu of its own when it's held. */
sealed interface Held

/** A link. The [address] is whole and works anywhere. [text] is null for a picture that has none. */
data class HeldLink(val address: String, val text: String?) : Held

/**
 * An uploaded file, or another site's picture or video. The [address] is the file's own, for people: it never says whose login to
 * use, as [url] does, from which the file is loaded. The [name] is empty for a picture or video that has none.
 */
data class HeldFile(val name: String, val address: String, val url: String, val isPicture: Boolean = false) : Held {
    /** As the media viewer calls it. */
    fun shownName(resources: Resources): String = name.ifEmpty { resources.getString(if (isPicture) R.string.image else R.string.video) }
}

/** A piece of code, with the [language] of a code block. */
data class HeldCode(val code: String, val language: String? = null) : Held

/** The source of a formula. */
data class HeldMath(val tex: String) : Held

/** A time, which opens the same with a tap. */
data class HeldTime(val at: Instant) : Held

/** An emoji, for its name, which the web app shows for the one you point at. [imageUrl] is a custom one's picture. */
data class HeldEmoji(val emoji: Emoji, val imageUrl: String? = null) : Held

internal fun ContentEnvironment.held(link: Inline.Link): Held {
    if (!isUpload(link.url)) return held(link.url, linkText(link))
    return file(link.url, linkText(link).ifBlank { resolveRealmUrl(realmUrl, link.url) })
}

internal fun ContentEnvironment.held(preview: Block.LinkPreview): Held = held(preview.url, preview.title)

/** A site's video, such as YouTube's, has no file. */
internal fun ContentEnvironment.held(image: Image): Held = when (image.kind) {
    MediaKind.IMAGE, MediaKind.VIDEO -> file(image.originalUrl, image.name, image.kind == MediaKind.IMAGE)
    MediaKind.YOUTUBE, MediaKind.EMBED_VIDEO -> held(image.originalUrl, "")
}

/** A picture that's gone, or that you may not see. */
internal fun ContentEnvironment.heldMissing(image: Image): Held = held(image.originalUrl, "")

internal fun ContentEnvironment.file(url: String, title: String, isPicture: Boolean = false): HeldFile {
    val address = resolveRealmUrl(realmUrl, url)
    return HeldFile(FileDownloads.nameIn(address) ?: title, address, absolute(url), isPicture)
}

private fun ContentEnvironment.isUpload(url: String): Boolean = sendsLoginTo(resolveRealmUrl(realmUrl, url), realmUrl)

private fun ContentEnvironment.held(url: String, text: String) = HeldLink(resolveRealmUrl(realmUrl, url), text.trim().ifEmpty { null })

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

/** What in [content] has a menu, in its order, but what's within a line of text comes last. */
internal fun ContentEnvironment.heldParts(content: MessageContent): List<Held> {
    val parts = mutableListOf<Held>()
    val small = mutableListOf<Held>()
    fun inlines(list: List<Inline>) {
        for (inline in list) {
            when (inline) {
                is Inline.Link -> {
                    if (inline.children.withoutPictures().isNotEmpty()) parts += held(inline)
                    pictures(inline.children).mapTo(parts) { held(it.image) }
                }

                is Inline.Styled -> inlines(inline.children)

                is Inline.Picture -> parts += held(inline.image)

                is Inline.Code -> small += HeldCode(inline.text)

                is Inline.Math -> small += HeldMath(inline.tex)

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
                is Block.LinkPreview -> if (block.title.isNotEmpty()) parts += held(block)
                is Block.Tweet -> inlines(block.text)
                is Block.Images -> block.images.mapTo(parts) { held(it) }
                is Block.Code -> parts += HeldCode(block.text, block.language)
                is Block.MathBlock -> parts += HeldMath(block.tex)
                else -> {}
            }
        }
    }
    blocks(content.blocks)
    return parts + small
}

/** What TalkBack calls it. */
internal fun Held.spokenName(resources: Resources): String = when (this) {
    is HeldLink -> text ?: address
    is HeldFile -> shownName(resources)
    is HeldCode -> code.trim().lineSequence().first().take(LONGEST_SPOKEN)
    is HeldMath -> tex.trim().take(LONGEST_SPOKEN)
    is HeldTime -> at.toString()
    is HeldEmoji -> emoji.shownName
}

private const val LONGEST_SPOKEN = 60

/** As the web app's tooltip has it (markdown.ts make_emoji_span). */
private val Emoji.shownName get() = name.replace('_', ' ')

/** What a long press on [held] opens. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HoldMenuSheet(held: Held, onDismiss: () -> Unit) {
    val copy = rememberCopy()
    val context = LocalContext.current
    val environment = LocalContentEnvironment.current
    val title = when (held) {
        is HeldLink -> stringResource(R.string.link)
        is HeldFile -> held.shownName(LocalResources.current)
        is HeldCode -> stringResource(R.string.code)
        is HeldMath -> stringResource(R.string.math)
        is HeldTime -> Times.dateAndTime(held.at, environment.use24HourTime)
        is HeldEmoji -> held.emoji.shownName
    }
    AppBottomSheet(onDismiss, rememberFullSheetState(), title) {
        val close = rememberSheetCloser()

        @Composable
        fun Row(@StringRes label: Int, @DrawableRes icon: Int, run: () -> Unit) =
            GroupRow(stringResource(label), onClick = { close(run) }, icon = icon)

        // An address can be longer than the screen.
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).fillMaxWidth().padding(bottom = 4.dp)) {
            when (held) {
                is HeldLink -> {
                    Subject(held.address)
                    Group {
                        Row(R.string.link_copy_address, R.drawable.ic_symbol_link) { copy(held.address) }
                        if (held.text != null) Row(R.string.link_copy_text, R.drawable.ic_symbol_content_copy) { copy(held.text) }
                        Row(R.string.link_share, R.drawable.ic_symbol_share) {
                            shareLink(context, held.address)
                        }
                    }
                }

                is HeldFile -> {
                    Subject(title)
                    Group {
                        if (FileDownloads.canSave) {
                            Row(R.string.file_save, R.drawable.ic_symbol_download) { environment.onFile(held, FileAction.SAVE) }
                        }
                        Row(R.string.file_share, R.drawable.ic_symbol_share) { environment.onFile(held, FileAction.SHARE) }
                        if (held.isPicture) {
                            Row(R.string.file_copy_picture, R.drawable.ic_symbol_content_copy) { environment.onFile(held, FileAction.COPY) }
                        }
                        Row(R.string.link_copy, R.drawable.ic_symbol_link) { copy(held.address) }
                    }
                }

                is HeldCode -> {
                    Subject(held.code.trimEnd(), isCode = true)
                    Group {
                        Row(R.string.copy_code, R.drawable.ic_symbol_content_copy) { copy(held.code) }
                        // The code as the web app takes it from the page, with the newline the server ends it with.
                        environment.codePlaygrounds.forLanguage(held.language).forEach { playground ->
                            GroupRow(
                                stringResource(R.string.view_in_playground_named, playground.name),
                                onClick = { close { environment.onOpenLink(playground.url(held.code + "\n")) } },
                                icon = R.drawable.ic_symbol_open_in_new,
                            )
                        }
                    }
                }

                is HeldMath -> {
                    Subject(held.tex.trim(), isCode = true)
                    Group {
                        Row(R.string.math_copy, R.drawable.ic_symbol_content_copy) { copy(held.tex) }
                    }
                }

                is HeldTime -> {
                    Subject(title)
                    Text(
                        stringResource(R.string.time_everyone) + "\n" + stringResource(R.string.time_zone, Times.zone(held.at)),
                        Modifier.padding(horizontal = SheetMargin).padding(bottom = 12.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Group { Row(R.string.action_copy, R.drawable.ic_symbol_content_copy) { copy(title) } }
                }

                is HeldEmoji -> {
                    val code = ":${held.emoji.name}:"
                    EmojiSubject(held, title, code)
                    Group { Row(R.string.emoji_copy_code, R.drawable.ic_symbol_content_copy) { copy(code) } }
                }
            }
        }
    }
}

/** Asks which app gets the link. */
internal fun shareLink(context: Context, address: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, address)
    context.startActivity(Intent.createChooser(send, null))
}

/** The emoji large, with its name and what's typed for it. */
@Composable
private fun EmojiSubject(held: HeldEmoji, name: String, code: String) = Row(
    Modifier.padding(horizontal = SheetMargin).padding(bottom = 16.dp).semantics(mergeDescendants = true) { heading() },
    Arrangement.spacedBy(16.dp),
    Alignment.CenterVertically,
) {
    val environment = LocalContentEnvironment.current
    val urls = held.imageUrl?.let { listOf(environment.absolute(it)) } ?: environment.emojiUrls(held.emoji.code)
    EmojiView(held.emoji, urls, 56.dp)
    Column {
        Text(name, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleLarge)
        Text(code, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

/** What the menu is about: an address or a name whole, code and formulas with their first lines. */
@Composable
private fun Subject(text: String, isCode: Boolean = false) {
    val style = MaterialTheme.typography.run { if (isCode) bodyMedium.copy(fontFamily = SourceCode) else bodyLarge }
    Text(
        text,
        Modifier.padding(horizontal = SheetMargin).padding(bottom = 12.dp).semantics { heading() },
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = if (isCode) 3 else Int.MAX_VALUE,
        overflow = TextOverflow.Ellipsis,
        style = style.copy(textDirection = TextDirection.Ltr),
    )
}
