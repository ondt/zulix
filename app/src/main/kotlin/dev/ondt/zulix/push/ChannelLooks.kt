package dev.ondt.zulix.push

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.SavedAccounts
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

/** Each subscribed channel's color and kind, so that a notification shows the channel's icon. */
@Singleton
class ChannelLooks @Inject constructor(@ApplicationContext context: Context) {
    @Serializable
    data class Look(val color: String, val isPrivate: Boolean, val isWebPublic: Boolean, val isArchived: Boolean = false)

    private val looks = SavedByAccount(SavedAccounts.folder(context), "looks", Look.serializer())

    /** Reads the file the first time, so call it off the main thread. */
    fun of(account: AccountKey, channelId: Int): Look? = looks[account][channelId]

    /** Saves the session's channels whenever their looks change, for as long as it runs. */
    suspend fun keep(account: AccountKey, session: ZulipSession) = looks[account].keep(
        session.state.filterNotNull().map { realm -> realm.channels.mapValues { (_, channel) -> channel.look() } },
    )

    fun clearAllExcept(keep: Set<AccountKey>) = looks.clearAllExcept(keep)
}

fun Channel.look() = ChannelLooks.Look(color, isPrivate, isWebPublic, isArchived)
