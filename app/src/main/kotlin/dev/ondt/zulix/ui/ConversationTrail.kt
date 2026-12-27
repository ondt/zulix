package dev.ondt.zulix.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.ui.feed.NextUnreadViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The conversations, or channels in their feeds, that you read one after another by going on to the next unread one: with the menu, the button or a swipe, which
 * are the same here. How that changes the back stack is decided only here.
 *
 * Under the open conversation is only the one it was gone on from, so back leads there, and then to where the first one was
 * opened from. Those before are a list of where they were left, without their screens, for [goToPrevious].
 */
@Stable
internal class ConversationTrail private constructor(trails: Map<Int, Trail>) {
    private var trails by mutableStateOf(trails)

    /** Where a conversation was left: [screen] opens it there. [newest] is its newest message then, which tells where it is if it moved. */
    @Serializable
    data class Left(val screen: Screen.Feed, val newest: Long?)

    /** [before] is what the latest was gone on from, [passed] are those before that, the oldest first. [steps] were made in all. */
    @Serializable
    private data class Trail(val before: Screen?, val beforeLeft: Left?, val passed: List<Left>, val steps: Int)

    private var backStack: MutableList<NavKey> = mutableListOf()
    private var navigate: (Screen) -> Unit = {}
    private var back: () -> Unit = {}
    private var findMoved: suspend (Left) -> Conversation? = { null }
    private lateinit var scope: CoroutineScope

    /** Where each conversation that's composed is right now. */
    private val places = HashMap<Screen.Feed, () -> Left>()

    /** The buttons that stay in place as the one that goes on is tapped. */
    val still = StillButtons()

    /** The screen [goToPrevious] put in the place of another, which comes in as with a step back. */
    private var returnedTo: NavKey? = null

    private val open: Screen.Feed? get() = backStack.lastOrNull()?.asFeed

    /** A channel opened at its topics has its feed beside them. */
    private val NavKey.asFeed get() = this as? Screen.Feed ?: (this as? Screen.ChannelTopics)?.let { it.feed }

    /** The one that back leads to, if the open one was gone on to from there. */
    private fun under(): Screen? {
        val below = backStack.getOrNull(backStack.lastIndex - 1) ?: return null
        return trails[open?.step?.trail]?.before?.takeIf { it == below }
    }

    /** What [goToPrevious] opens, or null in the first conversation. */
    val previous: Screen? get() = under() ?: trails[open?.step?.trail]?.passed?.lastOrNull()?.screen

    /** What you came through on the way here, each with its newest message when you left it. */
    val passed: Map<Narrow, Long>
        get() {
            val trail = trails[open?.step?.trail] ?: return emptyMap()
            return (trail.passed + listOfNotNull(trail.beforeLeft)).associate { it.screen.narrow to (it.newest ?: 0L) }
        }

    /** The screen of [next], which has something unread, as [goOn] opens it from the open one. */
    fun screenOf(next: Narrow, isReading: Boolean = false): Screen.Feed {
        val trail = open?.step?.trail ?: ((trails.keys.maxOrNull() ?: 0) + 1)
        return Screen.Feed(next, step = TrailStep(trail, (trails[trail]?.steps ?: 0) + 1, isReading = isReading))
    }

    /** False if the open screen isn't one to go on from. [isReading] is for the button, which goes on in the next one. */
    fun goOn(next: Narrow, isReading: Boolean = false): Boolean {
        val from = open?.takeIf { it.narrow is Narrow.InConversation || it.narrow is Narrow.InChannel } ?: return false
        val key = backStack.last() as Screen
        val to = screenOf(next, isReading)
        val step = to.step ?: return false
        val old = trails[step.trail]
        val under = under()
        val passed = old?.passed.orEmpty() + listOfNotNull(old?.beforeLeft.takeIf { under != null })
        if (under != null) backStack.removeAt(backStack.lastIndex - 1)
        // The others belong to screens that are gone.
        val used = backStack.mapNotNullTo(HashSet()) { (it as? Screen.Feed)?.step?.trail }
        val left = places[from]?.invoke() ?: Left(from, null)
        // As another screen than the one it is now, with the place as part of it.
        val asLeft = left.copy(screen = left.screen.copy(step = TrailStep(step.trail, step.number, isReturn = true)))
        trails = trails.filterKeys { it in used } + (step.trail to Trail(key, asLeft, passed, step.number))
        returnedTo = null
        if (isReading) still.start(from, to)
        navigate(to)
        return true
    }

    /** Whether [narrow] is what's open, and not only on its way out. */
    fun isAt(narrow: Narrow) = open?.narrow == narrow

    fun goToPrevious() {
        if (under() != null) return back()
        val id = open?.step?.trail ?: return
        val trail = trails[id] ?: return
        val to = trail.passed.lastOrNull() ?: return
        trails = trails + (id to trail.copy(before = null, beforeLeft = null, passed = trail.passed.dropLast(1)))
        returnedTo = to.screen
        backStack[backStack.lastIndex] = to.screen
        scope.launch {
            val now = findMoved(to)?.toScreen() ?: return@launch
            val index = backStack.lastIndexOf(to.screen)
            if (index >= 0) replace(index, now)
        }
    }

    /** The conversation at [index] in the back stack was moved or renamed. */
    fun replace(index: Int, new: Screen.Feed) {
        val old = backStack[index] as? Screen.Feed
        val now = new.copy(step = old?.step)
        backStack[index] = now
        trails = trails.mapValues { (_, trail) ->
            if (trail.before != old) return@mapValues trail
            val left = trail.beforeLeft?.let { it.copy(screen = it.screen.copy(narrow = now.narrow)) }
            trail.copy(before = now, beforeLeft = left)
        }
    }

    fun isReturn(to: Any): Boolean = to == returnedTo

    /** Knows from [place] where the conversation of [screen] is left, while it's composed. */
    @Composable
    fun Follow(screen: Screen.Feed, place: () -> Left) {
        DisposableEffect(this, screen, place) {
            places[screen] = place
            onDispose { places.remove(screen, place) }
        }
    }

    fun follow(
        backStack: MutableList<NavKey>,
        scope: CoroutineScope,
        viewModel: NextUnreadViewModel,
        navigate: (Screen) -> Unit,
        back: () -> Unit,
    ) {
        this.backStack = backStack
        this.scope = scope
        this.navigate = navigate
        this.back = back
        findMoved = viewModel::findMoved
    }

    companion object {
        // Only names and places, so it's small.
        val Saver: Saver<ConversationTrail, String> = Saver(
            save = { Json.encodeToString(it.trails) },
            restore = { ConversationTrail(Json.decodeFromString(it)) },
        )

        operator fun invoke() = ConversationTrail(emptyMap())
    }
}

/** Null where one conversation doesn't lead to another, as in a bubble. */
internal val LocalConversationTrail = staticCompositionLocalOf<ConversationTrail?> { null }

@Composable
internal fun rememberConversationTrail(
    backStack: MutableList<NavKey>,
    viewModel: NextUnreadViewModel,
    navigate: (Screen) -> Unit,
    back: () -> Unit,
): ConversationTrail {
    val scope = rememberCoroutineScope()
    val trail = rememberSaveable(saver = ConversationTrail.Saver) { ConversationTrail() }
    trail.follow(backStack, scope, viewModel, navigate, back)
    return trail
}

/**
 * What a swipe on a conversation's top bar goes to: to the left, the next unread conversation, and to the right, the one
 * before it on the [trail]. Null if it's off.
 */
@Composable
internal fun rememberConversationSwipe(backStack: List<NavKey>, trail: ConversationTrail, viewModel: NextUnreadViewModel): SideSwipe? {
    val scope = rememberCoroutineScope()
    val swipe = remember(scope) { SideSwipe(scope) }
    val choices by viewModel.choices.collectAsStateWithLifecycle()
    val isOn = choices.hasSwipe
    val here = backStack.lastOrNull()?.narrow.takeIf { isOn }
    // Until it's known for this one, it's still that of the one before.
    val found by remember(viewModel, here) { here?.let { viewModel.nextAfter(it, trail) } ?: emptyFlow() }
        .collectAsStateWithLifecycle<Pair<Narrow, Narrow?>?>(null)
    val next = found?.takeIf { it.first == here }?.second
    val previous = if (here == null) null else trail.previous
    SideEffect {
        swipe.next = next?.let { trail.screenOf(it) }
        swipe.previous = previous
        swipe.findNext = { if (here == null || found?.first == here) null else viewModel.nextNow(here, trail)?.let { trail.screenOf(it) } }
        swipe.onGo = { to, isNext ->
            val from = backStack.lastOrNull()?.narrow
            val next = to.narrow
            if (!isNext) {
                trail.goToPrevious()
            } else if (from != null && next != null) {
                viewModel.goOn(from, next, trail) {}
            }
        }
    }
    return swipe.takeIf { isOn }
}

/** What's read here, where something unread can follow. */
private val NavKey.narrow: Narrow?
    get() = when (this) {
        is Screen.Feed -> narrow.takeIf { it is Narrow.InConversation || it is Narrow.InChannel }
        is Screen.ChannelTopics -> Narrow.InChannel(channelId)
        else -> null
    }
