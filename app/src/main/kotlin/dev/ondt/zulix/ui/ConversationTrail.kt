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
 * The conversations you read one after another by going on to the next unread one: with the menu, the button or a swipe, which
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
    private data class Trail(val before: Screen.Feed?, val beforeLeft: Left?, val passed: List<Left>, val steps: Int)

    private var backStack: MutableList<NavKey> = mutableListOf()
    private var navigate: (Screen) -> Unit = {}
    private var back: () -> Unit = {}
    private var findMoved: suspend (Left) -> Conversation? = { null }
    private lateinit var scope: CoroutineScope

    /** Where each conversation that's composed is right now. */
    private val places = HashMap<Screen.Feed, () -> Left>()

    /** The screen [goToPrevious] put in the place of another, which comes in as with a step back. */
    private var returnedTo: NavKey? = null

    private val open: Screen.Feed? get() = backStack.lastOrNull() as? Screen.Feed

    /** The one that back leads to, if the open one was gone on to from there. */
    private fun under(): Screen.Feed? {
        val below = backStack.getOrNull(backStack.lastIndex - 1) ?: return null
        return trails[open?.step?.trail]?.before?.takeIf { it == below }
    }

    /** What [goToPrevious] opens, or null in the first conversation. */
    val previous: Screen.Feed? get() = under() ?: trails[open?.step?.trail]?.passed?.lastOrNull()?.screen

    /** The screen of the unread conversation [next], as [goOn] opens it from the open one. */
    fun screenOf(next: Conversation): Screen.Feed {
        val trail = open?.step?.trail ?: ((trails.keys.maxOrNull() ?: 0) + 1)
        return next.toScreen().copy(step = TrailStep(trail, (trails[trail]?.steps ?: 0) + 1))
    }

    fun goOn(next: Conversation) {
        val from = open ?: return
        val to = screenOf(next)
        val step = to.step ?: return
        val old = trails[step.trail]
        val under = under()
        val passed = old?.passed.orEmpty() + listOfNotNull(old?.beforeLeft.takeIf { under != null })
        if (under != null) backStack.removeAt(backStack.lastIndex - 1)
        // The others belong to screens that are gone.
        val used = backStack.mapNotNullTo(HashSet()) { (it as? Screen.Feed)?.step?.trail }
        val left = places[from]?.invoke() ?: Left(from, null)
        // As another screen than the one it is now, with the place as part of it.
        val asLeft = left.copy(screen = left.screen.copy(step = TrailStep(step.trail, step.number, isReturn = true)))
        trails = trails.filterKeys { it in used } + (step.trail to Trail(from, asLeft, passed, step.number))
        returnedTo = null
        navigate(to)
    }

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
    val isOn by viewModel.hasSwipe.collectAsStateWithLifecycle()
    val here = backStack.lastOrNull()?.conversation.takeIf { isOn }
    // Until it's known for this one, it's still that of the one before.
    val found by remember(viewModel, here) { here?.let(viewModel::nextAfter) ?: emptyFlow() }
        .collectAsStateWithLifecycle<Pair<Conversation, Conversation?>?>(null)
    val next = found?.takeIf { it.first == here }?.second
    val previous = if (here == null) null else trail.previous
    SideEffect {
        swipe.next = next?.let(trail::screenOf)
        swipe.previous = previous
        swipe.findNext = { if (here == null || found?.first == here) null else viewModel.nextNow(here)?.let(trail::screenOf) }
        swipe.onGo = { to, isNext ->
            val from = backStack.lastOrNull()?.conversation
            val conversation = to.conversation
            if (!isNext) {
                trail.goToPrevious()
            } else if (from != null && conversation != null) {
                viewModel.goOn(Narrow.InConversation(from), conversation, trail) {}
            }
        }
    }
    return swipe.takeIf { isOn }
}

private val NavKey.conversation get() = ((this as? Screen.Feed)?.narrow as? Narrow.InConversation)?.conversation
