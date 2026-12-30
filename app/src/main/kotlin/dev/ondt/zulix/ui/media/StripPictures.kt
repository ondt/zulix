package dev.ondt.zulix.ui.media

import android.content.Context
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import coil3.BitmapImage
import coil3.Image
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Precision
import coil3.size.Scale
import dev.ondt.zulix.core.content.MediaKind
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.StripCopies
import dev.ondt.zulix.data.StripCopy
import dev.ondt.zulix.data.VideoFrame
import dev.ondt.zulix.ui.ViewerMedia
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

/**
 * Fetches the small pictures of the [Filmstrip]. A fast fling passes more of them than a slow connection can bring, so only a few
 * are fetched at a time, and each time the one that matters most comes next: those around where the strip will stop, from the
 * middle outwards, then those it passes now. What it has passed by its turn is never asked for.
 *
 * The server's thumbnails are small, and one under way is finished even if the strip has passed it, for the way back. It has none
 * for videos, whose first frame is read from the file, and for pictures from other sites, which come whole. Those wait until the
 * strip is about to stop there, and end when it leaves them. Once the strip rests, each gets a copy at the strip's size, which is all
 * it needs from then on ([StripCopies]). Only those next to where it stops are still fetched, as they're also shown large. Used from
 * the main thread only.
 */
@Stable
internal class StripPictures(
    private val context: Context,
    private val loader: ImageLoader,
    private val copies: StripCopies,
    private val account: AccountKey,
    private val side: Int,
) {
    /** Where the strip is, and where it will stop if that's known. */
    data class Place(val middle: Int, val landing: Int?, val isMoving: Boolean)

    /** An item, with what's worked out about it once and not at every step of the strip. */
    private inner class Wanted(val key: String, val media: ViewerMedia) {
        val picture by lazy(LazyThreadSafetyMode.PUBLICATION) { media.smallPicture() }
        val isLarge = media.isLarge
        val copy by lazy(LazyThreadSafetyMode.PUBLICATION) {
            picture?.let { StripCopy(account, (it as? VideoFrame)?.url ?: it.toString()) }
        }
    }

    /** Whether each can show in the strip, by its key. A state of its own for each, as one that arrives would otherwise draw all tiles anew. */
    private val ready = HashMap<String, MutableState<Boolean>>()

    /** The same for the small picture itself, not only its copy. */
    private val whole = HashMap<String, MutableState<Boolean>>()
    private val failures = HashMap<String, Int>()
    private val running = HashMap<String, Job>()
    private var runningLarge = 0

    private var allKeys = emptyList<String>()
    private var all = emptyList<Wanted>()

    /** The most important first. */
    private var wanted = emptyList<Wanted>()

    /** Of those, the ones wanted even if there's a copy. */
    private var wantedWhole = emptySet<String>()
    private var last: Place? = null
    private val changes = Channel<Unit>(Channel.CONFLATED)

    fun has(key: String) = ready.of(key).value

    /** The key of the item whose full picture is being loaded. Without a thumbnail, it's the same file and isn't fetched until that ends. */
    var loadedElsewhere: String? = null
        set(value) {
            field = value
            changes.trySend(Unit)
        }

    fun hasWhole(key: String) = whole.of(key).value

    private fun HashMap<String, MutableState<Boolean>>.of(key: String) = getOrPut(key) { mutableStateOf(false) }

    /** Those with a copy, by their keys. */
    private val copied = HashMap<String, StripCopy>()

    /** What Coil loads for the copy, if there is one. */
    fun copyOf(key: String): StripCopy? = copied[key]

    /** The copy can't be read, or is gone by now: the picture is fetched instead, and copied anew. */
    fun dropCopy(key: String) {
        copied -= key
        ready.of(key).value = false
        whole.of(key).value = false
        changes.trySend(Unit)
    }

    /** Those that were looked for among the copies. */
    private val lookedUp = HashSet<String>()

    private class Uncopied(val copy: StripCopy, val picture: Image)

    /** Still to be copied, as already decoded. */
    private val uncopied = ArrayDeque<Uncopied>()

    /** The strip of [media] is at [place] and shows [around] of them on each side of the middle. */
    fun want(media: List<ViewerMedia>, keys: List<String>, place: Place, around: Int) {
        if (keys !== allKeys) {
            allKeys = keys
            all = keys.mapIndexed { index, key -> Wanted(key, media[index]) }
        }
        val from = last
        last = place
        isResting = !place.isMoving
        val end = place.landing ?: place.middle
        val direction = if (end < (from?.middle ?: end) || end < place.middle) -1 else 1
        val order = LinkedHashSet<Int>()
        for (center in listOf(end, place.middle)) {
            for (distance in 0..around) {
                order += center + direction * distance
                order += center - direction * distance
            }
        }
        val isStopping = !place.isMoving || (place.landing != null && abs(place.landing - place.middle) <= around)
        wanted = order.mapNotNull { index ->
            val item = all.getOrNull(index)?.takeIf { it.media.thumbnail != null } ?: return@mapNotNull null
            if (item.isLarge &&
                (!isStopping || abs(index - end) > around || (item.media.kind == MediaKind.VIDEO && place.isMoving))
            ) {
                return@mapNotNull null
            }
            item
        }
        // Once more, now that there's time.
        if (from?.isMoving == true && !place.isMoving) failures.entries.removeAll { it.value < TRIES }
        // The place may be a few items behind while it moves. Those that come whole are only worth it for the one that's shown.
        wantedWhole = (end - NEAR..end + NEAR).mapNotNullTo(HashSet()) { index ->
            all.getOrNull(index)?.takeIf { index == end || !it.isLarge }?.key
        }
        val kept = wanted.mapTo(HashSet()) { it.key }
        running.filter { (key) -> key !in kept && key in large }.values.forEach(Job::cancel)
        changes.trySend(Unit)
    }

    /** The keys of those [running] that have no thumbnail. */
    private val large = HashSet<String>()

    /** Fetches what's wanted, until cancelled. */
    suspend fun load() = coroutineScope {
        launch { copyAtRest() }
        for (change in changes) {
            lookUp()
            while (running.size < PARALLEL) {
                val next = wanted.firstOrNull(::isNext) ?: break
                if (next.isLarge) {
                    runningLarge++
                    large += next.key
                }
                val job = launch { fetch(next) }
                running[next.key] = job
                // Also if it's cancelled before it starts.
                job.invokeOnCompletion {
                    running -= next.key
                    if (next.isLarge) {
                        runningLarge--
                        large -= next.key
                    }
                    changes.trySend(Unit)
                }
            }
        }
    }

    private fun isNext(item: Wanted): Boolean {
        val isThere = if (item.key in wantedWhole) hasWhole(item.key) else has(item.key)
        if (item.isLarge && item.key == loadedElsewhere) return false
        return !isThere && item.key !in running && item.key !in failures &&
            (!item.isLarge || runningLarge < PARALLEL_LARGE)
    }

    /** The connection is back: those that failed are fetched again. */
    fun retry() {
        failures.clear()
        tries.clear()
        changes.trySend(Unit)
    }

    /** Finds out which of them have a copy, before any is fetched or comes into the strip. */
    private suspend fun lookUp() {
        val unknown = all.filter { it.key !in lookedUp }
        if (unknown.isEmpty()) return
        val byUrl = withContext(Dispatchers.Default) { unknown.groupBy { it.copy?.url } }
        val found = copies.having(account, byUrl.keys.filterNotNull())
        for (item in unknown) lookedUp += item.key
        for (item in found.flatMap { byUrl[it].orEmpty() }) {
            item.copy?.let { copied[item.key] = it }
            ready.of(item.key).value = true
        }
    }

    private suspend fun copyAtRest() {
        while (true) {
            snapshotFlow { isResting && toCopy > 0 }.first { it }
            delay(COPY_AFTER)
            while (isResting) {
                val next = uncopied.removeFirstOrNull() ?: break
                toCopy = uncopied.size
                val bitmap = (next.picture as? BitmapImage)?.bitmap ?: continue
                copies.add(next.copy, bitmap, side)
            }
        }
    }

    private var isResting by mutableStateOf(true)
    private var toCopy by mutableIntStateOf(0)

    private suspend fun fetch(item: Wanted) {
        val request = ImageRequest.Builder(context).data(item.picture).size(side).scale(Scale.FILL)
            .precision(Precision.INEXACT).build()
        val result = loader.execute(request)
        if (result is SuccessResult) {
            whole.of(item.key).value = true
            ready.of(item.key).value = true
            item.copy?.takeIf { item.key !in copied }?.let { uncopied += Uncopied(it, result.image) }
            if (uncopied.size > MOST_UNCOPIED) uncopied.removeFirst()
            toCopy = uncopied.size
        } else {
            tries[item.key] = (tries[item.key] ?: 0) + 1
            failures[item.key] = tries.getValue(item.key)
        }
    }

    private val tries = HashMap<String, Int>()

    private companion object {
        const val PARALLEL = 8

        /** How far from where the strip stops they're shown large next. */
        const val NEAR = 3

        /** Of those without a thumbnail, which would hold up the others. */
        const val PARALLEL_LARGE = 2
        const val TRIES = 2

        /** Of about 100 kB each. */
        const val MOST_UNCOPIED = 64

        /** From when the strip rests until copying starts. */
        val COPY_AFTER = 500.milliseconds
    }
}

/** Whether the server has no thumbnail of it, so that its picture comes from the whole file. */
private val ViewerMedia.isLarge
    get() = kind == MediaKind.VIDEO || (kind == MediaKind.IMAGE && thumbnail?.contains(THUMBNAIL_PATH) != true)

private const val THUMBNAIL_PATH = "/user_uploads/thumbnail/"
