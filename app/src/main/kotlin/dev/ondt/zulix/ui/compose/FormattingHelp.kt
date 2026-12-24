package dev.ondt.zulix.ui.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.model.Emojiset
import dev.ondt.zulix.data.EmojiImages
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.content.ContentDirectory
import dev.ondt.zulix.ui.content.ContentEnvironment
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.person.MadeUpPerson
import dev.ondt.zulix.ui.theme.SourceCode
import dev.ondt.zulix.ui.theme.messageTextStyle

/** What you can type in a message, and how it looks once sent. [onOpenPerson] shows the card of the person in the examples. */
@Composable
fun FormattingHelpScreen(onBack: () -> Unit, onOpenPerson: (MadeUpPerson) -> Unit) {
    val list = rememberLazyListState()
    CompositionLocalProvider(LocalContentEnvironment provides rememberExampleEnvironment(onOpenPerson)) {
        Scaffold(topBar = { PageTopBar(stringResource(R.string.help_title), onBack) }) { padding ->
            val bars = padding.behindGestureBar()
            LazyColumn(
                Modifier.padding(bars).fillMaxSize(),
                list,
                PaddingValues(top = 4.dp, bottom = padding.bottomBehind(bars) + 4.dp),
            ) {
                groupItems(EXAMPLES) { example, shapes -> GroupRow(shapes = shapes) { ExampleRow(example) } }
            }
        }
    }
}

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

@Composable
private fun ExampleRow(example: Example) {
    if (example.isWide || isLargeFont()) {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Typed(example)
            Result(example)
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Typed(example) }
            Box(Modifier.weight(1f)) { Result(example) }
        }
    }
}

@Composable
private fun Typed(example: Example) = Text(
    example.typed,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    fontFamily = SourceCode,
    style = MaterialTheme.typography.bodyMedium,
)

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
