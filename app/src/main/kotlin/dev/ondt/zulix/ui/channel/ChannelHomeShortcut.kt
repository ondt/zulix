package dev.ondt.zulix.ui.channel

import android.content.Context
import android.widget.Toast
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.push.MessageNotifications
import dev.ondt.zulix.push.ShortcutOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** "Add to home screen" for a channel, wherever its menu is. */
class ChannelHomeShortcut @Inject constructor(
    shown: ShownLogin,
    private val notifications: MessageNotifications,
    @param:ApplicationContext private val context: Context,
) {
    private val login = shown.get()

    /** Whether the launcher can be asked. Look each time, as it can be another one by then. */
    fun canAdd() = notifications.canPin()

    suspend fun add(channel: Channel) {
        val isAsked = withContext(Dispatchers.Default) {
            notifications.requestPin(ShortcutOwner(login.account.key, login.session.state.value?.realmName.orEmpty()), channel)
        }
        if (!isAsked) Toast.makeText(context, R.string.add_to_home_screen_failed, Toast.LENGTH_SHORT).show()
    }
}
