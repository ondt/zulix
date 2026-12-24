package dev.ondt.zulix.ui.feed

import android.content.ClipData
import android.content.Intent
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuData
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.compose.contentMarkdown
import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.CodePlaygrounds
import dev.ondt.zulix.core.content.selected
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.MainButton
import dev.ondt.zulix.ui.components.SheetButtons
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.isLastSheetStep
import dev.ondt.zulix.ui.components.isSheetStepOpen
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberSheetArrival
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.LocalMessageContext
import dev.ondt.zulix.ui.content.LocalSelectable
import dev.ondt.zulix.ui.content.MessageContentView
import dev.ondt.zulix.ui.content.MessageContext
import dev.ondt.zulix.ui.content.SelectableTexts
import dev.ondt.zulix.ui.content.SelectedPlace
import dev.ondt.zulix.ui.content.copiedText
import dev.ondt.zulix.ui.content.select
import dev.ondt.zulix.ui.content.selectable
import dev.ondt.zulix.ui.theme.messageTextStyle
import kotlinx.coroutines.launch

/** Whether there's text to select, rather than only pictures. */
val Message.hasSelectableText: Boolean
    get() = submessages.isNotEmpty() || content.blocks.any { it !is Block.Images && it !is Block.Media }

/**
 * [message] as the feed shows it, with its text to select, copy and share, which a long press in the feed can't do as it
 * opens the menu. What's selected can be quoted and forwarded alone, too. Looks like [SourceSheet]. A poll or a to-do list
 * is its [text], as "Copy text" copies it. Without [onForward] it's only for quoting a part of the message.
 * [forwarding] is the step that asks where a part goes, once there is one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectTextSheet(
    message: Message,
    text: String,
    realm: RealmState,
    /** Quotes this Markdown of it. */
    onQuote: (String) -> Unit,
    onForward: ((String) -> Unit)?,
    onDismiss: () -> Unit,
    forwarding: @Composable () -> Unit = {},
) {
    val isForQuoting = onForward == null
    val sheet = rememberFullSheetState()
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val selection = remember { SelectionState() }
    // What's selected, to select it again when the screen turns or the theme or text size changes.
    var selectedStart by rememberSaveable { mutableIntStateOf(0) }
    var selectedText by rememberSaveable { mutableStateOf("") }
    val title = stringResource(if (isForQuoting) R.string.action_quote_part else R.string.action_select_text)
    fun close(first: suspend () -> Unit = {}, then: () -> Unit = {}) {
        scope.launch {
            first()
            sheet.hide()
            onDismiss()
            then()
        }
    }
    val texts = remember { SelectableTexts() }
    val realmUrl = LocalContentEnvironment.current.realmUrl
    fun withPart(use: (String) -> Unit) {
        val parts = texts.selected(selection) ?: return
        val markdown = realm.contentMarkdown(message.content.blocks.selected(parts), realmUrl)
        // Of a poll or a website's preview, the text alone.
        val part = markdown.ifBlank { copiedText(selection.selectedTexts) }
        if (part.isNotBlank()) use(part)
    }
    fun quote() = withPart { close(then = { onQuote(it) }) }
    AppBottomSheet(onDismiss, sheet, title = title) {
        // Not once a step comes after this one: that takes the focus, which clears the selection, and it's to come back.
        val isShown = isSheetStepOpen()
        val isOpen = isShown && isLastSheetStep()
        // Compose never tells a selection of texts that they're back after they were out of sight. New ones it does.
        var timesShown by remember { mutableIntStateOf(0) }
        LaunchedEffect(isShown) { if (isShown) timesShown++ }
        val arrive = rememberSheetArrival()
        SheetTitle(AnnotatedString(title), below = { Text(stringResource(R.string.select_text_hint)) })
        val context = LocalContext.current
        val quoteLabel = stringResource(R.string.action_quote_short)
        val forward = stringResource(R.string.action_forward_short)
        val share = stringResource(R.string.select_text_share)
        val clipboard = LocalClipboard.current
        suspend fun copySelected() = clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, copiedText(selection.selectedTexts))))
        // For the toolbar's Copy, which would copy the characters as they are.
        val selectionClipboard = remember(clipboard, selection) {
            object : Clipboard by clipboard {
                override suspend fun setClipEntry(clipEntry: ClipEntry?) = copySelected()
            }
        }
        // Nothing here opens: a tap may be meant for the selection.
        val environment = LocalContentEnvironment.current
        val textOnly = remember(environment) {
            environment.copy(
                codePlaygrounds = CodePlaygrounds.NONE,
                onOpenLink = {},
                onOpenImage = {},
                onOpenInGallery = {},
                onOpenVideo = { _, _ -> },
                onPlayVideo = {},
            )
        }
        Box(Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(min = 96.dp)) {
            val container = @Composable {
                SelectionContainer(
                    selection,
                    Modifier.appendTextContextMenuComponents {
                        if (selection.selectedTexts.isEmpty()) return@appendTextContextMenuComponents
                        item(QuoteKey, quoteLabel) {
                            quote()
                            this.close()
                        }
                        if (onForward == null) return@appendTextContextMenuComponents
                        item(ForwardKey, forward) {
                            withPart(onForward)
                            this.close()
                        }
                        item(ShareKey, share) {
                            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(Intent.EXTRA_TEXT, copiedText(selection.selectedTexts))
                            context.startActivity(Intent.createChooser(send, null))
                            // The toolbar, not the sheet.
                            this.close()
                        }
                    },
                ) {
                    val normalSpec = LocalBringIntoViewSpec.current
                    val edge = with(LocalDensity.current) { SCROLL_EDGE.toPx() }
                    CompositionLocalProvider(LocalBringIntoViewSpec provides remember(scroll, edge) { EdgeScroll(scroll, edge) }) {
                        // Inside the container, whose drags are then measured from where the sheet
                        // stands, not the text: the selection follows the finger over the text scrolling by.
                        Box(Modifier.verticalScroll(scroll)) {
                            CompositionLocalProvider(
                                // Code and tables scroll sideways as they do elsewhere.
                                LocalBringIntoViewSpec provides normalSpec,
                                // The copy button of a code block has its own text to copy.
                                LocalClipboard provides clipboard,
                                LocalContentEnvironment provides textOnly,
                                LocalMessageContext provides MessageContext.of(message.flags, isMentionTinted = false),
                                LocalSelectable provides texts,
                                LocalTextStyle provides messageTextStyle.copy(color = MaterialTheme.colorScheme.onSurface),
                            ) {
                                val place = Modifier.fillMaxWidth().padding(horizontal = SheetMargin, vertical = 12.dp)
                                key(timesShown.coerceAtLeast(1)) {
                                    if (message.submessages.isEmpty()) {
                                        MessageContentView(message.content, place)
                                    } else {
                                        Text(AnnotatedString(text).selectable(), place)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            CompositionLocalProvider(LocalClipboard provides selectionClipboard) {
                if (isForQuoting) QuoteFirst(container) else container()
            }
        }
        // In the sheet's content, so that it ends before a closing window clears the selection. Its handles, in windows of
        // their own, don't fade out with the step.
        LaunchedEffect(selection, isOpen) {
            if (!isOpen) {
                selection.clear()
                return@LaunchedEffect
            }
            if (selectedText.isNotEmpty()) {
                arrive()
                while (selection.getSelectableTexts().isEmpty()) withFrameNanos {}
                selection.select(SelectedPlace(selectedStart, selectedText))
            }
            snapshotFlow { selection.selectedTexts }.collect {
                val place = SelectedPlace.of(selection)
                selectedStart = place?.start ?: 0
                selectedText = place?.text.orEmpty()
            }
        }
        val hasSelection = selection.selectedTexts.isNotEmpty() || selectedText.isNotEmpty()
        if (isForQuoting) {
            SheetButtons {
                TextAction(stringResource(R.string.cancel), onDismiss)
                MainButton(quoteLabel, ::quote, enabled = hasSelection)
            }
        } else {
            SheetButtons {
                TextAction(quoteLabel, ::quote, enabled = hasSelection)
                MainButton(stringResource(R.string.source_copy), { close(::copySelected) }, enabled = hasSelection)
            }
        }
        forwarding()
    }
}

/**
 * [content] with Quote as the first entry of the menu above a selection. Compose puts what's added after its own entries and
 * the ones of other apps, so this sorts them for the toolbar. Only a container has the platform's toolbar to pass them on to.
 */
@Composable
private fun QuoteFirst(content: @Composable () -> Unit) = SelectionContainer {
    val platform = LocalTextContextMenuToolbarProvider.current
    val sorted = remember(platform) {
        object : TextContextMenuProvider {
            override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
                val data = object : TextContextMenuDataProvider by dataProvider {
                    override fun data() = TextContextMenuData(dataProvider.data().components.sortedBy { it.key != QuoteKey })
                }
                platform?.showTextContextMenu(data)
            }
        }
    }
    CompositionLocalProvider(LocalTextContextMenuToolbarProvider provides sorted, content)
}

/**
 * Scrolls [scroll] while a selection is dragged within [edge] px of its top or bottom, by as much
 * as the finger is past that line at each move, so faster closer to the edge and beyond it. The
 * selection asks for this itself, but would only scroll once the finger has left the text. It asks
 * for no more than there is to scroll, since the sheet would take the rest and move.
 */
private class EdgeScroll(private val scroll: ScrollState, private val edge: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val margin = minOf(edge, containerSize / 4)
        val above = offset - margin
        val below = offset + size - (containerSize - margin)
        val distance = when {
            above < 0 && below > 0 -> 0f
            above < 0 -> above
            below > 0 -> below
            else -> 0f
        }
        // ScrollState keeps the fraction of a pixel that value is rounded by, so up to half a pixel less may be left.
        val up = (scroll.value - 0.5f).coerceAtLeast(0f)
        val down = (scroll.maxValue - scroll.value - 0.5f).coerceAtLeast(0f)
        return distance.coerceIn(-up, down)
    }
}

private val SCROLL_EDGE = 40.dp

private data object QuoteKey
private data object ForwardKey
private data object ShareKey
