package dev.ondt.zulix.ui.settings

import android.content.res.AssetManager
import android.util.Log
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.licenses.LicenseBlock
import dev.ondt.zulix.core.licenses.LicenseLine
import dev.ondt.zulix.core.licenses.LicenseSpan
import dev.ondt.zulix.core.licenses.LicensedComponent
import dev.ondt.zulix.core.licenses.formatLicenseFile
import dev.ondt.zulix.core.licenses.parseLicenseIndex
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.theme.SourceCode
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** The repository's licenses/ folder, which the build puts in the app's assets (app/build.gradle.kts). */
private const val FOLDER = "licenses"

private val Margin = 16.dp

private suspend fun AssetManager.licenseIndex(): List<LicensedComponent> = withContext(Dispatchers.IO) {
    parseLicenseIndex(open("$FOLDER/index.txt").bufferedReader().use { it.readText() })
}

/** The parts of the app that others made, with their licenses; a tap shows the full text. */
@Composable
fun LicensesScreen(onBack: () -> Unit, onOpen: (String) -> Unit) {
    val assets = LocalContext.current.assets
    val components by produceState(emptyList<LicensedComponent>()) { value = assets.licenseIndex() }
    LicensePage(stringResource(R.string.licenses), onBack) {
        items(components, key = { it.name }) { component ->
            Column(
                Modifier.fillMaxWidth().clickable { onOpen(component.name) }.heightIn(min = 64.dp)
                    .padding(horizontal = Margin, vertical = 10.dp),
            ) {
                Text(component.name, style = MaterialTheme.typography.bodyLarge)
                Text(component.license, style = MaterialTheme.typography.bodyMedium, color = ZulixTheme.colors.textMuted)
            }
        }
    }
}

/**
 * The texts of one component: its note, then each of its files. License texts are shown exactly as
 * written, line for line in a monospace font and never wrapped, sliding sideways together when wider
 * than the screen; Zulix's own documents are drawn from their Markdown. Each line is an item of its
 * own, so that the longest texts (the Play services notices are about 300 KB) scroll smoothly.
 */
@Composable
fun LicenseTextScreen(name: String, onBack: () -> Unit) {
    val assets = LocalContext.current.assets
    // Null while reading; a file that can't be read or laid out shows a line saying so, not a crash.
    val blocks by produceState<List<LicenseBlock>?>(null, name) {
        value = withContext(Dispatchers.IO) {
            try {
                val component = assets.licenseIndex().first { it.name == name }
                listOfNotNull(component.note?.let { LicenseBlock.Paragraph(listOf(LicenseLine(listOf(LicenseSpan(it))))) }) +
                    component.files.flatMap { file ->
                        formatLicenseFile(file, assets.open("$FOLDER/$file").bufferedReader().use { it.readText() })
                    }
            } catch (e: Exception) {
                Log.e("Licenses", "Couldn't show $name", e)
                listOf(LicenseBlock.Paragraph(listOf(LicenseLine(listOf(LicenseSpan(e.toString()))))))
            }
        }
    }
    val mono = MaterialTheme.typography.bodySmall.copy(fontFamily = SourceCode, fontSize = 12.sp, lineHeight = 17.sp)
    // Source Code Pro's characters are all 0.6 em wide.
    val charWidth = with(LocalDensity.current) { (mono.fontSize * 0.6f).toPx() }
    val margin = with(LocalDensity.current) { Margin.toPx() }
    val sideways = rememberSideways()
    LicensePage(name, onBack, Modifier.sideways(sideways)) {
        blocks.orEmpty().forEach { block ->
            when (block) {
                is LicenseBlock.Heading -> item {
                    Text(spans(block.spans),
                        Modifier.fillMaxWidth().padding(start = Margin, end = Margin, top = 20.dp, bottom = 4.dp),
                        style = if (block.level == 1) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold)
                }
                is LicenseBlock.Paragraph -> item { Paragraph(block) }
                // A character or two to spare, for any wider than the rest.
                is LicenseBlock.Preformatted -> preformatted(block,
                    charWidth * ((block.lines.maxOfOrNull { it.length } ?: 0) + 2) + 2 * margin, mono, sideways)
            }
        }
    }
}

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

@Composable
private fun Paragraph(block: LicenseBlock.Paragraph) = Column(Modifier.fillMaxWidth().padding(horizontal = Margin, vertical = 6.dp)) {
    val style = MaterialTheme.typography.bodyMedium
    for (line in block.lines) {
        if (line.isBullet) Row {
            Text("•", Modifier.width(16.dp), style = style)
            Text(spans(line.spans), Modifier.weight(1f), style = style)
        } else Text(spans(line.spans), style = style)
    }
}

/** The lines of [block], [width] pixels wide with margins, slid sideways together by [sideways]. */
private fun LazyListScope.preformatted(block: LicenseBlock.Preformatted, width: Float, style: TextStyle, sideways: Sideways) {
    item {
        // The list's scrollable goes as far as the widest text on the screen needs.
        LaunchedEffect(width) { if (width > sideways.widest) sideways.widest = width }
        Box(Modifier.padding(top = 6.dp))
    }
    items(block.lines.size) { index ->
        Text(block.lines[index],
            Modifier.fillMaxWidth().clipToBounds().layout { measurable, constraints ->
                // The line at its own width, never wrapped, moved left by the shared offset.
                val placeable = measurable.measure(Constraints(minHeight = constraints.minHeight, maxHeight = constraints.maxHeight))
                layout(constraints.maxWidth, placeable.height) {
                    val shift = sideways.offset.coerceAtMost((width - constraints.maxWidth).coerceAtLeast(0f))
                    placeable.placeRelative(-shift.roundToInt(), 0)
                }
            }.padding(horizontal = Margin),
            style = style, softWrap = false, maxLines = 1)
    }
    item { Box(Modifier.padding(bottom = 6.dp)) }
}

@Composable
private fun spans(spans: List<LicenseSpan>): AnnotatedString = buildAnnotatedString {
    for (span in spans) when {
        span.isBold -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(span.text) }
        span.isCode -> withStyle(SpanStyle(fontFamily = SourceCode, fontSize = 0.9.em)) { append(span.text) }
        else -> append(span.text)
    }
}

/** A top bar with a back arrow, like Settings' pages, over a list that scrolls by itself. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LicensePage(
    title: String, onBack: () -> Unit, modifier: Modifier = Modifier, content: LazyListScope.() -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(title = { Text(title) },
                navigationIcon = { AppIconButton(R.drawable.ic_arrow_left, stringResource(R.string.back), onBack) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = ZulixTheme.colors.navigation))
        },
        containerColor = ZulixTheme.colors.background,
    ) { padding ->
        LazyColumn(modifier.fillMaxSize(), contentPadding = padding, content = content)
    }
}
