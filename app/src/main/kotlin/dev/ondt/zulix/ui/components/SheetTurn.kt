package dev.ondt.zulix.ui.components

import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.util.lerp

/** How long a sheet takes to turn into another one, and the parts of that in which one fades out and the other in. */
private const val TURN_MILLIS = 250
private const val FADE_OUT = 0.3f
private const val FADE_IN_START = 0.15f
private const val FADE_IN = 0.45f

/** Material's emphasized decelerate: it sets off at once, as what comes is there already. */
private val TurnEasing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

/**
 * What an open sheet turns into, in place, instead of closing for another sheet to open. A view
 * model keeps it, so that it stays as the screen turns.
 *
 * What it turns into is written as any sheet, with [AppBottomSheet] and the state from
 * [rememberFullSheetState]. Shown by [TurningContent], those two use the sheet that's open already.
 */
@Stable
class SheetTurn {
    internal class Next(@param:StringRes val title: Int, val content: @Composable (dismiss: () -> Unit) -> Unit)

    internal var next by mutableStateOf<Next?>(null)
        private set
    var isTurned by mutableStateOf(false)
        private set

    /** Lays [content] out unseen, so that composing it doesn't hold up the turn, if [turn] comes. */
    fun prepare(@StringRes title: Int, content: @Composable (dismiss: () -> Unit) -> Unit) {
        if (!isTurned) next = Next(title, content)
    }

    /** Turns the sheet into [content]. TalkBack says [title] for it. */
    fun turn(@StringRes title: Int, content: @Composable (dismiss: () -> Unit) -> Unit) {
        prepare(title, content)
        turn()
    }

    /** Turns the sheet into what was prepared last. */
    fun turn() {
        if (next != null) isTurned = true
    }
}

/** An open sheet that can turn into another one: the [state] to give it, and how far the turn is. */
@OptIn(ExperimentalMaterial3Api::class)
@Stable
class TurningSheet internal constructor(
    private val turn: SheetTurn,
    val first: SheetState,
    internal val second: SheetState,
    private val animation: Animatable<Float, *>,
) {
    val state: SheetState get() = if (turn.isTurned) second else first

    /** The state the sheet was last laid out with. The new one's has no place before that. */
    val laidOut: SheetState get() = if (hasTurned) second else first
    val hasTurned: Boolean get() = second.hasExpandedState

    /** From the first content, 0, to the second, 1. */
    val progress: Float get() = animation.value

    /** For the first content, and what else goes with it. */
    val fadeOut: Float get() = (1f - progress / FADE_OUT).coerceAtLeast(0f)
    internal val fadeIn: Float get() = ((progress - FADE_IN_START) / FADE_IN).coerceIn(0f, 1f)

    internal var firstHeight = 0
    private var startHeight = 0

    /** Call it with the turn, with how much of the sheet is below the window, in pixels: it starts as tall as what shows. */
    fun startTurn(hidden: Int) {
        startHeight = (firstHeight - hidden).coerceAtLeast(0)
    }

    internal fun height(second: Int) = lerp(startHeight, second, TurnEasing.transform(progress))

    /** What the second content does once its sheet was closed by a swipe, back or a tap outside. */
    var onDismissRequest: () -> Unit = {}
        internal set
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberTurningSheet(turn: SheetTurn): TurningSheet {
    val first = rememberModalBottomSheetState()
    // It has no half-open stop, and starts out open, where the first was.
    val second = rememberBottomSheetState(SheetValue.Expanded, setOf(SheetValue.Hidden, SheetValue.Expanded))
    val animation = remember { Animatable(if (turn.isTurned) 1f else 0f) }
    LaunchedEffect(turn.isTurned) { if (turn.isTurned) animation.animateTo(1f, tween(TURN_MILLIS, easing = LinearEasing)) }
    return remember(turn, first, second) { TurningSheet(turn, first, second, animation) }
}

/** The sheet that what's composed here turns up in, as its second content. */
private val LocalTurningSheet = staticCompositionLocalOf<TurningSheet?> { null }

/** The state for an [AppBottomSheet] that opens in full. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberFullSheetState(): SheetState = LocalTurningSheet.current?.second ?: rememberModalBottomSheetState(skipPartiallyExpanded = true)

/** Puts [content] in the sheet that's turning into it, or returns false if there's none. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun inTurningSheet(onDismissRequest: () -> Unit, content: @Composable ColumnScope.() -> Unit): Boolean {
    val sheet = LocalTurningSheet.current ?: return false
    SideEffect { sheet.onDismissRequest = onDismissRequest }
    CompositionLocalProvider(LocalTurningSheet provides null) {
        // As Material's modal sheet has it: above the keyboard too.
        Column(Modifier.fillMaxWidth().windowInsetsPadding(BottomSheetDefaults.standardWindowInsets), content = content)
    }
    return true
}

/**
 * What's in the [sheet]: [first], or what [turn] says once it has turned.
 *
 * One turns into the other as the sheet's progress goes from 0 to 1. The sheet starts as tall as
 * what showed of it, so its edge doesn't jump, and goes to the height the second needs, while the
 * first fades out and the second in. Both are laid out only once for that. What's prepared for it
 * is laid out too, but neither shows nor can be reached.
 */
@Composable
fun TurningContent(turn: SheetTurn, sheet: TurningSheet, onDismiss: () -> Unit, first: @Composable () -> Unit) {
    val showsFirst by remember(sheet) { derivedStateOf { sheet.progress < FADE_OUT } }
    val isTurned = turn.isTurned
    Layout(
        contents = listOf(
            { if (showsFirst) Box(if (isTurned) Modifier.clearAndSetSemantics {} else Modifier) { first() } },
            {
                turn.next?.let { next ->
                    val title = stringResource(next.title)
                    key(next) {
                        Box(Modifier.semantics { paneTitle = title }) {
                            CompositionLocalProvider(LocalTurningSheet provides sheet) { next.content(onDismiss) }
                        }
                    }
                }
            },
        ),
    ) { (firsts, seconds), constraints ->
        val loose = constraints.copy(minHeight = 0)
        val from = firsts.firstOrNull()?.measure(loose)
        val to = seconds.firstOrNull()?.measure(loose)
        val height = if (isTurned && to != null) sheet.height(to.height) else from?.height ?: 0
        if (!isTurned) sheet.firstHeight = height
        layout(constraints.maxWidth, height) {
            from?.placeWithLayer(0, 0) { alpha = sheet.fadeOut }
            if (isTurned) to?.placeWithLayer(0, 0) { alpha = sheet.fadeIn }
        }
    }
}
