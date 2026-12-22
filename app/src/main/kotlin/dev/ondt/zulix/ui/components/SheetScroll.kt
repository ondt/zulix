package dev.ondt.zulix.ui.components

import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.unit.Velocity

/**
 * What's in a sheet, which a finger that scrolls it doesn't close.
 *
 * Material's sheet takes whatever its content leaves of a scroll, so a finger that scrolled a list
 * back to its top went on into closing the sheet, and so did a fling. Its only setting,
 * `sheetGesturesEnabled`, turns off all dragging, the handle's too. [SheetHold] stands between the
 * content and the sheet instead.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SheetContent(sheet: SheetState, content: @Composable ColumnScope.() -> Unit) {
    val hold = remember(sheet) { SheetHold(sheet) }
    val overscroll = LocalOverscrollFactory.current?.let { HeldOverscrollFactory(it, hold) }
    CompositionLocalProvider(LocalOverscrollFactory provides overscroll) {
        Column(
            Modifier.fillMaxWidth().nestedScroll(hold).pointerInput(hold) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    hold.startGesture()
                }
            },
            content = content,
        )
    }
}

/**
 * Keeps scrolling from pulling the sheet down, for one gesture at a time, its fling included:
 *
 * - Once the content has scrolled, either way, the sheet doesn't go down any more.
 * - Until then, a finger that pulled a half-open sheet up can take it back to where it was, but no
 *   lower.
 * - Otherwise the sheet follows the finger down and closes, as Material has it.
 */
@OptIn(ExperimentalMaterial3Api::class)
private class SheetHold(private val sheet: SheetState) : NestedScrollConnection {
    /** The sheet's top edge at the start of the gesture. */
    private var start = Float.NaN
    private var hasScrolled = false
    private var hasOpened = false

    /** How much of the last scroll and fling was kept from the sheet, for [HeldOverscroll]. */
    var heldScroll = 0f
    var heldFling = 0f

    fun startGesture() {
        start = sheet.requireOffset()
        hasScrolled = false
        hasOpened = false
    }

    /** How far down the sheet may still go. */
    private fun room(): Float = when {
        hasScrolled -> 0f
        hasOpened -> (start - sheet.requireOffset()).coerceAtLeast(0f)
        else -> Float.POSITIVE_INFINITY
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (consumed.y != 0f) hasScrolled = true
        // Material moves the sheet up before the content gets to scroll.
        if (sheet.requireOffset() < start) hasOpened = true
        // Material leaves the rest of a fling's scrolling alone, and takes its speed in onPostFling.
        if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
        heldScroll = (available.y - room()).coerceAtLeast(0f)
        return Offset(0f, heldScroll)
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        if (available.y <= 0f || room() > 0f) return Velocity.Zero
        heldFling = available.y
        return Velocity(0f, heldFling)
    }
}

/** Overscroll that still shows at the top while [SheetHold] holds the sheet. */
private data class HeldOverscrollFactory(private val factory: OverscrollFactory, private val hold: SheetHold) : OverscrollFactory {
    override fun createOverscrollEffect(): OverscrollEffect = HeldOverscroll(factory.createOverscrollEffect(), hold)
}

/** What [SheetHold] keeps from the sheet counts as scrolled, so [effect] would show nothing. This gives it back. */
private class HeldOverscroll(private val effect: OverscrollEffect, private val hold: SheetHold) : OverscrollEffect {
    override fun applyToScroll(delta: Offset, source: NestedScrollSource, performScroll: (Offset) -> Offset): Offset =
        effect.applyToScroll(delta, source) {
            hold.heldScroll = 0f
            val scrolled = performScroll(it)
            scrolled.copy(y = scrolled.y - hold.heldScroll)
        }

    override suspend fun applyToFling(velocity: Velocity, performFling: suspend (Velocity) -> Velocity) = effect.applyToFling(velocity) {
        hold.heldFling = 0f
        val flung = performFling(it)
        flung.copy(y = flung.y - hold.heldFling)
    }

    override val isInProgress: Boolean get() = effect.isInProgress

    override val node: DelegatableNode get() = effect.node
}
