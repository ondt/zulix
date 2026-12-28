package dev.ondt.zulix.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.notices.NoticePart
import dev.ondt.zulix.ui.notices.OpenNotice

/** What's behind the icon of the empty Inbox. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val EmptyInboxShape = MaterialShapes.Cookie9Sided

/** Nothing unread, with the [notice] above it. The web app's empty Inbox (inbox_no_unreads.hbs) has the same way out as a link. */
@Composable
internal fun InboxEmpty(notice: OpenNotice?, hidesMuted: Boolean, onView: () -> Unit, onRecent: () -> Unit) = BoxWithConstraints(
    Modifier.fillMaxSize().imePadding(),
) {
    // In landscape, one below the other would be taller than the screen.
    val isBeside = maxWidth > maxHeight && maxHeight < 320.dp
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight), LastInMiddle) {
        // One part also without a notice, so that the last one stays the last.
        Column { NoticePart(notice, Modifier.padding(top = 4.dp)) }
        NothingUnread(isBeside, hidesMuted, onView, onRecent)
    }
}

/** Puts the last part in the middle of what the ones above it leave free. */
private val LastInMiddle = object : Arrangement.Vertical {
    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        var top = 0
        for (index in sizes.indices) {
            if (index == sizes.lastIndex) top += (totalSize - top - sizes[index]).coerceAtLeast(0) / 2
            outPositions[index] = top
            top += sizes[index]
        }
    }
}

@Composable
private fun NothingUnread(isBeside: Boolean, hidesMuted: Boolean, onView: () -> Unit, onRecent: () -> Unit) = Column(
    Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 16.dp),
    Arrangement.spacedBy(12.dp),
    Alignment.CenterHorizontally,
) {
    if (isBeside) {
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
            InboxPicture()
            Column(Modifier.weight(1f, fill = false), Arrangement.spacedBy(12.dp)) { TitleAndRecent(onRecent) }
        }
    } else {
        InboxPicture()
        TitleAndRecent(onRecent, Modifier.padding(top = 8.dp))
    }
    if (hidesMuted) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                stringResource(R.string.hides_muted),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            TextAction(stringResource(R.string.recent_view), onView)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun InboxPicture() = Box(
    Modifier.size(112.dp).background(MaterialTheme.colorScheme.primaryContainer, EmptyInboxShape.toShape()),
    Alignment.Center,
) { AppIcon(R.drawable.ic_symbol_inbox, size = 56.dp, tint = MaterialTheme.colorScheme.onPrimaryContainer) }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TitleAndRecent(onRecent: () -> Unit, modifier: Modifier = Modifier) {
    Text(
        stringResource(R.string.inbox_empty_title),
        modifier,
        style = MaterialTheme.typography.headlineSmallEmphasized,
        textAlign = TextAlign.Center,
    )
    FilledTonalButton(onRecent, ButtonDefaults.shapes()) { Text(stringResource(R.string.inbox_view_recent)) }
}
