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
import androidx.compose.runtime.snapshotFlow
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
 * opened from. Those before are a list of where they were left, without their screens, for [goToPrevious]. Those you went back
 * from are another one: you go on through them again before anything else that's unread, until you open something another way.
 */
@Stable
internal class ConversationTrail private constructor(trails: Map<Int, Trail>) {
    private var trails by mutableStateOf(trails)

    /** Where a conversation was left: [screen] opens it there. [newest] is its newest message then, which tells where it is if it moved. */
    @Serializable
    data class Left(val screen: Screen.Feed, val newest: Long?)

    /**
     * [before] is what the open one was gone on from, [passed] are those before that, the oldest first. [ahead] are those you went
     * back from, the last one left at the end. [first] is the one it began with while that's open again, as its screen has no
     * [TrailStep]. [steps] were made in all, back and forth.
     */
    @Serializable
    private data class Trail(
        val before: Screen? = null,
        val beforeLeft: Left? = null,
        val passed: List<Left> = emptyList(),
        val ahead: List<Left> = emptyList(),
        val first: Screen? = null,
        val steps: Int = 0,
    )

    private var backStack: MutableList<NavKey> = mutableListOf()
    private var navigate: (Screen) -> Unit = {}
    private var back: () -> Unit = {}
    private var findMoved: suspend (Left) -> Conversation? = { null }
    private var isThere: (Narrow) -> Boolean = { true }
    private var newestIn: (Narrow) -> Long? = { null }
    private lateinit var scope: CoroutineScope

    /** The topics on the way that have been deleted. */
    private var deleted by mutableStateOf(emptySet<Narrow>())

    /** Where each conversation that's composed is right now. */
    private val places = HashMap<Screen.Feed, () -> Left>()

    /** The buttons that stay in place as the one that goes on is tapped. */
    val still = StillButtons()

    /** The screen [goToPrevious] put in the place of another, which comes in as with a step back. */
    private var returnedTo: NavKey? = null

    private val open: Screen.Feed? get() = backStack.lastOrNull()?.asFeed

    /** A channel opened at its topics has its feed beside them. */
    private val NavKey.asFeed get() = this as? Screen.Feed ?: (this as? Screen.ChannelTopics)?.let { it.feed }

    /** Of the open conversation, if it's on one. */
    private val openId: Int?
        get() {
            val key = backStack.lastOrNull() ?: return null
            return key.asFeed?.step?.trail ?: trails.entries.find { it.value.first == key }?.key
        }

    /** The one that back leads to, if the open one was gone on to from there. */
    private fun under(): Screen? {
        val below = backStack.getOrNull(backStack.lastIndex - 1) ?: return null
        return trails[openId]?.before?.takeIf { it == below }
    }

    /**
     * Without deleted topics, those in channels that are gone or that you can't see any more, and what's open, which another may
     * have been moved to.
     */
    private fun List<Left>.lastThere() = open?.narrow.let { here ->
        findLast { it.screen.narrow != here && it.screen.narrow !in deleted && isThere(it.screen.narrow) }
    }

    /** What a step along the trail may open again. */
    private val left: List<Left> get() = trails.values.flatMap { it.passed + it.ahead }

    /** Skips topics once they're deleted, and follows those that are moved. */
    suspend fun watchTopics(viewModel: NextUnreadViewModel) = viewModel.goneFrom(snapshotFlow { left }).collect { gone ->
        deleted = gone.filterValues { it == null }.keys
        if (gone.values.all { it == null }) return@collect
        fun List<Left>.moved() = map { left -> gone[left.screen.narrow]?.let { left.copy(screen = left.screen.copy(narrow = it)) } ?: left }
        trails = trails.mapValues { (_, trail) -> trail.copy(passed = trail.passed.moved(), ahead = trail.ahead.moved()) }
    }

    /** What [goToPrevious] opens, or null in the first conversation. */
    val previous: Screen? get() = under() ?: trails[openId]?.passed?.lastThere()?.screen

    /** What you came through on the way here, each with its newest message when you left it. */
    val passed: Map<Narrow, Long>
        get() {
            val trail = trails[openId] ?: return emptyMap()
            return (trail.passed + listOfNotNull(trail.beforeLeft)).associate { it.screen.narrow to (it.newest ?: 0L) }
        }

    /** The conversation you went back from to [here], or null if there's none or something else is open. */
    fun aheadOf(here: Narrow): Narrow? = if (isAt(here)) trails[openId]?.ahead?.lastThere()?.screen?.narrow else null

    /** Where [next] was left, if that's what [aheadOf] gives. */
    private fun left(next: Narrow): Left? = trails[openId]?.ahead?.lastThere()?.takeIf { it.screen.narrow == next }

    /** The screen of [next], as [goOn] opens it from the open one. */
    fun screenOf(next: Narrow, isReading: Boolean = false): Screen.Feed {
        left(next)?.screen?.let { return if (isReading) it.copy(step = it.step?.copy(isReading = true)) else it }
        val trail = openId ?: ((trails.keys.maxOrNull() ?: 0) + 1)
        return Screen.Feed(next, step = TrailStep(trail, (trails[trail]?.steps ?: 0) + 1, isReading = isReading))
    }

    /** Where [screen] is right now, for coming back to it. It's another screen than the one it is now, with the place as part of it. */
    private fun leave(screen: Screen.Feed, trail: Int, number: Int): Left {
        val left = places[screen]?.invoke() ?: Left(screen, null)
        // One that's only passed by may not have loaded yet.
        val newest = left.newest ?: newestIn(left.screen.narrow)
        return Left(left.screen.copy(step = TrailStep(trail, number, isReturn = true)), newest)
    }

    /** False if the open screen isn't one to go on from. [isReading] is for the button, which goes on in the next one. */
    fun goOn(next: Narrow, isReading: Boolean = false): Boolean {
        val from = open?.takeIf { it.narrow is Narrow.InConversation || it.narrow is Narrow.InChannel } ?: return false
        val key = backStack.last() as Screen
        val left = left(next)
        val to = screenOf(next, isReading)
        val id = to.step?.trail ?: return false
        val old = trails[id] ?: Trail()
        val number = old.steps + 1
        val under = under()
        val now = Trail(
            before = key,
            beforeLeft = leave(from, id, number),
            passed = old.passed + listOfNotNull(old.beforeLeft.takeIf { under != null }),
            ahead = if (left == null) emptyList() else old.ahead.take(old.ahead.lastIndexOf(left)),
            steps = number,
        )
        if (under != null) backStack.removeAt(backStack.lastIndex - 1)
        // The others belong to screens that are gone.
        val used = backStack.mapNotNullTo(HashSet()) { (it as? Screen.Feed)?.step?.trail }
        trails = trails.filterKeys { it in used } + (id to now)
        returnedTo = null
        if (isReading) still.start(from, to)
        navigate(to)
        if (left != null) follow(left, to)
        return true
    }

    /** Whether [narrow] is what's open, and not only on its way out. */
    fun isAt(narrow: Narrow) = open?.narrow == narrow

    fun goToPrevious() {
        if (under() != null) return back()
        val from = open ?: return
        val id = openId ?: return
        val trail = trails[id] ?: return
        val to = trail.passed.lastThere() ?: return
        val number = trail.steps + 1
        val passed = trail.passed.take(trail.passed.lastIndexOf(to))
        trails = trails + (id to Trail(passed = passed, ahead = trail.ahead + leave(from, id, number), steps = number))
        returnedTo = to.screen
        backStack[backStack.lastIndex] = to.screen
        follow(to, to.screen)
    }

    /** The open screen is about to be closed. */
    fun onBack() {
        val from = open ?: return
        val id = openId ?: return
        val trail = trails[id] ?: return
        val under = under()
        if (under == null) {
            trails = trails - id
            return
        }
        val number = trail.steps + 1
        val now = Trail(
            passed = trail.passed,
            ahead = trail.ahead + leave(from, id, number),
            first = under.takeIf { it.asFeed?.step == null },
            steps = number,
        )
        trails = trails + (id to now)
    }

    /** [screen] is about to be opened, by [goOn] or another way. */
    fun onOpen(screen: NavKey) {
        val feed = screen.asFeed ?: return
        if (feed.step == null) trails = trails.mapValues { (_, trail) -> trail.copy(ahead = emptyList(), first = null) }
    }

    /** Follows the conversation that was [left], which [screen] opens again, to where it was moved meanwhile. */
    private fun follow(left: Left, screen: Screen.Feed) {
        scope.launch {
            val now = findMoved(left) ?: return@launch
            val index = backStack.lastIndexOf(screen)
            if (index >= 0) replace(index, screen.copy(narrow = Narrow.InConversation(now)))
        }
    }

    /** The conversation at [index] in the back stack was moved or renamed. */
    fun replace(index: Int, new: Screen.Feed) {
        val old = backStack[index] as? Screen.Feed
        val now = new.copy(step = old?.step)
        backStack[index] = now
        trails = trails.mapValues { (_, trail) ->
            if (old != null && trail.first == old) return@mapValues trail.copy(first = now)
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
        isThere = viewModel::isThere
        newestIn = viewModel::newestIn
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

/** It knows the screens only from [ConversationTrail.follow] on. */
@Composable
internal fun rememberConversationTrail(): ConversationTrail = rememberSaveable(saver = ConversationTrail.Saver) { ConversationTrail() }

/**
 * What a swipe on a conversation's top bar goes to: to the left, the one ahead on the [trail] or else the next unread
 * conversation, and to the right, the one before it on the [trail]. Null if it's off.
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
    val next = here?.let(trail::aheadOf) ?: found?.takeIf { it.first == here }?.second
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
