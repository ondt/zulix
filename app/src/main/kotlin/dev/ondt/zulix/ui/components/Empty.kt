package dev.ondt.zulix.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R

/**
 * A page with nothing on it, and what to do about it. It scrolls, for small screens and large text. It's in the middle, or
 * [isAtTop] where filters above it are the reason: there it would be easy to miss above the keyboard.
 */
@Composable
fun EmptyState(
    @DrawableRes icon: Int,
    title: String,
    modifier: Modifier = Modifier,
    text: String? = null,
    action: String? = null,
    onAction: () -> Unit = {},
    secondAction: String? = null,
    onSecondAction: () -> Unit = {},
    bottomPadding: Dp = 0.dp,
    isAtTop: Boolean = false,
) = Column(
    modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = bottomPadding),
    verticalArrangement = if (isAtTop) Arrangement.Top else Arrangement.Center,
) {
    EmptyMessage(
        icon,
        title,
        text = text,
        action = action,
        onAction = onAction,
        secondAction = secondAction,
        onSecondAction = onSecondAction,
        isAlone = true,
    )
}

/** The same where something else scrolls. In a lazy list it's an [emptyItem]. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
fun EmptyMessage(
    @DrawableRes icon: Int,
    title: String,
    modifier: Modifier = Modifier,
    text: String? = null,
    action: String? = null,
    onAction: () -> Unit = {},
    /** A quieter one, below [action]. */
    secondAction: String? = null,
    onSecondAction: () -> Unit = {},
    bottomPadding: Dp = 32.dp,
    /** Nothing but a top bar takes height from it. */
    isAlone: Boolean = false,
) {
    val isShort = LocalConfiguration.current.screenHeightDp < 480
    val hasActions = action != null || secondAction != null
    val hasKeyboard = WindowInsets.isImeVisible
    // In landscape, the keyboard or large text leaves no room for one below the other.
    val isBeside = isShort && (hasKeyboard || (!isAlone && (text != null || hasActions) && LocalDensity.current.fontScale > 1.2f))
    // Between the picture and a button, it keeps the same distance from both.
    val isCentered = !isBeside || hasActions
    val align = if (isCentered) TextAlign.Center else TextAlign.Start
    val picture = @Composable { AppIcon(icon, size = 48.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    val words = @Composable {
        // Lines of about the same length, so that no single word is left for the last one.
        Text(title, style = MaterialTheme.typography.titleMedium.copy(lineBreak = LineBreak.Heading), textAlign = align)
        if (text != null) {
            Text(
                text,
                // Short lines read better in the middle, but each takes height.
                if (isShort) Modifier else Modifier.widthIn(max = 280.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium.copy(lineBreak = LineBreak.Heading),
                textAlign = align,
            )
        }
    }
    val actions = @Composable { modifier: Modifier ->
        // Tonal, as the screen's main action is its floating button.
        if (action != null) FilledTonalButton(onAction, ButtonDefaults.shapes(), modifier) { Text(action) }
        if (secondAction != null) TextAction(secondAction, onSecondAction)
    }
    if (isBeside) {
        // The text in the middle, with the picture and the button at its sides.
        Row(
            modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = if (hasKeyboard) 4.dp else 16.dp),
            Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
            Alignment.CenterVertically,
        ) {
            picture()
            Column(
                // A text with several lines takes all of the width, which would push the others away from it.
                Modifier.weight(1f, fill = false).widthIn(max = 480.dp),
                Arrangement.spacedBy(4.dp),
                if (isCentered) Alignment.CenterHorizontally else Alignment.Start,
            ) { words() }
            if (hasActions) Column(horizontalAlignment = Alignment.CenterHorizontally) { actions(Modifier) }
        }
    } else {
        val top = if (isShort) 16.dp else 32.dp
        Column(
            modifier.fillMaxWidth().padding(start = 32.dp, top = top, end = 32.dp, bottom = if (isShort) 8.dp else bottomPadding),
            Arrangement.spacedBy(8.dp),
            Alignment.CenterHorizontally,
        ) {
            picture()
            words()
            actions(Modifier.padding(top = 8.dp))
        }
    }
}

/**
 * In a list that a field or filters above it narrow. [title] is for what filters say better, [text] for what else is left out, with
 * the way there as its [action].
 */
@Composable
fun NoMatches(
    title: String = stringResource(R.string.no_matches),
    text: String? = null,
    action: String? = null,
    onAction: () -> Unit = {},
) {
    // What the filters hide is often listed right below.
    EmptyMessage(R.drawable.ic_symbol_filter_alt, title, text = text, action = action, onAction = onAction, bottomPadding = 12.dp)
}

/** In place of a list's rows: an [EmptyMessage] in the middle of the room left in an [EmptyAwareColumn], or [isAtTop] as in [EmptyState]. */
internal fun LazyListScope.emptyItem(isAtTop: Boolean = false, content: @Composable LazyItemScope.() -> Unit) =
    item(key = "empty", contentType = if (isAtTop) "empty" else EmptyPart.MESSAGE, content = content)

/** A note at the end of a list, which stays right below an [emptyItem] if there is one. With rows below that, both keep to the top. */
internal fun LazyListScope.itemBelowEmpty(key: Any, content: @Composable LazyItemScope.() -> Unit) =
    item(key = key, contentType = EmptyPart.NOTE, content = content)

private enum class EmptyPart { MESSAGE, NOTE }

/** A [LazyColumn] that has an [emptyItem] in the middle of the room left. */
@Composable
internal fun EmptyAwareColumn(
    modifier: Modifier,
    state: LazyListState,
    contentPadding: PaddingValues = PaddingValues(),
    content: LazyListScope.() -> Unit,
) {
    val arrangement = remember { EmptyArrangement() }
    LazyColumn(
        modifier,
        state,
        contentPadding,
        verticalArrangement = arrangement,
        content = remember(arrangement, content) { arrangement.watch(content) },
    )
}

/**
 * Puts an [emptyItem] in the middle of what the items above it leave free. A lazy list asks for it only if everything fits,
 * so otherwise it scrolls as usual. The list's content has to go through [watch], which finds the item before the layout.
 */
private class EmptyArrangement : Arrangement.Vertical {
    /** The first item that moves down, or -1. */
    private var first = -1

    fun watch(content: LazyListScope.() -> Unit): LazyListScope.() -> Unit = {
        val watched = Watched(this)
        watched.content()
        first = watched.empty
    }

    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        val free = (totalSize - sizes.sum()).coerceAtLeast(0)
        var top = 0
        for (index in sizes.indices) {
            if (index == first) top += free / 2
            outPositions[index] = top
            top += sizes[index]
        }
    }

    private class Watched(private val scope: LazyListScope) : LazyListScope by scope {
        var empty = -1
            private set
        private var count = 0

        private fun add(type: Any?) {
            if (type == EmptyPart.MESSAGE) {
                empty = count
            } else if (type != EmptyPart.NOTE) {
                empty = -1
            }
            count++
        }

        override fun item(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) {
            add(contentType)
            scope.item(key, contentType, content)
        }

        override fun items(
            count: Int,
            key: ((index: Int) -> Any)?,
            contentType: (index: Int) -> Any?,
            itemContent: @Composable LazyItemScope.(index: Int) -> Unit,
        ) {
            repeat(count) { add(contentType(it)) }
            scope.items(count, key, contentType, itemContent)
        }

        override fun stickyHeader(key: Any?, contentType: Any?, content: @Composable LazyItemScope.(Int) -> Unit) {
            add(contentType)
            scope.stickyHeader(key, contentType, content)
        }
    }
}
