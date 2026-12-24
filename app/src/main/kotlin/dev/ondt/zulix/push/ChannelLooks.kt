package dev.ondt.zulix.push

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.session.ZulipSession
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Each subscribed channel's color and kind, so that a notification shows the channel's icon. */
@Singleton
class ChannelLooks @Inject constructor(@ApplicationContext context: Context) {
    @Serializable
    data class Look(val color: String, val isPrivate: Boolean, val isWebPublic: Boolean)

    private val looks = SavedById(context, "channel-looks.json", Look.serializer())

    val file: File get() = looks.file

    /** Reads the file the first time, so call it off the main thread. */
    fun of(channelId: Int): Look? = looks[channelId]

    /** Saves the session's channels whenever their looks change, for as long as it runs. */
    suspend fun keep(session: ZulipSession) = looks.keep(
        session.state.filterNotNull().map { realm -> realm.channels.mapValues { (_, channel) -> channel.look() } },
    )

    fun clear() = looks.clear()
}

fun Channel.look() = ChannelLooks.Look(color, isPrivate, isWebPublic)
