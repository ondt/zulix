package dev.ondt.zulix.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.model.Emojiset
import dev.ondt.zulix.data.EmojiImages
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.content.ContentDirectory
import dev.ondt.zulix.ui.content.ContentEnvironment
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.person.MadeUpPerson
import dev.ondt.zulix.ui.theme.messageTextStyle
import dev.ondt.zulix.ui.theme.monospaceStyle

/** What you can type in a message, and how it looks once sent. [onOpenPerson] shows the card of the person in the examples. */
@Composable
fun FormattingHelpScreen(onBack: () -> Unit, onOpenPerson: (MadeUpPerson) -> Unit) {
    val list = rememberLazyListState()
    val isLargeFont = isLargeFont()
    CompositionLocalProvider(LocalContentEnvironment provides rememberExampleEnvironment(onOpenPerson)) {
        Scaffold(topBar = { PageTopBar(stringResource(R.string.help_title), onBack) }) { padding ->
            val bars = padding.behindGestureBar()
            LazyColumn(
                Modifier.padding(bars).consumeWindowInsets(bars).fillMaxSize().imePadding(),
                list,
                PaddingValues(top = 4.dp, bottom = padding.bottomBehind(bars) + 4.dp),
            ) {
                EXAMPLE_GROUPS.forEach { group ->
                    item { GroupHeading(stringResource(group.title)) }
                    val rows = group.rows(isLargeFont)
                    itemsIndexed(rows, key = { _, row -> row.first().typed }) { index, row ->
                        Cards(
                            row,
                            Modifier.padding(horizontal = GroupMargin).padding(bottom = if (index == rows.lastIndex) GroupMargin else Gap),
                        )
                    }
                }
            }
        }
    }
}

/** Between cards. */
private val Gap = 6.dp

/** Nobody and nothing of the account's is in the examples, whatever IDs they have, and of the links only the web's open. */
@Composable
private fun rememberExampleEnvironment(onOpenPerson: (MadeUpPerson) -> Unit): ContentEnvironment {
    val open by rememberUpdatedState(onOpenPerson)
    val account = LocalContentEnvironment.current
    val context = LocalContext.current
    return remember(account, context) {
        ContentEnvironment(
            account.realmUrl,
            selfUserId = 0,
            account.use24HourTime,
            // Another set's pictures would come from the server.
            emojiset = account.emojiset.takeIf { it == Emojiset.TEXT || it in EmojiImages.bundled(context) } ?: Emojiset.GOOGLE,
            directory = ContentDirectory(channel = { id -> EXAMPLE_CHANNEL.takeIf { it.id == id } }),
            onOpenLink = { if (it.startsWith("https://")) account.onOpenLink(it) },
            onOpenPerson = { id, _ -> if (id == ART_VANDELAY.user.id) open(ART_VANDELAY) },
        )
    }
}

/** Two in a row, except wide ones and with large text. */
private fun ExampleGroup.rows(isLargeFont: Boolean): List<List<Example>> = buildList {
    val narrow = mutableListOf<Example>()
    for (example in examples) {
        if (example.isWide || isLargeFont) {
            add(listOf(example))
        } else {
            narrow += example
            if (narrow.size == 2) {
                add(narrow.toList())
                narrow.clear()
            }
        }
    }
    if (narrow.isNotEmpty()) add(narrow)
}

/**
 * A card for each of the [examples], side by side: what's typed on top, on a band, and what it looks like below it. The
 * bands are as high as each other, and so are the cards.
 */
@Composable
private fun Cards(examples: List<Example>, modifier: Modifier = Modifier) {
    val shape = MaterialTheme.shapes.medium
    val colors = MaterialTheme.colorScheme
    val shown = examples.map { it.current() }
    Layout(
        listOf(
            { shown.forEach { _ -> Box(Modifier.background(colors.surfaceContainer, shape)) } },
            {
                val band = shape.copy(bottomStart = CornerSize(0), bottomEnd = CornerSize(0))
                shown.forEachIndexed { index, example ->
                    Box(
                        Modifier.readIn(2 * index).background(colors.surfaceContainerHighest, band).padding(
                            horizontal = 12.dp,
                            vertical = 7.dp,
                        ),
                    ) {
                        Text(example.typed, color = colors.onSurface, style = monospaceStyle)
                    }
                }
            },
            {
                shown.forEachIndexed { index, example ->
                    Box(Modifier.readIn(2 * index + 1).padding(horizontal = 12.dp, vertical = 10.dp)) { Result(example) }
                }
            },
        ),
        modifier.semantics { isTraversalGroup = true },
    ) { (cards, typed, results), constraints ->
        val step = (constraints.maxWidth + Gap.roundToPx()) / examples.size
        val width = step - Gap.roundToPx()
        val bandHeight = typed.maxOf { it.minIntrinsicHeight(width) }
        val bands = typed.map { it.measure(Constraints.fixed(width, bandHeight)) }
        val looks = results.map { it.measure(Constraints.fixedWidth(width)) }
        val lookHeight = looks.maxOf { it.height }
        val height = bandHeight + lookHeight
        val backs = cards.map { it.measure(Constraints.fixed(width, height)) }
        layout(constraints.maxWidth, height) {
            examples.indices.forEach { index ->
                val x = index * step
                backs[index].placeRelative(x, 0)
                bands[index].placeRelative(x, 0)
                looks[index].placeRelative(x, bandHeight + (lookHeight - looks[index].height) / 2)
            }
        }
    }
}

/** For TalkBack, which would otherwise read the bands of a row before what's below them. */
private fun Modifier.readIn(place: Int) = semantics {
    isTraversalGroup = true
    traversalIndex = place.toFloat()
}

@Composable
private fun Result(example: Example) = Column {
    val content = remember(example) { parseMessageContent(example.html) }
    CompositionLocalProvider(LocalTextStyle provides messageTextStyle.copy(color = MaterialTheme.colorScheme.onSurface)) {
        example.view(content)
    }
    example.effect?.let {
        Text(stringResource(it), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}
