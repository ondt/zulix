package dev.ondt.zulix.ui.channel

import androidx.annotation.StringRes
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.core.session.untilAnswered
import dev.ondt.zulix.core.store.ShownTopics
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** How it goes with the topics that a list from the saved messages may lack. */
enum class RestOfTopics(
    /** For a line after the last topic known. Why there's no connection is the connection notice's to say. */
    @param:StringRes val text: Int,
) {
    LOADING(R.string.topics_loading),
    RECONNECTING(R.string.topics_missing_offline),
    OFFLINE(R.string.topics_missing_offline),
    FAILED(R.string.topics_missing),
    ;

    /** Whether something is being done about it. */
    val isAwaited get() = this == LOADING || this == RECONNECTING
}

/** Null if the server's list is there, which has all of them. [error] is why fetching it failed, if nothing tries again. */
internal fun ShownTopics.rest(status: ConnectionStatus, error: Throwable?): RestOfTopics? = when {
    !isFromHistory -> null
    status == ConnectionStatus.RECONNECTING -> RestOfTopics.RECONNECTING
    status == ConnectionStatus.WAITING_FOR_NETWORK -> RestOfTopics.OFFLINE
    error != null -> RestOfTopics.FAILED
    else -> RestOfTopics.LOADING
}

/** A channel's topics to choose from. */
internal class KnownTopics(
    val shown: ShownTopics,
    /** Null if none are missing. */
    val rest: RestOfTopics?,
    /** Whether the server's list was fetched just now, so that a topic that isn't in it doesn't exist. */
    val isCurrent: Boolean,
)

/** The topics known of a channel, at once, while the server's list is fetched, again after a lost connection. */
internal fun ZulipSession.knownTopics(channelId: Int): Flow<KnownTopics> = channelFlow {
    val error = MutableStateFlow<Throwable?>(null)
    val isFetched = MutableStateFlow(false)
    launch {
        try {
            status.untilAnswered({ error.value = it }) {
                error.value = null
                refreshTopicList(channelId, learn = false)
            }
            isFetched.value = true
        } catch (e: ZulipException) {
            error.value = e
        }
    }
    combine(shownTopics(channelId), status, error, isFetched) { shown, status, failure, fetched ->
        KnownTopics(shown, shown.rest(status, failure), isCurrent = fetched && !shown.isFromHistory)
    }.collect(::send)
}
