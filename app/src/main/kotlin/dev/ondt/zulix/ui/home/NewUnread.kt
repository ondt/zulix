package dev.ondt.zulix.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.ui.components.Pulse
import dev.ondt.zulix.ui.components.PulseTint

// What shows for a moment that something new came, for what the web app highlights: mentions and direct messages
// (left_sidebar_navigation_area.ts and pm_list.ts). Everything else only counts up.

/** The views whose count does. */
internal val HomeView.highlightsNew get() = this == HomeView.MENTIONS || this == HomeView.DIRECT

/**
 * Makes a [count] a little larger for a moment as it goes up. Its color stays. Null while there's none yet, as the first one isn't
 * news, and where it shouldn't.
 */
@Composable
internal fun Modifier.growsWithNew(count: Int?): Modifier {
    val scale = remember { Animatable(1f) }
    val last = remember { arrayOfNulls<Int>(1) }
    val motion = MaterialTheme.motionScheme
    LaunchedEffect(count) {
        val before = last[0]
        last[0] = count
        if (before != null && count != null && count > before) scale.animateTo(GROWN, motion.defaultSpatialSpec())
        // Also if it went down while it was larger.
        scale.animateTo(1f, motion.slowSpatialSpec())
    }
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

private const val GROWN = 1.3f

/** The direct conversations that got something new while their list was there, each until its row has shown it. */
@Stable
internal class NewDirect {
    private var before: Map<Conversation, Int>? = null
    private val waiting = mutableStateMapOf<Conversation, Int>()

    fun update(rows: List<ConversationRow>) {
        val now = rows.filterNot { it.isMuted }.associate { it.conversation to it.unread }
        before?.let { old -> for ((conversation, unread) in now) if (unread > (old[conversation] ?: 0)) waiting[conversation] = unread }
        before = now
    }

    fun of(conversation: Conversation): Int? = waiting[conversation]

    /** Unless even more came meanwhile. */
    fun onShown(conversation: Conversation, unread: Int) {
        if (waiting[conversation] == unread) waiting -= conversation
    }
}

/** Tints the [row] of a [conversation] once it has something new. */
@Composable
internal fun HighlightedRow(conversation: Conversation, news: NewDirect, shapes: ListItemShapes, row: @Composable () -> Unit) = Box {
    row()
    val pulse = remember { Pulse() }
    val new = news.of(conversation)
    LaunchedEffect(new) {
        if (new == null) return@LaunchedEffect
        try {
            pulse.run()
        } finally {
            news.onShown(conversation, new)
        }
    }
    if (new != null) PulseTint(pulse.strength, shapes.shape)
}
