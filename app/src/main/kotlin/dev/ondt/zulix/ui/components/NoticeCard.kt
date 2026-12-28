package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R

/** Something to know or do, above everything else on a list or page. It has the margins and corners of a [Group]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NoticeCard(
    title: String,
    modifier: Modifier = Modifier,
    icon: (@Composable () -> Unit)? = null,
    /** With a cross for it. Without one it stays until what it's about is done. */
    onClose: (() -> Unit)? = null,
    /** At the end of the card, the main one last. */
    buttons: (@Composable () -> Unit)? = null,
    text: @Composable () -> Unit,
) = Card(
    modifier.fillMaxWidth().padding(start = GroupMargin, end = GroupMargin, bottom = GroupMargin),
    // Those of the groups below it.
    MaterialTheme.shapes.large,
    CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer),
) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Box {
        // The buttons have 4 dp of their own touch area below them.
        Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = if (buttons == null) 16.dp else 12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                icon?.invoke()
                Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                    Text(
                        title,
                        Modifier.padding(end = if (onClose == null) 0.dp else CrossRoom).semantics { heading() },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    CompositionLocalProvider(LocalContentColor provides quiet) {
                        ProvideTextStyle(MaterialTheme.typography.bodyMedium, text)
                    }
                }
            }
            if (buttons != null) {
                FlowRow(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(8.dp, Alignment.End)) { buttons() }
            }
        }
        if (onClose != null) {
            // Its icon is as far from the end as the text is from the start, and beside the middle of the title's first line.
            val top = with(LocalDensity.current) { 16.dp + MaterialTheme.typography.titleMedium.lineHeight.toDp() / 2 - 24.dp }
            AppIconButton(
                R.drawable.ic_symbol_close,
                stringResource(R.string.dismiss),
                onClose,
                Modifier.align(Alignment.TopEnd).padding(top = top, end = 4.dp),
                tint = quiet,
            )
        }
    }
}

/** Beside the title, up to the cross. */
private val CrossRoom = 32.dp
