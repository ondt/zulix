package dev.ondt.zulix.ui.feed

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.ConversationTrail
import dev.ondt.zulix.ui.LocalConversationTrail
import dev.ondt.zulix.ui.LocalPlace
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.StillButtons
import dev.ondt.zulix.ui.channel.ChannelSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.FloatingButtonVisibility
import dev.ondt.zulix.ui.components.FloatingElevation
import dev.ondt.zulix.ui.components.FloatingNote
import dev.ondt.zulix.ui.components.onHold
import dev.ondt.zulix.ui.components.rememberHeldName
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.home.ConversationSheet
import dev.ondt.zulix.ui.home.HeldConversation
import dev.ondt.zulix.ui.home.conversationTitle
import dev.ondt.zulix.ui.stillButton
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first

/** What the button over the messages is now. */
private sealed interface Look {
    /** Down to the next of [count] unread messages, or with none to more of the one it's at. */
    data class Down(val count: Int) : Look

    /** Down to the newest message, with nothing unread on the way. */
    data object Newest : Look

    /** To what's unread [next]. */
    data class Next(val next: Narrow) : Look

    /** Not a button: nothing follows. */
    data class Nothing(@param:StringRes val text: Int) : Look
}

/** Where the button leads once everything here is read. It stays that while it's shown, whatever is read or arrives elsewhere. */
@Stable
internal class Following(private val narrow: Narrow, private val trail: ConversationTrail?, private val viewModel: NextUnreadViewModel) {
    var next: Narrow? by mutableStateOf(null)
        private set

    var isKnown by mutableStateOf(false)
        private set

    fun find() {
        next = viewModel.nextNow(narrow, trail)
        isKnown = true
    }

    /** Another one takes its place once that's read on another device, or if it was ahead on the [trail] and is deleted. */
    suspend fun watch() = snapshotFlow { next to trail?.aheadOf(narrow) }.collectLatest { (now, ahead) ->
        if (now == null || now == ahead || trail?.isAt(narrow) == false) return@collectLatest
        viewModel.isUnread(now).first { !it }
        find()
    }
}

/**
 * The button over the messages in [list], always at the same place. While there are unread messages below, it shows how many
 * and goes to the next one. Further up without any, it goes to the newest message. Once all is read while [reading] on, it
 * leads to what's unread after [narrow], which is null where nothing follows, as in what a search found.
 */
@Composable
internal fun JumpButton(
    list: LazyListState,
    narrow: Narrow?,
    realm: RealmState,
    /** Whether the list ends with the newest message there is. */
    isAtEnd: Boolean,
    memory: ReadingMemory,
    reading: ReadingOn,
    choices: GoingOnChoices,
    viewModel: NextUnreadViewModel,
    actions: FeedActions,
    onNavigate: (Screen) -> Unit,
    /** The screen this is on. */
    screen: Screen.Feed?,
    modifier: Modifier,
) {
    val trail = LocalConversationTrail.current
    val kind = narrow?.let(NextUnread::after)?.takeIf { choices.end == EndOfUnread.ARROW }
    val following = remember(narrow, trail, viewModel) {
        // After a hold the list may come anew, and the arrow stays.
        narrow?.let { Following(it, trail, viewModel) }?.also { if (memory.isHeld && narrow != Narrow.AllDirect) it.find() }
    }
    val isAtNewest by remember(isAtEnd) {
        derivedStateOf { isAtEnd && list.layoutInfo.totalItemsCount > 0 && !list.canScrollBackward }
    }
    val isAway by remember(isAtEnd) { derivedStateOf { !isAtEnd || list.firstVisibleItemIndex > 3 } }
    // After a hold the arrow doesn't wait for the newest message. In the feed of all direct messages, what follows is known only
    // once they're read.
    val leadsEarly = memory.isHeld && kind != null && narrow != Narrow.AllDirect && following?.next != null
    val isDone = (isAtNewest || leadsEarly) && reading.left == 0 && !reading.hasPart
    // One that's swiped in doesn't know yet what follows it.
    val leadsOn = kind != null && isDone && reading.leadsOn && trail?.isAt(narrow) != false
    if (leadsOn) {
        LaunchedEffect(following) {
            following?.find()
            following?.watch()
        }
    }
    // What was said once goes again.
    var hasSaid by remember { mutableStateOf(false) }
    if (!leadsOn && hasSaid) SideEffect { hasSaid = false }
    val next = following?.next
    val wanted = when {
        !reading.isLaidOut && !leadsEarly -> null
        reading.left > 0 || reading.hasPart -> Look.Down(reading.left)
        !isAtNewest && !(leadsEarly && leadsOn) -> Look.Newest.takeIf { isAway || reading.hasEnded || memory.isOn }
        !leadsOn -> null
        next != null -> Look.Next(next)
        memory.hasUsed && !hasSaid && following?.isKnown == true -> Look.Nothing(kind.nothing)
        else -> null
    }
    var look by remember { mutableStateOf<Look?>(null) }
    LaunchedEffect(wanted) {
        // What it is at the end of the way, it only becomes there, except after a hold.
        val waits = if (wanted is Look.Down) wanted.count == 0 else wanted !is Look.Next || !memory.isHeld
        if (look != null && waits) snapshotFlow { reading.isGoing }.first { !it }
        // A message that has just arrived may only be about to come into view. And the end is passed on the way to another place.
        if (reading.isOpen && look is Look.Next && memory.isOn && !memory.isPaused) delay(UNTIL_FOLLOWED)
        look = wanted
        if (wanted is Look.Nothing) {
            delay(SAID_FOR)
            hasSaid = true
        }
    }
    // Until the feed has opened, nothing it was before matters.
    val shown = if (reading.isOpen) look else wanted
    // A tap before that counts once its messages have been read.
    var goesOn by remember(following) { mutableStateOf(false) }
    if (goesOn && reading.isOpen) {
        LaunchedEffect(Unit) {
            goesOn = false
            if (narrow != null && next != null) viewModel.goOn(narrow, next, trail, isReading = true, onNavigate = onNavigate)
        }
    }
    val hold by actions.hold.collectAsStateWithLifecycle()
    val toNewest = { passes: Boolean, marks: Boolean ->
        viewModel.setKnowsHold()
        reading.toNewest(passes, marks) {
            when {
                isAtEnd -> Unit
                memory.isHeld -> actions.jumpToNewestOnceLoaded { memory.isHeld }
                else -> actions.jumpToNewest()
            }
        }
        // At once, so that the button turns into the arrow without going away first.
        if (memory.isHeld && narrow != Narrow.AllDirect) following?.find()
    }
    if (actions.goesToNewest()) {
        LaunchedEffect(Unit) {
            // First, as it needs to know what's unread.
            toNewest(true, false)
            actions.readToNewest()
        }
    }
    var held by remember { mutableStateOf<Narrow?>(null) }
    val knowsHold by viewModel.knowsHold.collectAsStateWithLifecycle()
    JumpButton(
        shown,
        name = (shown as? Look.Next)?.let { nameOf(it.next, realm) }.orEmpty(),
        // It's for tapping fast, which a hold isn't.
        hasPause = choices.hasPause && !memory.isHeld,
        tellsHold = !knowsHold && memory.taps >= TAPS_UNTIL_TOLD && reading.left >= LEFT_WHEN_TOLD,
        onTold = viewModel::setKnowsHold,
        onDown = reading::tap,
        holdReads = hold == HoldToNewest.READS,
        onNewest = {
            if (hold == HoldToNewest.READS && reading.left > 0) {
                actions.askToReadToNewest()
            } else {
                toNewest(hold != HoldToNewest.LEAVES, hold == HoldToNewest.READS)
            }
        },
        onNext = { to ->
            when {
                // The next one is already on its way.
                narrow == null || trail?.isAt(narrow) == false -> Unit

                !reading.isOpen && !memory.isHeld -> goesOn = true

                else -> viewModel.goOn(narrow, to, trail, isReading = true, onNavigate = onNavigate)
            }
        },
        onHoldNext = { held = it },
        // Which conversation follows doesn't show.
        modifier.stillButton(screen, StillButtons.Kind.GO_ON, if (shown is Look.Next) Look.Next::class else shown),
    )
    when (val narrow = held) {
        is Narrow.InConversation -> ConversationSheet(HeldConversation(narrow.conversation, null), realm, onNavigate, { held = null })
        is Narrow.InChannel -> ChannelSheet(narrow.channelId, realm, onNavigate, { held = null })
        else -> Unit
    }
}

@Composable
private fun nameOf(narrow: Narrow, realm: RealmState): String = when (narrow) {
    is Narrow.InConversation -> when (val conversation = narrow.conversation) {
        is Conversation.Direct -> conversationTitle(conversation, realm)
        is Conversation.Topic -> "${realm.channel(conversation.channelId)?.name.orEmpty()} > ${topicNameText(conversation.topic, realm)}"
    }

    is Narrow.InChannel -> realm.channel(narrow.channelId)?.name.orEmpty()

    else -> ""
}

@Composable
private fun JumpButton(
    look: Look?,
    /** Of what follows. */
    name: String,
    hasPause: Boolean,
    tellsHold: Boolean,
    onTold: () -> Unit,
    onDown: () -> Unit,
    /** Whether [onNewest] marks the unread messages read. */
    holdReads: Boolean,
    onNewest: () -> Unit,
    onNext: (Narrow) -> Unit,
    onHoldNext: (Narrow) -> Unit,
    modifier: Modifier,
) {
    // On its way out it stays what it was.
    val last = remember { mutableStateOf(look) }
    if (look != null) SideEffect { last.value = look }
    val shown = look ?: last.value
    val next = (shown as? Look.Next)?.next
    val isScreenShown = LocalPlace.current?.isShown != false
    // Nothing shows that taps do nothing yet, as they soon will.
    var isIgnoring by remember(next) { mutableStateOf(next != null && hasPause) }
    if (isIgnoring && isScreenShown) {
        LaunchedEffect(next) {
            delay(IGNORED_FOR)
            isIgnoring = false
        }
    }
    val latestNext by rememberUpdatedState(next)
    val ignores by rememberUpdatedState(isIgnoring && hasPause)
    FloatingButtonVisibility(look != null, modifier, isAtOnce = !isScreenShown) {
        val effects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
        AnimatedContent(
            shown ?: return@FloatingButtonVisibility,
            Modifier.pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, PointerEventPass.Initial)
                    val before = latestNext
                    val isIgnored = ignores
                    if (isIgnored) down.consume()
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        // A finger that came down before the button changed doesn't press what it has become.
                        if (isIgnored || latestNext != before) event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            },
            transitionSpec = {
                if (isScreenShown) {
                    fadeIn(effects) togetherWith fadeOut(effects) using SizeTransform(clip = false)
                } else {
                    EnterTransition.None togetherWith ExitTransition.None using null
                }
            },
            contentAlignment = Alignment.CenterEnd,
            label = "button",
            contentKey = { it::class },
        ) { now ->
            when (now) {
                is Look.Down -> DownButton(now.count, tellsHold, onTold, onDown, holdReads && now.count > 0, onNewest)

                Look.Newest -> NewestButton(onNewest)

                is Look.Next -> Pill(
                    stringResource(R.string.next_unread_to, name),
                    onClick = { onNext(now.next) },
                    onHold = { onHoldNext(now.next) },
                    stringResource(R.string.more_options),
                ) {
                    Text(stringResource(R.string.next_unread))
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    AppIcon(R.drawable.ic_symbol_arrow_forward, contentDescription = null)
                }

                is Look.Nothing -> FloatingNote(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                    Text(stringResource(now.text), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun DownButton(count: Int, tellsHold: Boolean, onTold: () -> Unit, onDown: () -> Unit, holdReads: Boolean, onNewest: () -> Unit) {
    val hint = rememberHeldName()
    if (tellsHold) {
        LaunchedEffect(Unit) {
            hint.show()
            onTold()
        }
    }
    Box(contentAlignment = Alignment.Center) {
        val description =
            if (count > 0) pluralStringResource(R.plurals.unread_below, count, count) else stringResource(R.string.unread_part_below)
        Pill(description, onDown, onNewest, stringResource(if (holdReads) R.string.read_to_newest else R.string.jump_to_newest)) {
            if (count > 0) {
                Text("$count")
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            }
            AppIcon(R.drawable.ic_symbol_keyboard_arrow_down, contentDescription = null)
        }
        hint.Tooltip(stringResource(if (holdReads) R.string.hold_to_read else R.string.hold_to_newest), jumpButtonHeight())
    }
}

@Composable
private fun NewestButton(onClick: () -> Unit) {
    // Quieter than the button to write with, which it may be above.
    val label = stringResource(R.string.jump_to_newest)
    val name = rememberHeldName()
    SmallFloatingActionButton(
        onClick,
        name.hold(),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = MaterialTheme.colorScheme.primary,
    ) {
        AppIcon(R.drawable.ic_symbol_keyboard_double_arrow_down, contentDescription = label)
        name.Tooltip(label, 40.dp)
    }
}

/** In the color of the button to write with, as it leads on. */
@Composable
private fun Pill(description: String, onClick: () -> Unit, onHold: () -> Unit, holdLabel: String, content: @Composable () -> Unit) {
    val color = FloatingActionButtonDefaults.containerColor
    val onColor = contentColorFor(color)
    Button(
        onClick,
        ButtonDefaults.shapes(),
        Modifier.onHold(onHold = onHold).semantics {
            liveRegion = LiveRegionMode.Polite
            onLongClick(holdLabel) {
                onHold()
                true
            }
        },
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = onColor),
        elevation = ButtonDefaults.buttonElevation(FloatingElevation),
    ) {
        Row(
            Modifier.clearAndSetSemantics { contentDescription = description },
            verticalAlignment = Alignment.CenterVertically,
        ) { content() }
    }
}

/** How long taps do nothing once the arrow points to the right. */
private const val IGNORED_FOR = 600L

/** Until the feed has begun to follow a new message, in milliseconds. */
private const val UNTIL_FOLLOWED = 500L

/** How long it says that nothing follows, in milliseconds. */
private const val SAID_FOR = 3000L

/** In a long conversation, for telling that holding the button goes to its end. */
private const val TAPS_UNTIL_TOLD = 3
private const val LEFT_WHEN_TOLD = 5

/** How tall the button is, which grows with the text. The small one for the way to the newest message is no taller. */
@Composable
internal fun jumpButtonHeight(): Dp {
    val text = with(LocalDensity.current) { MaterialTheme.typography.labelLarge.lineHeight.toDp() }
    val padding = ButtonDefaults.ContentPadding
    return maxOf(ButtonDefaults.MinHeight, text + padding.calculateTopPadding() + padding.calculateBottomPadding())
}
