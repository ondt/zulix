package dev.ondt.zulix.ui.feed

import androidx.compose.animation.core.animate
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.ui.LocalConversationTrail
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.FloatingNote
import kotlinx.coroutines.flow.emptyFlow

/**
 * Pulling a feed further up at its end, which goes on to the next unread conversation once it's let go [enough] pixels
 * further.
 */
@Stable
internal class PullFurther(private val list: LazyListState, private val enough: Float) : NestedScrollConnection {
    /** Whether something follows. */
    var isOn = false
    var onGo: () -> Unit = {}

    /** Told when letting go would go on, and when it wouldn't any more. */
    var onReady: (Boolean) -> Unit = {}

    /** How far the finger has pulled. The feed follows at half of that. */
    private var pulled by mutableFloatStateOf(0f)

    val shift get() = pulled * RESISTANCE

    /** From 0 to 1, where letting go goes on. */
    val part get() = (shift / enough).coerceAtMost(1f)

    private fun pull(by: Float) {
        val wasReady = part >= 1f
        pulled = (pulled + by).coerceIn(0f, 1.5f * enough / RESISTANCE)
        if ((part >= 1f) != wasReady) onReady(!wasReady)
    }

    /** Back down, before the list scrolls. */
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (pulled == 0f || available.y <= 0 || source != NestedScrollSource.UserInput) return Offset.Zero
        val back = minOf(available.y, pulled)
        pull(-back)
        return Offset(0f, back)
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (!isOn || available.y >= 0 || source != NestedScrollSource.UserInput || list.canScrollBackward) return Offset.Zero
        pull(-available.y)
        return Offset(0f, available.y)
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (pulled == 0f) return Velocity.Zero
        val goes = part >= 1f
        if (goes) onGo()
        animate(pulled, 0f) { value, _ -> pulled = value }
        return available
    }

    private companion object {
        const val RESISTANCE = 0.5f
    }
}

/** On only where that's the choice in Settings, while the end of the feed of [narrow] is there and something follows. */
@Composable
internal fun rememberPullFurther(
    list: LazyListState,
    narrow: Narrow?,
    isAtEnd: Boolean,
    choices: GoingOnChoices,
    viewModel: NextUnreadViewModel,
    onNavigate: (Screen) -> Unit,
): PullFurther {
    val enough = with(LocalDensity.current) { PullHeight.toPx() }
    val pull = remember(list, enough) { PullFurther(list, enough) }
    val trail = LocalConversationTrail.current
    val haptics = LocalHapticFeedback.current
    val isWanted = narrow != null && isAtEnd && choices.end == EndOfUnread.PULL
    val found by remember(narrow, trail, viewModel, isWanted) { if (isWanted) viewModel.nextAfter(narrow, trail) else emptyFlow() }
        .collectAsStateWithLifecycle<Pair<Narrow, Narrow?>?>(null)
    val next = found?.second
    SideEffect {
        pull.isOn = isWanted && next != null
        pull.onGo = { if (narrow != null && next != null) viewModel.goOn(narrow, next, trail, isReading = true, onNavigate = onNavigate) }
        pull.onReady =
            {
                haptics.performHapticFeedback(
                    if (it) HapticFeedbackType.GestureThresholdActivate else HapticFeedbackType.SegmentFrequentTick,
                )
            }
    }
    return pull
}

/** What a pull at the end of a feed uncovers below its newest message, in the middle of that. */
@Composable
internal fun PullNote(pull: PullFurther, modifier: Modifier) {
    val isThere by remember(pull) { derivedStateOf { pull.part > 0f } }
    if (!isThere) return
    val isReady by remember(pull) { derivedStateOf { pull.part >= 1f } }
    FloatingNote(modifier.graphicsLayer { alpha = pull.part }) {
        Text(stringResource(if (isReady) R.string.pull_let_go else R.string.next_unread), style = MaterialTheme.typography.labelLarge)
        AppIcon(R.drawable.ic_symbol_arrow_forward, contentDescription = null)
    }
}

/** How far a feed comes up until letting go goes on. */
private val PullHeight = 72.dp
