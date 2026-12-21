package dev.ondt.zulix.push

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.session.ZulipSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Each subscribed channel's color and kind, from the last session, so a notification shows the
 * channel's icon even when a push starts the app without one. Kept in the cache folder.
 */
@Singleton
class ChannelLooks @Inject constructor(@param:ApplicationContext context: Context) {
    @Serializable
    data class Look(val color: String, val isPrivate: Boolean, val isWebPublic: Boolean)

    private val file = File(context.cacheDir, "channel-looks.json")

    @Volatile private var looks: Map<Int, Look>? = null

    /** Reads the file the first time, so call it off the main thread. */
    fun of(channelId: Int): Look? = (looks ?: read().also { looks = it })[channelId]

    /** Saves the session's channels whenever their looks change, for as long as it runs. */
    suspend fun keep(session: ZulipSession) = session.state.filterNotNull()
        .map { realm -> realm.channels.mapValues { (_, channel) -> channel.look() } }
        .distinctUntilChanged()
        .collect { new ->
            if (new == looks) return@collect
            looks = new
            withContext(Dispatchers.IO) { write(new) }
        }

    fun clear() {
        looks = emptyMap()
        file.delete()
    }

    private fun read(): Map<Int, Look> = runCatching { Json.decodeFromString<Map<Int, Look>>(file.readText()) }.getOrNull().orEmpty()

    private fun write(looks: Map<Int, Look>) {
        runCatching {
            val temporary = File(file.path + ".new")
            temporary.writeText(Json.encodeToString(looks))
            if (!temporary.renameTo(file)) temporary.delete()
        }
    }

    private fun Channel.look() = Look(color, isPrivate, isWebPublic)
}
