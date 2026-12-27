package dev.ondt.zulix.ui.compose

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.NamedChannel
import dev.ondt.zulix.ui.components.SmallSpinner
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.TextWithChannels
import dev.ondt.zulix.ui.home.loadingSemantics
import dev.ondt.zulix.ui.theme.ZulixTheme

/** Something a message box has to say. */
internal class Notice(
    /** One for each thing there is to say. */
    val key: Any,
    val kind: Kind,
    @param:DrawableRes val icon: Int,
    val text: AnnotatedString,
    val actions: List<Pair<String, () -> Unit>> = emptyList(),
    /** Its action is under way. */
    val isBusy: Boolean = false,
    /** Null for one that goes only once what it says is dealt with. */
    val onClose: (() -> Unit)? = null,
    /** Those that the [text] names, as in [TextWithChannels]. */
    val channels: List<NamedChannel> = emptyList(),
) {
    /** The most important first. */
    enum class Kind { ERROR, WARNING, NEWS }
}

/** The most important of [notices], and the rest on request, so that there's room left for the messages. */
@Composable
internal fun Notices(notices: List<Notice>) {
    if (notices.isEmpty()) return
    var showsAll by remember(notices.size == 1) { mutableStateOf(false) }
    val sorted = notices.sortedBy { it.kind }
    if (!showsAll) {
        key(sorted[0].key) { NoticeCard(sorted[0], more = sorted.size - 1) { showsAll = true } }
        return
    }
    // The text under them has to stay on the screen.
    val most = LocalWindowInfo.current.containerDpSize.height / 3
    Column(Modifier.heightIn(max = most).verticalScroll(rememberScrollState())) {
        for (notice in sorted) key(notice.key) { NoticeCard(notice) }
    }
}

@Composable
private fun NoticeCard(notice: Notice, more: Int = 0, onMore: () -> Unit = {}) {
    val colors = MaterialTheme.colorScheme
    val (container, tint) = when (notice.kind) {
        Notice.Kind.ERROR -> colors.errorContainer to colors.onErrorContainer
        Notice.Kind.WARNING -> ZulixTheme.colors.warningContainer to ZulixTheme.colors.warning
        Notice.Kind.NEWS -> colors.surfaceContainerHighest to colors.primary
    }
    val content = colors.onSurface
    val hasActions = notice.actions.isNotEmpty() || more > 0
    Column(
        Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp).fillMaxWidth()
            // As the pill of the text under it.
            .clip(RoundedCornerShape(28.dp)).background(container),
    ) {
        Row(
            Modifier.padding(start = 20.dp, end = 4.dp, top = 4.dp, bottom = if (hasActions) 0.dp else 4.dp)
                // Room for the cross, and in a line alone as much as the pill of the text has.
                .heightIn(min = if (hasActions && notice.onClose == null) 0.dp else 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIcon(notice.icon, tint = tint)
            TextWithChannels(
                notice.text,
                notice.channels,
                Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 8.dp).semantics {
                    liveRegion = if (notice.kind == Notice.Kind.ERROR) LiveRegionMode.Assertive else LiveRegionMode.Polite
                },
                color = content,
                style = MaterialTheme.typography.bodyMedium,
                nameWeight = FontWeight.Medium,
            )
            notice.onClose?.let { AppIconButton(R.drawable.ic_symbol_close, stringResource(R.string.close), it, tint = content) }
        }
        if (!hasActions) return@Column
        val action = if (notice.kind == Notice.Kind.NEWS) colors.primary else content
        Row(Modifier.fillMaxWidth().padding(start = 48.dp, end = 12.dp, bottom = 4.dp)) {
            if (more > 0) TextAction(pluralStringResource(R.plurals.notices_more, more, more), onMore, color = action)
            FlowRow(Modifier.weight(1f), Arrangement.End) {
                if (notice.isBusy) SmallSpinner(Modifier.loadingSemantics().padding(12.dp))
                for ((label, onClick) in notice.actions) TextAction(label, onClick, enabled = !notice.isBusy, color = action)
            }
        }
    }
}

/** [this] with every one of [names] in it in bold. */
internal fun String.withBold(vararg names: String): AnnotatedString = AnnotatedString(
    this,
    names.mapNotNull { name ->
        val start = indexOf(name)
        if (start < 0) null else AnnotatedString.Range(SpanStyle(fontWeight = FontWeight.Medium), start, start + name.length)
    },
)
