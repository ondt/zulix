package dev.ondt.zulix.ui.feed

import android.content.ClipData
import android.content.Intent
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.CodePlaygrounds
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.LocalIsSelectable
import dev.ondt.zulix.ui.content.LocalMessageContext
import dev.ondt.zulix.ui.content.MessageContentView
import dev.ondt.zulix.ui.content.MessageContext
import dev.ondt.zulix.ui.content.SelectedPlace
import dev.ondt.zulix.ui.content.copiedText
import dev.ondt.zulix.ui.content.select
import dev.ondt.zulix.ui.content.selectable
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.filledButtonColors
import kotlinx.coroutines.launch

/** Whether there's text to select, rather than only pictures. */
val Message.hasSelectableText: Boolean
    get() = submessages.isNotEmpty() || content.blocks.any { it !is Block.Images && it !is Block.Media }

/**
 * [message] as the feed shows it, with its text to select, copy and share, which a long press in
 * the feed can't do as it opens the menu. Looks like [SourceSheet]. A poll or a to-do list is its
 * [text], as "Copy text" copies it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectTextSheet(message: Message, text: String, onDismiss: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val selection = remember { SelectionState() }
    // What's selected, to select it again when the screen turns or the theme or text size changes.
    var selectedStart by rememberSaveable { mutableIntStateOf(0) }
    var selectedText by rememberSaveable { mutableStateOf("") }
    fun close(first: suspend () -> Unit = {}) {
        scope.launch {
            first()
            sheet.hide()
            onDismiss()
        }
    }
    AppBottomSheet(onDismiss, sheet) {
        Text(
            stringResource(R.string.action_select_text),
            Modifier.padding(horizontal = 20.dp).semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            color = ZulixTheme.colors.textStrong,
        )
        Text(
            stringResource(R.string.select_text_hint),
            Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp),
            style = MaterialTheme.typography.bodySmall,
            color = ZulixTheme.colors.textMuted,
        )
        HorizontalDivider(color = ZulixTheme.colors.divider)
        val context = LocalContext.current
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
            CompositionLocalProvider(LocalClipboard provides selectionClipboard) {
                SelectionContainer(
                    selection,
                    Modifier.appendTextContextMenuComponents {
                        if (selection.selectedTexts.isEmpty()) return@appendTextContextMenuComponents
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
                                LocalIsSelectable provides true,
                                LocalTextStyle provides MaterialTheme.typography.bodyLarge.copy(color = ZulixTheme.colors.text),
                            ) {
                                val place = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)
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
        // In the sheet's content, so that it ends before a closing window clears the selection.
        LaunchedEffect(selection) {
            if (selectedText.isNotEmpty()) {
                while (selection.getSelectableTexts().isEmpty()) withFrameNanos {}
                selection.select(SelectedPlace(selectedStart, selectedText))
            }
            snapshotFlow { selection.selectedTexts }.collect {
                val place = SelectedPlace.of(selection)
                selectedStart = place?.start ?: 0
                selectedText = place?.text.orEmpty()
            }
        }
        HorizontalDivider(color = ZulixTheme.colors.divider)
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            TextButton({ close() }) { Text(stringResource(R.string.close)) }
            Button(
                { close(::copySelected) },
                enabled = selection.selectedTexts.isNotEmpty(),
                colors = filledButtonColors(),
            ) { Text(stringResource(R.string.source_copy)) }
        }
    }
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

private data object ShareKey
