package dev.ondt.zulix.data

import android.content.Context
import coil3.SingletonImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.decode.BlackholeDecoder
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.ZulipSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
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
 * Downloads emoji pictures before you need them, so the emoji picker opens complete: all of your
 * organization's custom emoji, and the standard ones you're most likely to see in your emoji set,
 * the popular and frequently used ones. Not the whole set: that's nearly 2000 pictures.
 */
@OptIn(ExperimentalCoilApi::class)
class EmojiPreloader @Inject constructor(@param:ApplicationContext private val context: Context) {
    /** Runs until cancelled, and picks up emoji that are added later. Only fetches what isn't on disk yet. */
    suspend fun run(session: ZulipSession, realmUrl: String) = coroutineScope {
        session.status.first { it == ConnectionStatus.LIVE }
        delay(START_DELAY) // whatever is on screen goes first
        fun absolute(urls: List<String>) = urls.map { URI(realmUrl).resolve(it).toString() }
        launch {
            session.state.filterNotNull().map { realm -> realm.customEmoji.values.filter { it.isActive }.map { it.url } }
                .distinctUntilChanged()
                .collectLatest { urls -> fetchMissing(absolute(urls)) }
        }
        // Again whenever you choose another set.
        session.state.filterNotNull().map { it.settings.emojiset }.distinctUntilChanged().collectLatest {
            val realm = session.state.value ?: return@collectLatest
            val standard = (Emoji.popular + session.frequentlyUsedEmoji()).filter { it.type == Emoji.UNICODE }.distinct()
            fetchMissing(absolute(standard.mapNotNull { realm.emojiUrls(it).firstOrNull() }))
        }
    }

    private suspend fun fetchMissing(urls: List<String>) = coroutineScope {
        val loader = SingletonImageLoader.get(context)
        val missing = withContext(Dispatchers.IO) {
            urls.filter { url -> loader.diskCache?.openSnapshot(url)?.use { } == null }
        }
        val permits = Semaphore(PARALLEL)
        for (url in missing) launch {
            permits.withPermit {
                // To disk only: a failure just means it's fetched when it's first shown.
                loader.execute(ImageRequest.Builder(context).data(url)
                    .memoryCachePolicy(CachePolicy.DISABLED).decoderFactory(BlackholeDecoder.Factory()).build())
            }
        }
    }

    private companion object {
        val START_DELAY = 3.seconds
        const val PARALLEL = 6
    }
}
