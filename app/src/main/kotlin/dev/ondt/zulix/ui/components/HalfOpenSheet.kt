package dev.ondt.zulix.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.BottomSheet
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrain
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.feed.HandleHeight
import dev.ondt.zulix.ui.feed.NavigationButtonsGround
import dev.ondt.zulix.ui.feed.RaiseSheet
import dev.ondt.zulix.ui.feed.TopInset
import dev.ondt.zulix.ui.feed.placing
import dev.ondt.zulix.ui.feed.rememberMenuSteps

/**
 * As [AppBottomSheet], for one that opens half way and leads to other steps, which open in full. Coming back from one, it's as
 * high as it was. Material's modal sheet can't have both, so this one is put together from Material's plain sheet and a scrim,
 * as the menu of a message is. In another sheet, it's a step like any other.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HalfOpenSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState = rememberHalfSheetState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    if (LocalSheetSteps.current != null) return AppBottomSheet(onDismissRequest, rememberFullSheetState(), content = content)
    val steps = rememberMenuSteps(sheetState)
    if (steps.hasLeft) return SideEffect(onDismissRequest)
    SheetWindow({ steps.close {} }, shrinksOnBack = { steps.top === steps.first }) {
        // Android's part of opening a window nearly fills a frame, so the sheet comes to it in the next one. It's out of sight then.
        var hasSheet by remember { mutableStateOf(steps.menuState.isVisible) }
        LaunchedEffect(steps) {
            withFrameNanos { hasSheet = true }
            // After the screen turned, it's open already.
            if (!steps.menuState.isVisible) {
                steps.first.built.awaitShown()
                withFrameNanos {}
                steps.settleRaise()
                steps.menuState.show()
            }
        }
        GivesWay(steps)
        StatusBarIcons(steps)
        // The window is as large as this.
        Box(Modifier.fillMaxSize()) {
            if (!hasSheet) return@Box
            BoxWithConstraints(Modifier.fillMaxSize().semantics { isTraversalGroup = true }) {
                val height = constraints.maxHeight
                SideEffect { steps.windowHeight = height }
                RaiseSheet(steps)
                val scrim = BottomSheetDefaults.ScrimColor
                val closeLabel = stringResource(R.string.dismiss)
                Box(
                    Modifier.fillMaxSize()
                        .drawBehind { drawRect(scrim, alpha = steps.lift) }
                        // Going to a lower step, the spot of a double tap is outside by the second one.
                        .clickable(interactionSource = null, indication = null) { if (!steps.isMoving && !steps.isLeaving) steps.close {} }
                        .semantics {
                            contentDescription = closeLabel
                            traversalIndex = 1f
                        },
                )
                val statusBar = WindowInsets.safeDrawing
                val topInset = remember(steps, statusBar) { TopInset(statusBar, steps) }
                val motion = MaterialTheme.motionScheme
                MotionTheme(SteadyMotion) {
                    BottomSheet(
                        Modifier.align(Alignment.TopCenter)
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                            .placing(steps),
                        steps.state,
                        onDismissRequest = steps::dismiss,
                        gesturesEnabled = !steps.isLeaving,
                        contentWindowInsets = { topInset },
                    ) {
                        MotionTheme(motion) {
                            SheetContent(
                                steps,
                                onDismissRequest,
                                Modifier.noTallerThan(height, topInset).onPlaced(steps::onContentPlaced),
                            ) {
                                Column(Modifier.windowInsetsPadding(sheetInsets(steps)), content = content)
                            }
                        }
                    }
                }
                NavigationButtonsGround(steps, Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}

/**
 * Lets the content of a sheet be as tall as a [window] of that height has room for below the sheet's handle, as one that's raised
 * is given more than that. [topInset] grows as the sheet goes behind the status bar, so it's taken off here: without it, a tall sheet
 * would fit at any height there, and creep up by a rounding error in each frame.
 */
private fun Modifier.noTallerThan(window: Int, topInset: WindowInsets) = layout { measurable, constraints ->
    val most = (window - HandleHeight.roundToPx() - topInset.getTop(this)).coerceAtLeast(0)
    val content = measurable.measure(constraints.constrain(Constraints(maxHeight = most)))
    layout(content.width, content.height) { content.place(0, 0) }
}
