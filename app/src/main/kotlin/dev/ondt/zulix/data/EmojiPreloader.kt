package dev.ondt.zulix.data

import android.content.Context
import android.util.Log
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.decode.BlackholeDecoder
import coil3.network.HttpException
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.content.resolveRealmUrl
import dev.ondt.zulix.core.image.EmojiOriginals
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.EmojiCategory
import dev.ondt.zulix.core.model.Emojiset
import dev.ondt.zulix.core.model.wholeRows
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.ZulipSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

/**
 * Downloads every emoji picture you can pick, once, so the emoji picker opens complete: all of your
 * organization's custom emoji first, then the whole standard set you chose, in the picker's order,
 * and where data is free, the uploads of the custom emoji, for drawing them above 64 px (see
 * [EmojiOriginalStore]). Then the ones the picker shows first are decoded into the memory cache. Google's and Twitter's
 * sets come with the app, so the only standard ones to fetch are those a newer server has
 * and the app doesn't.
 *
 * Once a set is complete for a server's emoji data (whose address changes when the server's
 * emoji do), that's noted, and later starts only check a few pictures are still on disk.
 */
@OptIn(ExperimentalCoilApi::class, FlowPreview::class)
class EmojiPreloader @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val originals: EmojiOriginalStore,
) {
    /** Which sets are on disk already: in the cache with the pictures, so that clearing it takes both. */
    private val prefs by lazy { CacheFile(context, "emoji_preload") }

    /**
     * Runs until cancelled, and picks up emoji that are added later. Only fetches what isn't on disk yet.
     * [isVisible] says when the app is on screen: the memory cache is emptied when it goes to the
     * background, so the picker's pictures and those of [quickReactions] are decoded again each time
     * it comes back.
     */
    suspend fun run(
        session: ZulipSession,
        realmUrl: String,
        isVisible: Flow<Boolean>,
        /** What a message's menu shows. */
        quickReactions: Flow<List<Emoji>>,
    ) = coroutineScope {
        withContext(Dispatchers.IO) { EmojiImages.bundled(context) } // read once, off the main thread
        originals.open(realmUrl)
        session.status.first { it == ConnectionStatus.LIVE }
        delay(START_DELAY) // whatever is on screen goes first
        fun absolute(url: String) = resolveRealmUrl(realmUrl, url)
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
        // Then their uploads, on a network that doesn't count data, again each time the app comes
        // back (the font size may have changed). Going to the background doesn't stop it.
        launch {
            customDone.await()
            val realmEmoji = session.state.filterNotNull().map { it.customEmoji.values.map { emoji -> absolute(emoji.url) }.toSet() }
                .distinctUntilChanged()
            combine(realmEmoji, originals.isUnmetered, isVisible.filter { it }) { all, _, _ -> all }
                .collectLatest { all ->
                    originals.retain(all)
                    originals.preload(customInPickerOrder(session, ::absolute))
                }
        }
        launch {
            customDone.await()
            // Again once uploads have come in, as cells then ask for their copies instead, and after a reaction of
            // yours, which counts for Frequently used.
            combine(
                isVisible,
                customUrls,
                originals.stored.debounce(WARM_AGAIN_AFTER),
                session.emojiPicks.debounce(WARM_AGAIN_AFTER),
            ) { visible, _, _, _ -> visible }.filter { it }.collectLatest { warmPicker(session, ::absolute) }
        }
        launch {
            customDone.await()
            combine(isVisible, customUrls, originals.stored.debounce(WARM_AGAIN_AFTER), quickReactions) { visible, _, _, emoji ->
                emoji.takeIf { visible }
            }.filterNotNull().collectLatest { warm(it, EmojiImages.QUICK_REACTION_DP, session, ::absolute) }
        }
        customDone.await()
        // Again whenever you choose another set, or the server's emoji change.
        session.state.filterNotNull().map { it.settings.emojiset to it.emojiDataUrl }.distinctUntilChanged()
            .collectLatest { (set, dataUrl) ->
                val done = "$set $dataUrl"
                val key = "standard $realmUrl"
                // A few pictures spread over the set stand for all of them, without asking the
                // server for the list: if one is gone, the phone cleared the cache.
                val saved = withContext(Dispatchers.IO) { prefs[key] }?.split('\n')
                if (saved?.first() == done && missing(saved.drop(1)).isEmpty()) return@collectLatest
                val urls = try {
                    standardUrls(session, ::absolute)
                } catch (e: Exception) {
                    Log.w(TAG, "No emoji list", e)
                    return@collectLatest // next time
                }
                if (fetchMissing(urls)) {
                    val sample = if (urls.isEmpty()) urls else List(SAMPLE) { urls[it * urls.size / SAMPLE] }.distinct()
                    prefs[key] = (listOf(done) + sample).joinToString("\n")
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

    /** Your organization's emoji (their server copies), your frequently used ones first, then as the picker lists them. */
    private suspend fun customInPickerOrder(session: ZulipSession, absolute: (String) -> String): List<String> {
        val realm = session.state.filterNotNull().first()
        val active = realm.customEmoji.values.filter { it.isActive }.sortedBy { it.id.toIntOrNull() ?: Int.MAX_VALUE }
            .map { Emoji(Emoji.CUSTOM, it.id, it.name) }
        return (
            session.frequentlyUsedEmoji(EmojiImages.pickerColumns(context), EmojiImages.PICKER_FREQUENT_ROWS).filter {
                it.type == Emoji.CUSTOM
            } +
                active
            )
            .mapNotNull { realm.emojiUrls(it).singleOrNull()?.let(absolute) }.distinct()
    }

    /**
     * Decodes what the emoji picker shows first, your frequently used emoji and your organization's
     * own, into the memory cache at the size the picker draws them, so it opens with them in place
     * rather than reading and scaling each from disk as it appears. Animated pictures can't be kept
     * there (each needs a player of its own), so they're left out.
     */
    private suspend fun warmPicker(session: ZulipSession, absolute: (String) -> String) {
        val columns = EmojiImages.pickerColumns(context)
        val sections = try {
            session.pickerEmoji(columns, EmojiImages.PICKER_FREQUENT_ROWS)
        } catch (e: Exception) {
            Log.w(TAG, "No emoji list", e)
            return
        }
        // The picker's whole rows of Frequently used, then the custom emoji.
        val emoji = sections.filter { it.category == EmojiCategory.FREQUENT }.flatMap { it.choices.wholeRows(columns) } +
            sections.filter { it.category == EmojiCategory.CUSTOM }.flatMap { it.choices }
        warm(emoji.map { it.emoji }.distinct().take(WARM_LIMIT), EmojiImages.PICKER_DP, session, absolute)
    }

    /** Decodes [all] into the memory cache at the size they're drawn at, [dp], apart from animated ones. */
    private suspend fun warm(all: List<Emoji>, dp: Float, session: ZulipSession, absolute: (String) -> String) = coroutineScope {
        val realm = session.state.filterNotNull().first()
        val pixels = EmojiImages.pixels(context, dp)
        val loader = EmojiImages.loader(context)
        val permits = Semaphore(DECODING)
        all.mapNotNull { emoji ->
            // What a cell asks for (EmojiImage), so that the memory cache keys match.
            val urls = realm.emojiUrls(emoji).map(absolute)
            val customUrl = urls.singleOrNull()?.takeIf { emoji.type == Emoji.CUSTOM && pixels > EmojiOriginals.SERVER_SIZE }
            EmojiImages.candidates(context, urls, customUrl, customUrl?.let(originals::record), pixels).firstOrNull()
        }
            .filterNot { (it is OriginalEmoji && it.isAnimated) || (it is String && it.endsWith(".gif", ignoreCase = true)) }
            .map { data -> async { permits.withPermit { loader.execute(EmojiImages.request(context, data, pixels)) } } }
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
                    val result = loader.execute(
                        ImageRequest.Builder(context).data(url)
                            .memoryCachePolicy(CachePolicy.DISABLED).decoderFactory(BlackholeDecoder.Factory()).build(),
                    )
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

        /**
         * About three screens of the picker: at most 11 MB of memory, on the densest screens
         * (36 dp at 3.75x is 135 px, 73 kB a picture, 11 MB for 150).
         */
        const val WARM_LIMIT = 150
        const val DECODING = 2
        val WARM_AGAIN_AFTER = 2.seconds
    }
}
