package dev.ondt.zulix.ui.feed

import android.os.SystemClock
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.ui.LocalConversationTrail
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.FloatingButtonVisibility
import dev.ondt.zulix.ui.components.rememberHeldName
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * The round button over the messages in [list]. Away from the newest one it's an arrow down, which goes there. At the
 * newest one it's an arrow to the right, which opens the next unread conversation after [narrow], or it's gone if there's none
 * (scroll_to_bottom_button.ts). [narrow] is null where nothing follows, as in what a search found.
 */
@Composable
internal fun JumpButton(
    list: LazyListState,
    narrow: Narrow?,
    /** Whether the list ends with the newest message there is. */
    isAtEnd: Boolean,
    onJump: () -> Unit,
    onNavigate: (Screen) -> Unit,
    modifier: Modifier,
) {
    val kind = narrow?.let(NextUnread::after)
    if (kind == null) {
        JumpButton(list, isAtEnd, null, onJump, {}, modifier)
        return
    }
    val viewModel = hiltViewModel<NextUnreadViewModel>()
    val context = LocalContext.current
    val trail = LocalConversationTrail.current
    val hasArrow by viewModel.hasArrow.collectAsStateWithLifecycle()
    val hasNext by remember(viewModel, narrow) { viewModel.hasNext(narrow) }.collectAsStateWithLifecycle(false)
    JumpButton(
        list,
        isAtEnd,
        stringResource(kind.label).takeIf { hasArrow && hasNext },
        onJump,
        onNext = { viewModel.goOn(kind, narrow, context, trail, onNavigate) },
        modifier,
    )
}

/**
 * The room below the newest message in which the arrow to the right stands, as nobody could scroll what's under it out of the way.
 * It's there without the arrow too, so that no message moves when that comes or goes.
 */
@Composable
internal fun nextArrowRoom(narrow: Narrow?): Dp {
    if (narrow?.let(NextUnread::after) == null) return 0.dp
    val hasArrow by hiltViewModel<NextUnreadViewModel>().hasArrow.collectAsStateWithLifecycle()
    return if (hasArrow) FloatingMargin + SmallButtonSize else 0.dp
}

@Composable
private fun JumpButton(
    list: LazyListState,
    isAtEnd: Boolean,
    /** What the arrow to the right is called, or null without one. */
    next: String?,
    onJump: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier,
) {
    val hasNext = next != null && isAtEnd
    val isAway by remember(isAtEnd) { derivedStateOf { !isAtEnd || list.firstVisibleItemIndex > 3 } }
    var isNext by remember(list) { mutableStateOf(false) }
    var nextSince by remember(list) { mutableLongStateOf(0L) }
    val isDragged by list.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(list, hasNext) {
        if (!hasNext) {
            isNext = false
            return@LaunchedEffect
        }
        snapshotFlow {
            val isAtNewest = list.layoutInfo.totalItemsCount > 0 && !list.canScrollBackward
            Triple(isAtNewest, list.isScrollInProgress, isDragged)
        }.collectLatest { (isAtNewest, isScrolling, isDragged) ->
            when {
                isAtNewest -> if (!isScrolling && !isNext) {
                    nextSince = SystemClock.uptimeMillis()
                    isNext = true
                }

                isDragged -> isNext = false

                // A message that arrived may only be about to come into view.
                !isScrolling -> {
                    delay(UNTIL_FOLLOWED)
                    isNext = false
                }
            }
        }
    }
    // Near the newest message too, where it's about to change, so that it doesn't go and come back.
    val isShown = isAway || hasNext
    // On its way out it stays what it was.
    val look = remember { mutableStateOf(false) }
    // Read here, as a side effect alone doesn't notice when it changes.
    val pointsToNext = isNext
    if (isShown) SideEffect { look.value = pointsToNext }
    FloatingButtonVisibility(isShown, modifier) {
        val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Color>()
        val isArrow = look.value
        // Down it's quieter than the button to write with, which it may be below. To the right it looks like that one, as it leaves the feed.
        val nextColor = FloatingActionButtonDefaults.containerColor
        val container by animateColorAsState(
            if (isArrow) nextColor else MaterialTheme.colorScheme.surfaceContainerHigh,
            effects,
            label = "button",
        )
        val content by animateColorAsState(
            if (isArrow) contentColorFor(nextColor) else MaterialTheme.colorScheme.primary,
            effects,
            label = "arrow",
        )
        val name = rememberHeldName()
        val label = next?.takeIf { isArrow } ?: stringResource(R.string.jump_to_newest)
        SmallFloatingActionButton(
            onClick = {
                when {
                    !isNext -> onJump()

                    // A tap meant for the arrow down that was there a moment ago would leave the conversation.
                    SystemClock.uptimeMillis() - nextSince >= IGNORED_FOR -> onNext()
                }
            },
            name.hold(),
            containerColor = container,
            contentColor = content,
        ) {
            Crossfade(isArrow, animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(), label = "icon") {
                val icon = if (it) R.drawable.ic_symbol_arrow_forward else R.drawable.ic_symbol_keyboard_arrow_down
                AppIcon(icon, contentDescription = label.takeIf { _ -> it == isArrow })
            }
            name.Tooltip(label, 40.dp)
        }
    }
}

/** Material's small floating button, whose size the library doesn't give away. */
private val SmallButtonSize = 40.dp

/** How long taps do nothing once the arrow points to the right. */
private const val IGNORED_FOR = 600L

/** Until the feed has begun to follow a new message, in milliseconds. */
private const val UNTIL_FOLLOWED = 500L
