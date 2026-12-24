package dev.ondt.zulix.ui.compose

import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.util.fastForEach
import androidx.compose.ui.util.fastForEachIndexed
import dev.ondt.zulix.core.compose.findEmojiCharacters
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Emojiset
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.EmojiImages
import dev.ondt.zulix.ui.feed.EmojiView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Finds the emoji among a text's characters that the app has a picture for. The rest stays to the phone's font. */
@Stable
internal class EmojiInText(context: Context) {
    private val known = EmojiImages.bundled(context)[Emojiset.GOOGLE].orEmpty()
    private var last = "" to emptyList<Pair<IntRange, String>>()

    /** Where they are in [text], and their codes. */
    fun find(text: String): List<Pair<IntRange, String>> {
        if (last.first != text) last = text to findEmojiCharacters(text, known)
        return last.second
    }
}

/**
 * The emoji in the text of [message], each drawn where that is as it will be in the sent message: those among its
 * characters, for which [emoji] looks, and those that are one character for a name. They belong under the text field, which
 * draws its cursor and what's selected over them.
 */
@Composable
internal fun EmojiPictures(
    message: MessageText,
    emoji: EmojiInText,
    /** Typed at the cursor, but not in the message. */
    finding: EmojiFinding?,
    sizes: PillSizes,
    layout: () -> TextLayoutResult?,
    scroll: ScrollState,
    realm: RealmState,
    modifier: Modifier = Modifier,
) {
    fun shownIn(text: String): List<Pair<Int, Emoji>> {
        val placed = text.indices.mapNotNull { at -> message.emoji(text[at])?.let { at to it.emoji } }
        return placed + emoji.find(text).map { (range, code) -> range.first to Emoji(Emoji.UNICODE, code, code) }
    }

    val context = LocalContext.current
    val pixels = sizes.emojiWidth
    val pictures = remember(context, pixels) { Pictures(context, pixels) }
    val emojiPlaces = remember(sizes) { EmojiPlaces(sizes) }
    val urls = remember(realm.settings.emojiset) { HashMap<String, String?>() }

    /** The picture that comes with the app, if that's the one to draw. */
    fun bundledUrl(emoji: Emoji): String? = if (emoji.type != Emoji.UNICODE) {
        null
    } else {
        urls.getOrPut(emoji.code) {
            Emojiset.bundledFirst(realm.emojiUrls(emoji), EmojiImages.bundled(context), EmojiImages::bundledUrl)
                .first().takeIf(EmojiImages::isBundled)
        }
    }

    // As the text shows it, which has no layout yet.
    val text = message.field.text.toString().let { text ->
        val typed = finding?.field?.text
        if (typed.isNullOrEmpty()) text else text.replaceRange(finding.range.first.let { it until it }, typed)
    }
    val shown = shownIn(text)
    if (shown.isEmpty()) return
    val missing = pictures.load(shown.mapNotNullTo(LinkedHashSet()) { bundledUrl(it.second) })
    LaunchedEffect(pictures, missing) { missing.forEach { pictures.loadLater(it) } }
    val side = with(LocalDensity.current) { pixels.toDp() }
    Layout(
        {
            // From the server, and maybe moving.
            shown.fastForEachIndexed { index, (_, emoji) -> if (bundledUrl(emoji) == null) key(index) { EmojiView(emoji, realm, side) } }
        },
        modifier.clipToBounds().drawWithCache {
            val result = layout()
            val places = result?.let { shownIn(it.layoutInput.text.text) }.orEmpty().mapNotNull { (at, emoji) ->
                bundledUrl(emoji)?.let { it to emojiPlaces.of(at, result!!) }
            }
            onDrawBehind {
                places.fastForEach { (url, place) ->
                    val top = place.y - scroll.value
                    if (top > size.height || top + pixels < 0) return@fastForEach
                    pictures[url]?.let { drawImage(it, Offset(place.x, top)) }
                }
            }
        },
    ) { measurables, constraints ->
        val result = layout()
        val places = result?.let { shownIn(it.layoutInput.text.text) }.orEmpty().filter { bundledUrl(it.second) == null }
        val views = measurables.map { it.measure(Constraints(maxWidth = pixels, maxHeight = pixels)) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            views.fastForEachIndexed { index, view ->
                val place = places.getOrNull(index)?.let { (at) -> result?.let { emojiPlaces.of(at, it) } } ?: return@fastForEachIndexed
                view.place(place.x.roundToInt(), place.y.roundToInt() - scroll.value)
            }
        }
    }
}

/**
 * Where the pictures are, for a text of one width. A layout measures the whole line for each, which takes
 * most of a frame with a hundred of them. As typing changes only a line or two, what's known of the others stays.
 */
private class EmojiPlaces(private val sizes: PillSizes) {
    private val pixels = sizes.emojiWidth
    private val byLine = HashMap<Pair<String, ResolvedTextDirection>, HashMap<Int, Float>>()

    /** That of what starts at [at]: after the room for the cursor and in the middle of the line. On whole pixels, to stay sharp. */
    fun of(at: Int, layout: TextLayoutResult): Offset {
        val line = layout.getLineForOffset(at)
        val start = layout.getLineStart(line)
        val text = layout.layoutInput.text.text.substring(start, layout.getLineEnd(line))

        val isRtl = layout.layoutInput.layoutDirection == LayoutDirection.Rtl

        fun left() = layout.getBoundingBox(at).let { room ->
            (if (isRtl) room.right - sizes.cursorWidth - pixels else room.left + sizes.cursorWidth).roundToInt().toFloat()
        }
        // A file's name can get another width.
        val left = if (text.any { it in FILE_CHARACTERS }) {
            left()
        } else {
            if (byLine.size > MOST_LINES) byLine.clear()
            byLine.getOrPut(text to layout.getParagraphDirection(at)) { HashMap() }.getOrPut(at - start, ::left)
        }
        // The field keeps the cursor behind the last one of a full line inside, so that needs the room there.
        val inside = if (isRtl) {
            left.coerceAtLeast(sizes.cursorWidth.toFloat())
        } else {
            left.coerceAtMost((layout.size.width - sizes.cursorWidth - pixels).toFloat())
        }
        return Offset(inside, ((layout.getLineTop(line) + layout.getLineBottom(line) - pixels) / 2).roundToInt().toFloat())
    }

    private companion object {
        const val MOST_LINES = 1000
    }
}

/** Those that come with the app, [pixels] square. */
@Stable
private class Pictures(private val context: Context, private val pixels: Int) {
    private val loaded = mutableStateMapOf<String, ImageBitmap>()

    operator fun get(url: String): ImageBitmap? = loaded[url]

    /** Reads those of [urls] that can be there at once, so that none is missing for a frame. Returns the others. */
    fun load(urls: Set<String>): List<String> {
        val until = SystemClock.uptimeMillis() + MOST_AT_ONCE
        return urls.filter { url ->
            if (url in loaded) return@filter false
            val picture = EmojiImages.loadedPicture(url, pixels)
                ?: if (SystemClock.uptimeMillis() < until) EmojiImages.picture(context, url, pixels) else return@filter true
            loaded[url] = picture
            false
        }
    }

    suspend fun loadLater(url: String) {
        loaded[url] = withContext(Dispatchers.Default) { EmojiImages.picture(context, url, pixels) }
    }
}

/** In milliseconds, about half a frame. One takes one or two. */
private const val MOST_AT_ONCE = 8
