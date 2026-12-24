package dev.ondt.zulix.ui.components

import androidx.compose.runtime.staticCompositionLocalOf
import coil3.Extras
import coil3.intercept.Interceptor
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.ImageResult
import coil3.request.SuccessResult
import dev.ondt.zulix.data.VideoFrame
import kotlinx.coroutines.CompletableDeferred

/** Tells when something that was built ahead, out of sight, first shows. */
class FirstShown {
    private val shown = CompletableDeferred<Unit>()

    val hasCome: Boolean get() = shown.isCompleted

    fun come() {
        shown.complete(Unit)
    }

    suspend fun await() = shown.await()
}

/** Of the page this is on, or null where nothing is built ahead. Pictures wait for it with [untilShown]. */
val LocalFirstShown = staticCompositionLocalOf<FirstShown?> { null }

/** Until [shown] comes, the picture is only taken from what's on the phone, and not fetched. */
fun ImageRequest.Builder.untilShown(shown: FirstShown?) = apply { if (shown != null) extras[Waiting] = shown }

private val Waiting = Extras.Key<FirstShown?>(default = null)

/** Holds up requests that [wait][untilShown]. */
object UntilShown : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val request = chain.request
        val shown = request.extras[Waiting]
        if (shown == null || shown.hasCome) return chain.proceed()
        // A video's first frame doesn't know of Coil's policies.
        if (request.data !is VideoFrame) {
            val local = request.newBuilder().networkCachePolicy(CachePolicy.DISABLED).build()
            val found = chain.withRequest(local).proceed()
            if (found is SuccessResult) return found.copy(request = request)
        }
        shown.await()
        return chain.proceed()
    }
}
