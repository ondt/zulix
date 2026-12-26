package dev.ondt.zulix.ui.components

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * What wants the keyboard once a sheet has closed waits here. A sheet that sees someone waiting gives the keyboard away as it
 * starts to go down, so that both move at the same time.
 */
@Stable
internal class KeyboardTurn {
    private var waiting by mutableIntStateOf(0)
    val isAwaited: Boolean get() = waiting > 0

    /** Until [window] can have the keyboard. */
    suspend fun await(window: WindowInfo) {
        waiting++
        try {
            snapshotFlow { window.isWindowFocused }.first { it }
        } finally {
            waiting--
        }
    }
}

internal val LocalKeyboardTurn = staticCompositionLocalOf { KeyboardTurn() }

/**
 * The room a sheet keeps for the keyboard.
 *
 * Material's sheet starts its animation over whenever its height changes. With the keyboard's own insets, that's in every frame in
 * which the keyboard moves: a sheet opened over it didn't start to come up before the keyboard had gone. So on its way up, the
 * sheet has the height it will have in the end, and on its way down the one it had. Only in between it follows the keyboard.
 */
@Stable
internal class SheetKeyboard(isOpen: Boolean) {
    /** The keyboard that's open stays, for a field in the sheet. */
    var isKept = false

    /** There was one below the sheet as it opened. Android brings it back with the focus. */
    var wasOpen = false

    private var isSettled by mutableStateOf(isOpen)

    /** Whether the keyboard of the window below has gone, or is on its way. One that comes later is the sheet's own. */
    private var hasGone by mutableStateOf(false)

    /** While the sheet closes. */
    private var held by mutableStateOf<Int?>(null)

    fun height(now: Int, target: Int): Int = held ?: when {
        isSettled -> now
        isKept || hasGone -> target
        else -> 0
    }

    @OptIn(ExperimentalMaterial3Api::class)
    suspend fun settle(steps: SheetSteps, window: WindowInfo, now: () -> Int, target: () -> Int) {
        if (isSettled) return
        withTimeoutOrNull(SETTLES_WITHIN) {
            snapshotFlow { window.isWindowFocused && target() == 0 }.first { it || isKept }
            hasGone = true
            snapshotFlow { steps.state.isVisible && !steps.state.isAnimationRunning && now() == target() }.first { it }
        }
        isSettled = true
    }

    @OptIn(ExperimentalMaterial3Api::class)
    suspend fun hold(steps: SheetSteps, height: () -> Int, onClosing: suspend () -> Unit) {
        snapshotFlow { steps.state.targetValue != SheetValue.Hidden }.first { it }
        snapshotFlow { steps.isClosing }.collectLatest { isClosing ->
            held = null
            if (!isClosing) return@collectLatest
            held = height()
            onClosing()
        }
    }

    private companion object {
        val SETTLES_WITHIN = 2.seconds
    }
}

/** Looks whether there's a keyboard below the sheet of [steps], in the window it opens over. */
@Composable
internal fun NoteKeyboard(steps: SheetSteps) {
    val isBelow = LocalKeyboardBelow.current ?: hasKeyboard()
    SideEffect { steps.keyboard.wasOpen = isBelow }
}

/** Whether the window below had a keyboard as it opened, for a sheet that's put together in its own. */
internal val LocalKeyboardBelow = staticCompositionLocalOf<Boolean?> { null }

/** As this is composed first. */
@Composable
internal fun hasKeyboard(): Boolean {
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    return remember { ime.getBottom(density) > 0 }
}

/**
 * What Material keeps free around a sheet's content, with the room for the keyboard from [steps]. Around [all] of the sheet, it's
 * nothing below the content before that is built: with any height, the sheet comes up empty.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun sheetInsets(steps: SheetSteps, all: Boolean = false): WindowInsets {
    val drawing = WindowInsets.safeDrawing
    val bars = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val now = WindowInsets.ime
    val target = WindowInsets.imeAnimationTarget
    return remember(steps, all, drawing, bars, now, target) {
        object : WindowInsets {
            override fun getLeft(density: Density, layoutDirection: LayoutDirection) = 0
            override fun getRight(density: Density, layoutDirection: LayoutDirection) = 0
            override fun getTop(density: Density) = if (all) drawing.getTop(density) else 0
            override fun getBottom(density: Density) = if (all && !steps.first.built.isShown) {
                0
            } else {
                maxOf(bars.getBottom(density), steps.keyboard.height(now.getBottom(density), target.getBottom(density)))
            }
        }
    }
}

/** Follows the keyboard and the sheet for [SheetSteps.keyboard], in the sheet's own window. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FollowKeyboard(steps: SheetSteps) {
    val density = LocalDensity.current
    val window = LocalWindowInfo.current
    val now = WindowInsets.ime
    val target = WindowInsets.imeAnimationTarget
    val turn = LocalKeyboardTurn.current
    val controller = LocalSoftwareKeyboardController.current
    LaunchedEffect(steps, now, target, density) {
        launch { steps.keyboard.settle(steps, window, { now.getBottom(density) }, { target.getBottom(density) }) }
        val height = { steps.keyboard.height(now.getBottom(density), target.getBottom(density)) }
        steps.keyboard.hold(steps, height) {
            // What was chosen may still have to say that it wants the keyboard.
            repeat(FRAMES_TO_ASK) { withFrameNanos {} }
            if (!steps.keyboard.wasOpen && !turn.isAwaited && !steps.isLeaving && target.getBottom(density) > 0) controller?.hide()
        }
    }
}

/**
 * Keeps a keyboard that's open while the sheet's window takes over, until a field in it has the focus. Android closes it for a
 * window that has nothing to write in, and the fields come a few frames later.
 */
@Composable
internal fun KeepKeyboard() {
    val view = LocalView.current
    LaunchedEffect(view) {
        // Material sets its own as the window opens, right before this.
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@LaunchedEffect
        window.setSoftInputMode(window.attributes.softInputMode or WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED)
    }
    DisposableEffect(view) {
        val root = view.rootView as? ViewGroup
        val writer = PlaceOfField(view.context)
        root?.addView(writer, 1, 1)
        writer.requestFocus()
        onDispose { root?.removeView(writer) }
    }
}

/** Something to write in, as far as Android knows. */
private class PlaceOfField(context: Context) : View(context) {
    init {
        isFocusableInTouchMode = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): BaseInputConnection {
        outAttrs.inputType = EditorInfo.TYPE_CLASS_TEXT
        return BaseInputConnection(this, false)
    }
}

private const val FRAMES_TO_ASK = 2
