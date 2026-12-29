package dev.ondt.zulix.ui.media

import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.FeedState
import dev.ondt.zulix.core.session.MediaMessages
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.push.ShortcutOwner
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.ViewerMedia
import dev.ondt.zulix.ui.content.hasViewerMedia
import dev.ondt.zulix.ui.feed.FeedViewModel
import dev.ondt.zulix.ui.feed.OpenFeeds
import dev.ondt.zulix.ui.feed.ViewedMedia
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.TreeMap

/** Whether there may be more images and videos past one end of the gallery. */
enum class GalleryEnd {
    /** Not known yet: they're looked for when you come near. */
    MORE,

    /** No more, as far as the feed knows. */
    DONE,

    /** Offline, or a fetch failed: the viewer stops there until it's back. */
    STOPPED,
}

/** What the media viewer pages through: the messages with images or videos, oldest first. */
data class Gallery(val messages: List<Message>, val older: GalleryEnd, val newer: GalleryEnd)

/**
 * The media viewer's view of the feed it was opened from ([OpenFeeds]): the images and videos of the feed's loaded messages, and past
 * those what [MediaMessages] finds, well before you get there. The feed itself isn't paged along. Where you stop at an item whose
 * message its window doesn't show, it's opened again there, so that it's there when you go back.
 */
@HiltViewModel(assistedFactory = MediaViewerViewModel.Factory::class)
class MediaViewerViewModel @AssistedInject constructor(@Assisted screen: Screen.MediaViewer, shown: ShownLogin, openFeeds: OpenFeeds) :
    ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(screen: Screen.MediaViewer): MediaViewerViewModel
    }

    val owner = ShortcutOwner(shown.get().account)

    /** Null when opened from elsewhere, or after the app was ended under the viewer. */
    private val feed: FeedViewModel? = screen.feed?.let { openFeeds[shown.get().account.key, it] }

    /** The messages with images or videos seen in the feed's windows, by ID, without those the feed hides. */
    private val known = TreeMap<Long, Message>()

    /** From here to [newerBound], every message with an image or video is in [known]. */
    private var olderBound = Long.MAX_VALUE
    private var newerBound = Long.MIN_VALUE
    private var older = GalleryEnd.MORE
    private var newer = GalleryEnd.MORE

    private val _gallery = MutableStateFlow<Gallery?>(null)

    /** Null without a feed to follow: the viewer then shows what it was given. */
    val gallery: StateFlow<Gallery?> = _gallery.asStateFlow()

    /** The connection, for trying again at an end once it's back. */
    val status: StateFlow<ConnectionStatus>? = feed?.status

    init {
        if (feed != null) {
            feed.focus = null
            take(feed.window.value)
            screen.media.firstNotNullOfOrNull { it.messageId }?.let { feed.media.open(feed.currentNarrow, it) }
            viewModelScope.launch { feed.window.collect(::take) }
            // Keeps the feed's own state current under the viewer, so that it shows the window
            // it has by then from the first frame when it comes back.
            viewModelScope.launch { feed.uiState.collect {} }
        }
    }

    /** Takes in what the window shows, where it joins what's known. */
    private fun take(state: FeedState) {
        val messages = state.messages
        if (!state.isLoaded || messages.isEmpty()) return
        val first = messages.first().id
        val last = messages.last().id
        if (olderBound == Long.MAX_VALUE) {
            olderBound = first
            newerBound = last
        } else if (first <= newerBound && last >= olderBound) {
            olderBound = minOf(olderBound, first)
            newerBound = maxOf(newerBound, last)
        } else {
            // Not next to what's known, which the viewer never opens.
            return
        }
        known.subMap(first, true, last, true).clear()
        for (message in messages) {
            if (hasViewerMedia(message) && feed?.hides(message) != true) {
                known[message.id] = feed?.withSender(message) ?: message
            }
        }
        if (state.hasOldest) older = GalleryEnd.DONE
        if (state.hasNewest) newer = GalleryEnd.DONE
        publish()
    }

    private fun publish() {
        _gallery.value = Gallery(known.values.toList(), older, newer)
    }

    private fun end(older: Boolean) = if (older) this.older else newer

    private fun setEnd(older: Boolean, end: GalleryEnd) {
        if (end(older) == end) return
        if (older) this.older = end else newer = end
        publish()
    }

    /** What the viewer needs past each end of the gallery ([keepAhead]). */
    data class Need(
        /** Whether there are to be more items before the first and after the last. */
        val before: Boolean,
        val after: Boolean,
        /** Whether the filmstrip or the pages were moved, or the end is next. Until then, the server is asked only once for each end. */
        val isUrgentBefore: Boolean,
        val isUrgentAfter: Boolean,
    ) {
        companion object {
            val None = Need(before = false, after = false, isUrgentBefore = false, isUrgentAfter = false)
        }
    }

    /** One end of the gallery and what's asked about it. */
    private inner class Side(val older: Boolean) {
        private var hasAsked = false

        /** Whether to try even while there seems to be no connection. */
        var isRetry = false

        fun wants(need: Need) = end(older) == GalleryEnd.MORE &&
            (if (older) need.before else need.after) && (!hasAsked || if (older) need.isUrgentBefore else need.isUrgentAfter)

        suspend fun extend() {
            val feed = feed ?: return
            if (olderBound == Long.MAX_VALUE) {
                val opened = feed.awaitWindow { it.isLoaded || it.error != null }
                take(opened)
                if (olderBound == Long.MAX_VALUE) return setEnd(older, GalleryEnd.STOPPED)
            }
            val isLive = feed.status.value == ConnectionStatus.LIVE || isRetry
            isRetry = false
            val page = feed.media.next(feed.currentNarrow, older, if (older) olderBound else newerBound, mayAsk = isLive)
                ?: return setEnd(older, GalleryEnd.STOPPED)
            hasAsked = hasAsked || page.isFromServer
            if (older) olderBound = minOf(olderBound, page.reach) else newerBound = maxOf(newerBound, page.reach)
            for (message in page.messages) if (!feed.hides(message)) known.putIfAbsent(message.id, feed.withSender(message))
            if (page.isEnd) if (older) this@MediaViewerViewModel.older = GalleryEnd.DONE else newer = GalleryEnd.DONE
            publish()
        }
    }

    private val sides = listOf(Side(older = true), Side(older = false))

    /** Brings more at the ends as [need] says, one page after another, for as long as it's called. */
    suspend fun keepAhead(need: () -> Need) = coroutineScope {
        val feed = feed ?: return@coroutineScope
        // Back online, it tries again by itself.
        launch {
            feed.status.drop(1).filter { it == ConnectionStatus.LIVE }.collect {
                for (side in sides) if (end(side.older) == GalleryEnd.STOPPED) setEnd(side.older, GalleryEnd.MORE)
            }
        }
        for (side in sides) {
            launch {
                while (true) {
                    combine(snapshotFlow(need), gallery) { now, _ -> side.wants(now) }.first { it }
                    try {
                        side.extend()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: IOException) {
                        setEnd(side.older, GalleryEnd.STOPPED)
                    } catch (_: ZulipException) {
                        setEnd(side.older, GalleryEnd.STOPPED)
                    }
                }
            }
        }
    }

    /** Tries again at an end that has stopped, also while there seems to be no connection. */
    fun retry(older: Boolean) {
        if (end(older) != GalleryEnd.STOPPED) return
        sides.first { it.older == older }.isRetry = true
        setEnd(older, GalleryEnd.MORE)
    }

    private var following: Job? = null

    /** What the feed was last told to show, and its window once it had that. */
    private var followed: ViewedMedia? = null
    private var followedIn: FeedState? = null

    /** The message the feed was last opened again at, and which opening that was. */
    private var reopened: Pair<Long, Int>? = null

    /**
     * The viewer shows [media]: the feed is to show it when you go back, opened again at its
     * message if its window doesn't have it. Unless [scroll], the list only moves if the feed had
     * to open again. If it's [leaving], nothing else the feed is just opening at matters any more. Returns whether that's
     * something new for the feed.
     */
    fun follow(media: ViewerMedia, scroll: Boolean = true, leaving: Boolean = false): Boolean {
        val feed = feed ?: return false
        val id = media.messageId ?: return false
        val viewed = ViewedMedia(id, media.spotKey)
        val now = feed.windowNow
        // The list has taken it and is there.
        if (viewed == followed && now === followedIn && feed.focus == null) return false
        if (!scroll && now.isLoaded && now.shows(id)) return false
        followed = viewed
        followedIn = null
        if (scroll) feed.focus = viewed
        following?.cancel()
        if (now.isLoaded || now.error != null || leaving) {
            goTo(feed, now, viewed)
        } else {
            following = viewModelScope.launch { goTo(feed, feed.awaitWindow { it.isLoaded || it.error != null }, viewed) }
        }
        return true
    }

    /** Until the feed has the message it was last told to show ([follow]), so that its list can go there as it comes back. */
    suspend fun awaitFollowed() {
        val feed = feed ?: return
        val id = followed?.messageId ?: return
        val state = feed.uiState.first { it != null && (it.feed.error != null || (it.feed.isLoaded && it.feed.shows(id))) }
        if (followed?.messageId == id) followedIn = state?.feed
    }

    private fun goTo(feed: FeedViewModel, state: FeedState, media: ViewedMedia) {
        if (state.shows(media.messageId)) return
        feed.focus = media
        // Again would only cancel the request that's under way.
        if (!state.isLoaded && state.error == null && reopened == (media.messageId to feed.openingNow)) return
        feed.reopenAt(media.messageId)
        reopened = media.messageId to feed.openingNow
    }

    private fun FeedState.shows(id: Long) = messages.isNotEmpty() && id in messages.first().id..messages.last().id
}
