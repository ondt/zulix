package dev.ondt.zulix.ui.content

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.content.MessageParts
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.ui.widget.WidgetDraft

/**
 * What you changed on the screen in the messages of a feed, for as long as the feed is open.
 *
 * It's kept here and not in the rows, because a lazy list saves only the rows on the screen when
 * the screen turns, the theme or text size changes, or another screen opens over it
 * (LazySaveableStateHolder.performSave). The feed's view model has it, and [saver] saves it for when
 * Android stops the app in the background, but only the messages that differ from how they'd show
 * anyway. Long ones show cut short, unless the feed [startsWhole].
 */
@Stable
class FeedChanges(private val startsWhole: Boolean = false) {
    private val messages = HashMap<Long, MessageChanges>()

    /**
     * The message "Show more" brought to the top of the feed, until you scroll. The feed saves its
     * place from the bottom, so on a screen of another shape it needs this to find it again.
     */
    internal var broughtUp: BroughtUp? = null

    /** Whether [message] is unread counts the first time. */
    fun of(message: Message): MessageChanges = messages.getOrPut(message.id) {
        MessageChanges(MessageLength(isCondensed = !startsWhole, wasUnread = !message.isRead))
    }

    /** Saves this, and fills it again if it's new. If it isn't, what's here is what was saved, or newer. */
    fun saver() = listSaver<FeedChanges, Any>(
        save = {
            // A message's numbers, and after them what you typed in it, if anything.
            messages.flatMap { (id, changes) ->
                val numbers = changes.save(startsWhole) ?: return@flatMap emptyList()
                listOfNotNull(longArrayOf(id) + numbers, changes.widget.save()?.toTypedArray())
            }
        },
        restore = { saved ->
            if (messages.isEmpty()) {
                saved.forEachIndexed { index, numbers ->
                    if (numbers !is LongArray) return@forEachIndexed
                    val changes = MessageChanges.restore(numbers.copyOfRange(1, numbers.size))
                    (saved.getOrNull(index + 1) as? Array<*>)?.let { texts -> changes.widget.restore(texts.map { it as String }) }
                    messages[numbers[0]] = changes
                }
            }
            this
        },
    )
}

/** The message with the [id], at the top of a feed that had this [shape]: its size and that of its text. */
internal data class BroughtUp(val id: Long, val shape: Any)

/**
 * What you changed on the screen in a message of a feed: how much of a long one shows, spoilers you
 * opened, code, tables and formulas you scrolled, what you typed in a poll or to-do list, and whether
 * you revealed it. Its row and its menu, which draws the message a second time, share it.
 */
@Stable
class MessageChanges internal constructor(val length: MessageLength) {
    // By the keys of [MessageParts].
    private val spoilers = HashMap<Long, MutableState<Boolean>>()
    private val scrolls = HashMap<Long, ScrollState>()

    val widget = WidgetDraft()

    /** Of its row in the feed. */
    val wholeParts = WholeParts()

    /** Whether you chose to see it, though it's from someone you muted. */
    var isRevealed by mutableStateOf(false)

    /** Whether the spoiler with this [key] is open. */
    internal fun spoiler(key: Long): MutableState<Boolean> = spoilers.getOrPut(key) { mutableStateOf(false) }

    internal fun scroll(key: Long): ScrollState = scrolls.getOrPut(key) { ScrollState(0) }

    /** As few numbers as it takes, or null if there's nothing to save, in a feed whose messages [startWhole] or not. */
    internal fun save(startWhole: Boolean): LongArray? {
        val open = spoilers.filterValues { it.value }.keys
        val scrolled = scrolls.filterValues { it.value > 0 }
        if (length.isCondensed != startWhole && !(length.wasUnread && length.isTall) && open.isEmpty() && scrolled.isEmpty() &&
            !isRevealed && widget.save() == null
        ) {
            return null
        }
        val flags = (if (length.isCondensed) 0L else WHOLE) or (if (length.wasUnread) UNREAD else 0L) or
            (if (isRevealed) REVEALED else 0L)
        return longArrayOf(flags, open.size.toLong()) + open + scrolled.flatMap { (key, state) -> listOf(key, state.value.toLong()) }
    }

    internal companion object {
        private const val WHOLE = 1L
        private const val UNREAD = 2L
        private const val REVEALED = 4L

        fun restore(saved: LongArray): MessageChanges {
            val length = MessageLength(isCondensed = saved[0] and WHOLE == 0L, wasUnread = saved[0] and UNREAD != 0L)
            // Until it's measured again, so that it's saved again too.
            length.isTall = length.wasUnread
            val scrolls = 2 + saved[1].toInt()
            return MessageChanges(length).apply {
                isRevealed = saved[0] and REVEALED != 0L
                for (at in 2 until scrolls) spoilers[saved[at]] = mutableStateOf(true)
                for (at in scrolls until saved.size step 2) this.scrolls[saved[at]] = ScrollState(saved[at + 1].toInt())
            }
        }
    }
}

/** Of the message being drawn, where it's in a feed, or null. */
val LocalMessageChanges = staticCompositionLocalOf<MessageChanges?> { null }

/** The message's [changes], by the blocks of [parts]. */
internal class PartChanges(private val changes: MessageChanges, private val parts: MessageParts) {
    /** The same content that was asked for, as its own blocks have to be drawn. */
    val content get() = parts.content

    fun spoiler(part: Block) = parts.key(part)?.let(changes::spoiler)
    fun scroll(part: Block) = parts.key(part)?.let(changes::scroll)
}

/** Of the content being drawn, or null outside a feed. */
internal val LocalPartChanges = staticCompositionLocalOf<PartChanges?> { null }

@Composable
internal fun rememberPartChanges(content: MessageContent): PartChanges? {
    val changes = LocalMessageChanges.current ?: return null
    return remember(changes, content) { PartChanges(changes, MessageParts(content)) }
}

/** Whether the spoiler [part] of a message is open. */
@Composable
internal fun rememberSpoilerOpen(part: Block): MutableState<Boolean> =
    LocalPartChanges.current?.spoiler(part) ?: rememberSaveable { mutableStateOf(false) }

/** For a [part] of a message that scrolls sideways. */
@Composable
internal fun rememberPartScroll(part: Block): ScrollState = LocalPartChanges.current?.scroll(part) ?: rememberScrollState()

/** Scrolls a [part] of a message sideways, if it's too wide. One that fits leaves the swipe to the screen it's on. */
@Composable
internal fun Modifier.partScroll(part: Block): Modifier {
    val scroll = rememberPartScroll(part)
    // Int.MAX_VALUE until it's measured.
    val isTooWide by remember(scroll) { derivedStateOf { scroll.maxValue in 1..<Int.MAX_VALUE } }
    return horizontalScroll(scroll, enabled = isTooWide)
}
