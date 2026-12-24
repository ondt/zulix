package dev.ondt.zulix.ui.settings

import android.content.res.AssetManager
import android.util.Log
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.licenses.LicenseFile
import dev.ondt.zulix.core.licenses.LicensedComponent
import dev.ondt.zulix.core.licenses.formatLicenseFile
import dev.ondt.zulix.core.licenses.licenseAsset
import dev.ondt.zulix.core.licenses.parseLicenseIndex
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.content.MessageContentView
import dev.ondt.zulix.ui.theme.messageTextStyle
import dev.ondt.zulix.ui.theme.monospaceStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** The repository's licenses/ folder, which the build puts in the app's assets (app/build.gradle.kts). */
private const val FOLDER = "licenses"

private val Margin = 16.dp

/** The index once read. About reads it ahead ([ReadLicenseIndexAhead]), so that Licenses opens with its list. */
@Volatile
private var readIndex: List<LicensedComponent>? = null

private suspend fun AssetManager.licenseIndex(): List<LicensedComponent> = readIndex ?: withContext(Dispatchers.IO) {
    parseLicenseIndex(open("$FOLDER/index.txt").bufferedReader().use { it.readText() })
}.also { readIndex = it }

@Composable
fun ReadLicenseIndexAhead() {
    val assets = LocalContext.current.assets
    LaunchedEffect(assets) { assets.licenseIndex() }
}

/** Who made what, by kind: a heading and its paragraphs. */
private val Credits = listOf(
    R.string.credits_icons to R.array.credits_icons_texts,
    R.string.credits_fonts to R.array.credits_fonts_texts,
    R.string.credits_emoji to R.array.credits_emoji_texts,
    R.string.credits_math_and_code to R.array.credits_math_and_code_texts,
    R.string.credits_media to R.array.credits_media_texts,
)

/** The credits, then the parts of the app that others made, with their licenses; a tap shows the full text. */
@Composable
fun LicensesScreen(onBack: () -> Unit, onOpen: (String) -> Unit) {
    val assets = LocalContext.current.assets
    val components by produceState(readIndex.orEmpty()) { value = assets.licenseIndex() }
    LicensePage(stringResource(R.string.licenses), onBack) {
        item { GroupNote(stringResource(R.string.credits_independent)) }
        items(Credits) { (heading, texts) ->
            Column {
                GroupHeading(stringResource(heading))
                stringArrayResource(texts).forEach { GroupNote(it) }
            }
        }
        item { GroupHeading(stringResource(R.string.licenses_texts)) }
        groupItems(components, key = { it.name }) { component, shapes ->
            GroupRow(component.name, summary = component.license, onClick = { onOpen(component.name) }, shapes = shapes)
        }
    }
}

/**
 * The texts of one component: its note, then each of its files. License texts are shown exactly as
 * written, line for line in a monospace font and never wrapped, sliding sideways together when wider
 * than the screen; each line is an item of its own, so that the longest texts (the Play services
 * notices are about 300 KB) scroll smoothly. Zulix's own documents are drawn as messages are, from the
 * HTML the build makes of their Markdown; its NOTICE, and a font's notice above its OFL text, are
 * shown as a note is.
 */
@Composable
fun LicenseTextScreen(name: String, onBack: () -> Unit) {
    val assets = LocalContext.current.assets
    // Null while reading; a file that can't be read or laid out shows the error, not a crash.
    val texts by produceState<LicenseTexts?>(null, name) {
        value = withContext(Dispatchers.IO) {
            try {
                val component = assets.licenseIndex().first { it.name == name }
                LicenseTexts(
                    component.note,
                    component.files.flatMap { file ->
                        formatLicenseFile(file, assets.open("$FOLDER/${licenseAsset(file)}").bufferedReader().use { it.readText() })
                    },
                )
            } catch (e: Exception) {
                Log.e("Licenses", "Couldn't show $name", e)
                LicenseTexts(e.toString(), emptyList())
            }
        }
    }
    val mono = monospaceStyle
    // Source Code Pro's characters are all 0.6 em wide.
    val charWidth = with(LocalDensity.current) { (mono.fontSize * 0.6f).toPx() }
    val margin = with(LocalDensity.current) { Margin.toPx() }
    val messageStyle = messageTextStyle.copy(color = MaterialTheme.colorScheme.onSurface)
    val sideways = rememberSideways()
    LicensePage(name, onBack, Modifier.sideways(sideways)) {
        texts?.note?.let { note -> item { Note(note) } }
        texts?.files.orEmpty().forEach { file ->
            when (file) {
                is LicenseFile.Note -> item { Note(file.text) }

                is LicenseFile.Document -> item {
                    CompositionLocalProvider(LocalTextStyle provides messageStyle) {
                        MessageContentView(file.content, Modifier.fillMaxWidth().padding(horizontal = Margin, vertical = 8.dp))
                    }
                }

                // A character or two to spare, for any wider than the rest.
                is LicenseFile.Verbatim -> verbatim(
                    file,
                    charWidth * ((file.lines.maxOfOrNull { it.length } ?: 0) + 2) + 2 * margin,
                    mono,
                    sideways,
                )
            }
        }
    }
}

/** A note of the index's, Zulix's NOTICE or a font's notice: plain text in the screen's font. */
@Composable
private fun Note(text: String) =
    Text(text, Modifier.fillMaxWidth().padding(horizontal = Margin, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)

private class LicenseTexts(val note: String?, val files: List<LicenseFile>)

/**
 * How far license texts are slid sideways, shared by all their lines: one scrollable on the list,
 * which each line follows as it's placed, up to its own text's width.
 */
private class Sideways {
    var offset by mutableFloatStateOf(0f)
    var viewport by mutableIntStateOf(0)

    /** The widest text's width, in pixels, with its margins. */
    var widest by mutableFloatStateOf(0f)
    val scrollable = ScrollableState { delta ->
        val before = offset
        offset = (offset - delta).coerceIn(0f, (widest - viewport).coerceAtLeast(0f))
        before - offset
    }
}

@Composable
private fun rememberSideways() = remember { Sideways() }

private fun Modifier.sideways(sideways: Sideways) =
    onSizeChanged { sideways.viewport = it.width }.scrollable(sideways.scrollable, Orientation.Horizontal)

/** The lines of [file], [width] pixels wide with margins, slid sideways together by [sideways]. */
private fun LazyListScope.verbatim(file: LicenseFile.Verbatim, width: Float, style: TextStyle, sideways: Sideways) {
    item {
        // The list's scrollable goes as far as the widest text on the screen needs.
        LaunchedEffect(width) { if (width > sideways.widest) sideways.widest = width }
        Box(Modifier.padding(top = 6.dp))
    }
    items(file.lines.size) { index ->
        Text(
            file.lines[index],
            Modifier.fillMaxWidth().clipToBounds().layout { measurable, constraints ->
                // The line at its own width, never wrapped, moved left by the shared offset.
                val placeable = measurable.measure(Constraints(minHeight = constraints.minHeight, maxHeight = constraints.maxHeight))
                layout(constraints.maxWidth, placeable.height) {
                    val shift = sideways.offset.coerceAtMost((width - constraints.maxWidth).coerceAtLeast(0f))
                    placeable.placeRelative(-shift.roundToInt(), 0)
                }
            }.padding(horizontal = Margin),
            style = style,
            softWrap = false,
            maxLines = 1,
        )
    }
    item { Box(Modifier.padding(bottom = 6.dp)) }
}

/** A top bar with a back arrow, like Settings' pages, over a list that scrolls by itself. */
@Composable
private fun LicensePage(title: String, onBack: () -> Unit, modifier: Modifier = Modifier, content: LazyListScope.() -> Unit) {
    val list = rememberLazyListState()
    Scaffold(
        topBar = { PageTopBar(title, onBack) },
    ) { padding ->
        val bars = padding.behindGestureBar()
        LazyColumn(
            modifier.padding(bars).fillMaxSize(),
            list,
            PaddingValues(top = 4.dp, bottom = padding.bottomBehind(bars) + 4.dp),
            content = content,
        )
    }
}
