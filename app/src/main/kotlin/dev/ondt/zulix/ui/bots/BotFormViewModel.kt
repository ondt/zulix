package dev.ondt.zulix.ui.bots

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ApiWebhook
import dev.ondt.zulix.core.model.BotType
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.WebhookFormat
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.settings.CroppedPicture
import dev.ondt.zulix.ui.settings.toPicture
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** What's filled in. Only an outgoing webhook has a [url] and [format]. */
internal class BotEntries(val name: String, val shortName: String, val url: String?, val format: WebhookFormat?)

@HiltViewModel(assistedFactory = BotFormViewModel.Factory::class)
class BotFormViewModel @AssistedInject constructor(@Assisted private val botId: Int?, shown: ShownLogin, failures: UnseenFailures) :
    ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(botId: Int?): BotFormViewModel
    }

    private val session = shown.get().session
    val realm: StateFlow<RealmState?> = session.state
    val saving = failures.request(viewModelScope, session, R.string.unseen_bot)

    /** Where the bot's messages go now. */
    val webhook = ServerContent(viewModelScope, session.status) { session.api.botWebhooks()[botId] ?: ApiWebhook() }

    /** A new one, as large as it will be sent. */
    var picture by mutableStateOf<Bitmap?>(null)
        private set

    internal fun choosePicture(cropped: CroppedPicture) {
        viewModelScope.launch { picture = cropped.square() }
    }

    fun forgetPicture() {
        picture = null
    }

    internal fun create(type: BotType, entries: BotEntries) = saving.start {
        session.api.createBot(type, entries.name, entries.shortName, entries.url, entries.format, picture?.toPicture())
    }

    /** Sends only what's different, so that nothing is asked for what stays. */
    internal fun save(bot: User, shortName: String, entries: BotEntries) = saving.start {
        // Once Android has stopped the app in between, what it was isn't known anymore, and it's sent.
        val isSameWebhook = webhook.value?.let { it.url == entries.url && WebhookFormat.of(it.format) == entries.format } == true
        session.api.updateBot(
            bot.id,
            entries.name.takeIf { it != bot.name },
            entries.shortName.takeIf { it != shortName },
            entries.url.takeUnless { isSameWebhook },
            entries.format.takeUnless { isSameWebhook },
            picture?.toPicture(),
        )
    }
}
