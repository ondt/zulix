package dev.ondt.zulix.ui.media

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.FeedState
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.TreeMap
import kotlin.time.Duration.Companion.seconds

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
 * The media viewer's view of the feed it was opened from ([OpenFeeds]): the images and
 * videos of the feed's loaded messages, which grow as its window does. Near an end, the feed pages there as
 * scrolling would. Where paging finds no more, the server is asked for the next message
 * with one ([FeedViewModel.nextWithMedia]), and the feed is opened again there if paging doesn't reach it at
 * once. So the gallery may hold those of what several windows showed; it's contiguous all
 * the same, as the server said there's none in between. Where you swipe to one whose
 * message the window doesn't show, the feed is opened again there, so that it's there
 * when you go back.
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

    /** From here to [newerBound], every message with an image or video is in [known], or in the window opening there. */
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

    private fun edgeMedia(older: Boolean): Long? = if (known.isEmpty()) {
        null
    } else if (older) {
        known.firstKey()
    } else {
        known.lastKey()
    }

    /**
     * Brings more at one end, for as long as it's called (the viewer cancels it when you
     * move away from that end), until there's one more, there are no more, or it can't go on.
     */
    suspend fun extend(older: Boolean) {
        val feed = feed ?: return
        if (end(older) == GalleryEnd.DONE) return
        if (feed.windowNow.error != null) {
            if (feed.status.value != ConnectionStatus.LIVE) return setEnd(older, GalleryEnd.STOPPED)
            feed.retry()
        }
        setEnd(older, GalleryEnd.MORE)
        val edge = edgeMedia(older)
        // Pages that brought nothing since the last one did.
        var emptyPages = 0
        var idle = 0
        try {
            while (end(older) == GalleryEnd.MORE && idle < IDLE_LIMIT) {
                val state = feed.windowNow
                if (!state.isLoaded) {
                    take(feed.awaitWindow { it.isLoaded || it.error != null })
                    continue
                }
                if (state.error != null) return setEnd(older, GalleryEnd.STOPPED)
                val messages = state.messages
                if (messages.isEmpty()) return
                val windowEdge = if (older) messages.first().id else messages.last().id
                val reachesBound = if (older) windowEdge <= olderBound else windowEdge >= newerBound
                if (!reachesBound || emptyPages == 0) {
                    take(feed.page(older))
                    if (edgeMedia(older) != edge) return
                    if (reachesBound) emptyPages++
                } else {
                    if (feed.status.value != ConnectionStatus.LIVE) return setEnd(older, GalleryEnd.STOPPED)
                    val next = feed.nextWithMedia(windowEdge, older) ?: return setEnd(older, GalleryEnd.DONE)
                    // The server said there's none in between.
                    if (older) olderBound = minOf(olderBound, next) else newerBound = maxOf(newerBound, next)
                    // Within about a page, paging gets there; further, the feed opens again there.
                    take(feed.page(older))
                    if (!feed.windowNow.shows(next)) {
                        feed.reopenAt(next)
                        withTimeoutOrNull(REOPEN_WAIT) { feed.awaitWindow { it.error != null || (it.isLoaded && it.shows(next)) } }
                            ?.let(::take)
                    }
                    emptyPages = 0
                    if (edgeMedia(older) != edge) return
                }
                val after = feed.windowNow
                if (after.error != null) return setEnd(older, GalleryEnd.STOPPED)
                if (after.messages == state.messages) idle++ else idle = 0
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            setEnd(older, GalleryEnd.STOPPED)
        }
    }

    private var following: Job? = null

    /** What the feed was last told to show, and its window once it had that. */
    private var followed: ViewedMedia? = null
    private var followedIn: FeedState? = null

    /**
     * The viewer shows [media]: the feed is to show it when you go back, opened again at its
     * message if its window doesn't have it. Unless [scroll], the list only moves if the feed had
     * to open again. Returns whether that's something new for the feed.
     */
    fun follow(media: ViewerMedia, scroll: Boolean = true): Boolean {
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
        if (now.isLoaded || now.error != null) {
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
        feed.reopenAt(media.messageId)
    }

    private fun FeedState.shows(id: Long) = messages.isNotEmpty() && id in messages.first().id..messages.last().id

    private companion object {
        /** Pages in a row that change nothing before it gives up for now. */
        const val IDLE_LIMIT = 3

        val REOPEN_WAIT = 30.seconds
    }
}
