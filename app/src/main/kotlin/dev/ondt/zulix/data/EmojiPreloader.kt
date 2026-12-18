package dev.ondt.zulix.data

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.decode.BlackholeDecoder
import coil3.network.HttpException
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.EmojiCategory
import dev.ondt.zulix.core.model.Emojiset
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.ZulipSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.URI
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

/**
 * Downloads every emoji picture you can pick, once, so the emoji picker opens complete: all of your
 * organization's custom emoji first, then the whole standard set you chose, in the picker's order.
 * Then the ones the picker shows first are decoded into the memory cache. Google's
 * set comes with the app, so with it (or "text", which shows Google's in the picker) there's next
 * to nothing to fetch. Twitter's set is about 4.3 MB, in about 1900 small requests.
 *
 * Once a set is complete for a server's emoji data (whose address changes when the server's
 * emoji do), that's noted, and later starts only check a few pictures are still on disk.
 */
@OptIn(ExperimentalCoilApi::class)
class EmojiPreloader @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val prefs by lazy { context.getSharedPreferences("emoji_preload", Context.MODE_PRIVATE) }

    /**
     * Runs until cancelled, and picks up emoji that are added later. Only fetches what isn't on disk yet.
     * [isVisible] says when the app is on screen: the memory cache is emptied when it goes to the
     * background, so the picker's pictures are decoded again each time it comes back.
     */
    suspend fun run(session: ZulipSession, realmUrl: String, isVisible: Flow<Boolean>) = coroutineScope {
        withContext(Dispatchers.IO) { EmojiImages.bundled(context) } // read once, off the main thread
        session.status.first { it == ConnectionStatus.LIVE }
        delay(START_DELAY) // whatever is on screen goes first
        fun absolute(url: String) = URI(realmUrl).resolve(url).toString()
        val customUrls = session.state.filterNotNull()
            .map { realm -> realm.customEmoji.values.filter { it.isActive }.map { it.url } }
            .distinctUntilChanged()
        // Custom emoji first: unlike the standard ones, none of them come with the app.
        val customDone = CompletableDeferred<Unit>()
        launch {
            customUrls.collectLatest { urls ->
                fetchMissing(urls.map(::absolute))
                customDone.complete(Unit)
            }
        }
        launch {
            customDone.await()
            combine(isVisible, customUrls) { visible, _ -> visible }.filter { it }
                .collectLatest { warmPicker(session, ::absolute) }
        }
        customDone.await()
        // Again whenever you choose another set, or the server's emoji change.
        session.state.filterNotNull().map { it.settings.emojiset to it.emojiDataUrl }.distinctUntilChanged()
            .collectLatest { (set, dataUrl) ->
                val done = "$set $dataUrl"
                val key = "standard $realmUrl"
                // A few pictures spread over the set stand for all of them, without asking the
                // server for the list: if one is gone, the phone cleared the cache.
                val saved = prefs.getString(key, null)?.split('\n')
                if (saved?.first() == done && missing(saved.drop(1)).isEmpty()) return@collectLatest
                val urls = try {
                    standardUrls(session, ::absolute)
                } catch (e: Exception) {
                    Log.w(TAG, "No emoji list", e)
                    return@collectLatest // next time
                }
                if (fetchMissing(urls)) {
                    val sample = if (urls.isEmpty()) urls else List(SAMPLE) { urls[it * urls.size / SAMPLE] }.distinct()
                    prefs.edit { putString(key, (listOf(done) + sample).joinToString("\n")) }
                }
            }
    }

    /** The server's picture for each standard emoji in the picker, in its order, except those that come with the app. */
    private suspend fun standardUrls(session: ZulipSession, absolute: (String) -> String): List<String> {
        val realm = session.state.filterNotNull().first()
        val bundled = EmojiImages.bundled(context)
        return session.emojiSections().flatMap { it.choices }.map { it.emoji }.filter { it.type == Emoji.UNICODE }
            .distinct()
            .mapNotNull { emoji ->
                Emojiset.bundledFirst(realm.emojiUrls(emoji).map(absolute), bundled, EmojiImages::bundledUrl)
                    .firstOrNull()?.takeIf { it.startsWith("http") }
            }
            .distinct()
    }

    /**
     * Decodes what the emoji picker shows first, your frequently used emoji and your organization's
     * own, into the memory cache at the size the picker draws them, so it opens with them in place
     * rather than reading and scaling each from disk as it appears. Animated pictures can't be kept
     * there (each needs a player of its own), so they're left out.
     */
    private suspend fun warmPicker(session: ZulipSession, absolute: (String) -> String) = coroutineScope {
        val sections = try {
            session.emojiSections()
        } catch (e: Exception) {
            Log.w(TAG, "No emoji list", e)
            return@coroutineScope
        }
        val realm = session.state.filterNotNull().first()
        val bundled = EmojiImages.bundled(context)
        val pixels = EmojiImages.pickerPixels(context)
        val loader = EmojiImages.loader(context)
        val permits = Semaphore(DECODING)
        (sections.filter { it.category == EmojiCategory.FREQUENT } + sections.filter { it.category == EmojiCategory.CUSTOM })
            .flatMap { it.choices }.map { it.emoji }.distinct().take(WARM_LIMIT)
            .mapNotNull { Emojiset.bundledFirst(realm.emojiUrls(it).map(absolute), bundled, EmojiImages::bundledUrl).firstOrNull() }
            .filterNot { it.endsWith(".gif", ignoreCase = true) }
            .map { url -> async { permits.withPermit { loader.execute(EmojiImages.request(context, url, pixels)) } } }
            .awaitAll()
    }

    private suspend fun missing(urls: List<String>): List<String> = withContext(Dispatchers.IO) {
        val cache = EmojiImages.loader(context).diskCache ?: return@withContext urls
        urls.filter { url -> cache.openSnapshot(url)?.use { } == null }
    }

    /** True if every picture is on disk now, or the server said it doesn't have it. */
    private suspend fun fetchMissing(urls: List<String>): Boolean = coroutineScope {
        val loader: ImageLoader = EmojiImages.loader(context)
        val permits = Semaphore(PARALLEL)
        missing(urls).map { url ->
            async {
                permits.withPermit {
                    // To disk only: a failure just means it's fetched when it's first shown.
                    val result = loader.execute(ImageRequest.Builder(context).data(url)
                        .memoryCachePolicy(CachePolicy.DISABLED).decoderFactory(BlackholeDecoder.Factory()).build())
                    result !is ErrorResult || (result.throwable as? HttpException)?.response?.code in 400..499
                }
            }
        }.awaitAll().all { it }
    }

    private companion object {
        const val TAG = "EmojiPreloader"
        val START_DELAY = 3.seconds

        /**
         * The image loader takes 24 requests to a server at once; this leaves room for what's on
         * screen. Over HTTP/2 they share one connection.
         */
        const val PARALLEL = 16
        const val SAMPLE = 8

        /** About three screens of the picker: at most a few MB of memory, on the densest screens. */
        const val WARM_LIMIT = 150
        const val DECODING = 2
    }
}
