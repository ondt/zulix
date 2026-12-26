package dev.ondt.zulix.ui.compose

import android.icu.util.ULocale
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.GifApi
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.Gif
import dev.ondt.zulix.core.model.GifPage
import dev.ondt.zulix.core.model.GifSource
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.EmptyState
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.LoadingSpinner
import dev.ondt.zulix.ui.components.PillField
import dev.ondt.zulix.ui.components.SmallSpinner
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.home.loadingSemantics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.IOException
import kotlin.time.Duration.Companion.milliseconds

/** The sheet to choose a GIF from. It shows the popular ones until you search. */
@Stable
class GifPicker(private val source: GifSource, private val api: GifApi, private val language: String, private val scope: CoroutineScope) {
    val words = TextFieldState()
    val provider get() = source.provider

    /** Null until the first ones come. While others are being looked for, the ones before stay. */
    var gifs by mutableStateOf<List<Gif>?>(null)
        private set

    /** They're for other words than what's written by now. */
    var isFinding by mutableStateOf(false)
        private set
    var isLoadingMore by mutableStateOf(false)
        private set
    var hasFailed by mutableStateOf(false)
        private set
    var hasMoreFailed by mutableStateOf(false)
        private set

    /** Counts the searches that were answered. */
    var turn by mutableIntStateOf(0)
        private set

    private val region = ULocale.addLikelySubtags(ULocale.forLanguageTag(language)).country

    /** What [gifs] are for, null if there's nothing to show for it. */
    private var query: String? = null
    private var next: String? = null
    private var more: Job? = null
    private var attempt by mutableIntStateOf(0)

    private val finding = scope.launch {
        snapshotFlow { words.text.trim().toString() to attempt }.collectLatest { (words, _) ->
            isFinding = words != query
            if (!isFinding) return@collectLatest
            // Whoever is still typing isn't asking yet.
            if (words.isNotEmpty()) delay(TYPED_WITHIN)
            find(words)
        }
    }

    private suspend fun find(words: String) {
        more?.cancel()
        hasFailed = false
        hasMoreFailed = false
        val page = ask(words, null)
        query = words.takeIf { page != null }
        gifs = page?.gifs
        next = page?.next
        hasFailed = page == null
        isFinding = false
        turn++
    }

    /** Null if there's no answer. */
    private suspend fun ask(words: String, next: String?): GifPage? = try {
        api.find(source, words, next, language, region)
    } catch (_: IOException) {
        null
    } catch (_: ZulipException) {
        null
    }

    fun retry() {
        attempt++
    }

    fun loadMore() {
        val from = next ?: return
        val words = query ?: return
        if (isFinding || isLoadingMore) return
        isLoadingMore = true
        hasMoreFailed = false
        more = scope.launch {
            try {
                val page = ask(words, from)
                hasMoreFailed = page == null
                if (page != null) {
                    gifs = gifs.orEmpty() + page.gifs
                    next = page.next
                }
            } finally {
                isLoadingMore = false
            }
        }
    }

    fun close() {
        finding.cancel()
        more?.cancel()
    }

    private companion object {
        /** As in the web app (gif_picker_ui.ts). */
        val TYPED_WITHIN = 300.milliseconds
    }
}

/** What a GIF's place is at least as wide as. */
private val NarrowestGif = 104.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GifSheet(picker: GifPicker, onPick: (Gif) -> Unit, onDismiss: () -> Unit) {
    val sheet = rememberFullSheetState()
    val scope = rememberCoroutineScope()
    fun close() {
        picker.close()
        onDismiss()
    }
    AppBottomSheet(::close, sheet) {
        // As tall whatever is found, so that the field stays where it is.
        Column(Modifier.fillMaxHeight(0.8f)) {
            PillField(
                picker.words,
                stringResource(R.string.gif_search, picker.provider.title),
                stringResource(R.string.search_clear),
                isActive = picker.words.text.isNotEmpty(),
                Modifier.fillMaxWidth().padding(horizontal = GroupMargin).padding(bottom = 8.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            ) { AppIcon(R.drawable.ic_symbol_search) }
            Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                val gifs = picker.gifs
                when {
                    picker.hasFailed -> EmptyState(
                        R.drawable.ic_symbol_error,
                        stringResource(R.string.gif_failed),
                        action = stringResource(R.string.retry),
                        onAction = picker::retry,
                    )

                    gifs == null -> LoadingSpinner()

                    gifs.isEmpty() -> EmptyState(R.drawable.ic_symbol_gif_box, stringResource(R.string.gif_none))

                    else -> key(picker.turn) {
                        GifGrid(picker, gifs) { gif ->
                            if (sheet.targetValue == SheetValue.Hidden) return@GifGrid
                            // First, so that the keyboard comes back as the sheet goes.
                            onPick(gif)
                            scope.launch { sheet.hide() }.invokeOnCompletion { close() }
                        }
                    }
                }
            }
            // Each of them asks to be named.
            Text(
                stringResource(R.string.gif_powered_by, picker.provider.title),
                Modifier.align(Alignment.CenterHorizontally).padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun GifGrid(picker: GifPicker, gifs: List<Gif>, onPick: (Gif) -> Unit) {
    val grid = rememberLazyGridState()
    LaunchedEffect(grid) {
        // Less than what's on the screen now is left below it.
        snapshotFlow {
            val info = grid.layoutInfo
            val shown = info.visibleItemsInfo
            val isNearEnd = shown.isNotEmpty() && shown.last().index + shown.size >= info.totalItemsCount - 1
            // Counted, because one more page may still not be enough.
            Triple(isNearEnd, info.totalItemsCount, picker.isFinding)
        }.collect { (isNearEnd, _, isFinding) -> if (isNearEnd && !isFinding && !picker.hasMoreFailed) picker.loadMore() }
    }
    val nameless = stringResource(R.string.tool_gif)
    LazyVerticalGrid(
        GridCells.Adaptive(NarrowestGif),
        Modifier.fillMaxSize().alpha(if (picker.isFinding) 0.5f else 1f),
        grid,
        PaddingValues(horizontal = GroupMargin),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(gifs) { gif ->
            AsyncImage(
                gif.preview,
                contentDescription = gif.description.ifBlank { nameless },
                Modifier.fillMaxWidth().aspectRatio(4f / 3).clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .clickable(onClickLabel = stringResource(R.string.gif_insert), role = Role.Button) { onPick(gif) },
                contentScale = ContentScale.Crop,
            )
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Box(Modifier.fillMaxWidth(), Alignment.Center) {
                when {
                    picker.isLoadingMore -> SmallSpinner(Modifier.loadingSemantics().padding(12.dp))

                    picker.hasMoreFailed -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.gif_failed), style = MaterialTheme.typography.bodyMedium)
                        TextAction(stringResource(R.string.retry), picker::loadMore)
                    }
                }
            }
        }
    }
}
