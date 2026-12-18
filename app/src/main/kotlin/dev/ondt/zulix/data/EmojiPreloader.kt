package dev.ondt.zulix.data

import android.content.Context
import coil3.SingletonImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.decode.BlackholeDecoder
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import dagger.hilt.android.qualifiers.ApplicationContext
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

/** Downloads your organization's custom emoji before you need them, so the emoji picker opens complete. */
@OptIn(ExperimentalCoilApi::class)
class EmojiPreloader @Inject constructor(@param:ApplicationContext private val context: Context) {
    /** Runs until cancelled, and picks up emoji that are added later. Only fetches what isn't on disk yet. */
    suspend fun run(session: ZulipSession, realmUrl: String) {
        session.status.first { it == ConnectionStatus.LIVE }
        delay(START_DELAY) // whatever is on screen goes first
        session.state.filterNotNull().map { realm -> realm.customEmoji.values.filter { it.isActive }.map { it.url } }
            .distinctUntilChanged()
            .collectLatest { urls -> fetchMissing(urls.map { URI(realmUrl).resolve(it).toString() }) }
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
