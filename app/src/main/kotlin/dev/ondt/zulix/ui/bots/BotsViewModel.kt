package dev.ondt.zulix.ui.bots

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ApiWebhook
import dev.ondt.zulix.core.model.BotType
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.toolConfig
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.FileDownloads
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.components.ServerRequest
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/** The keys are only here: neither saved nor kept once what shows them closes. */
@HiltViewModel
class BotsViewModel @Inject constructor(
    shown: ShownLogin,
    private val failures: UnseenFailures,
    @param:ApplicationContext private val context: Context,
) : ViewModel() {
    class ShownKey(val key: String, val file: String)

    /** What became of a file with keys. */
    sealed interface MadeFile {
        class Saved(val folder: String) : MadeFile
        class Shared(val file: FileDownloads.Shared, val name: String) : MadeFile
    }

    private val login = shown.get()
    private val api get() = login.session.api
    val realm: StateFlow<RealmState?> = login.session.state

    /** Where outgoing webhooks send messages. */
    val webhooks = ServerContent(viewModelScope, login.session.status) { api.botWebhooks() }

    var shownKey by mutableStateOf<ShownKey?>(null)
        private set

    var madeFile by mutableStateOf<MadeFile?>(null)
        private set

    /** Of the open sheet or page. */
    var request by mutableStateOf(newRequest())
        private set

    /** Of the open question. */
    var asked by mutableStateOf(newRequest())
        private set

    private fun newRequest(): ServerRequest = failures.request(viewModelScope, login.session, R.string.unseen_bot)

    fun closeSheet() {
        request.close()
        request = newRequest()
        closeKey()
    }

    fun closeQuestion() {
        asked.close()
        asked = newRequest()
    }

    fun closeKey() {
        shownKey = null
    }

    fun onFileTold() {
        madeFile = null
    }

    /** Asks for something with the [ServerRequest] that's open, which can be used again, and gives it to [use] if that's still so. */
    private fun <T> ask(ask: suspend () -> T, use: (T) -> Unit) {
        val open = request
        open.reset()
        open.start {
            val result = ask()
            if (request === open) use(result)
        }
    }

    fun showKey(bot: User) = ask({ api.botApiKey(bot.id).let { ShownKey(it, fileOf(bot, it)) } }) { shownKey = it }

    fun renewKey(bot: User) {
        val sheet = request
        asked.start {
            val key = api.regenerateBotApiKey(bot.id)
            val file = fileOf(bot, key)
            if (request === sheet) shownKey = ShownKey(key, file)
        }
    }

    fun deactivate(bot: User) = asked.start { api.deactivateBot(bot.id) }

    fun reactivate(bot: User) = asked.start { api.reactivateUser(bot.id) }

    fun makeFile(bot: User, isShared: Boolean) = ask({ make("zuliprc", isShared) { fileOf(bot, api.botApiKey(bot.id)) } }) { madeFile = it }

    /** The settings of Zulip's Botserver, which answers for all of [bots]. */
    fun makeBotserverFile(bots: List<User>, isShared: Boolean) = ask({
        make("botserverrc", isShared) {
            val webhooks = api.botWebhooks()
            bots.map { config(it, api.botApiKey(it.id), webhooks[it.id], isBotserver = true) }.joinToString("")
        }
    }) { madeFile = it }

    private suspend fun make(name: String, isShared: Boolean, content: suspend () -> String): MadeFile {
        val text = content()
        return if (isShared) {
            MadeFile.Shared(FileDownloads.shareText(context, name, text), name)
        } else {
            MadeFile.Saved(FileDownloads.saveText(context, name, text))
        }
    }

    private suspend fun fileOf(bot: User, key: String): String =
        config(bot, key, if (bot.botType == BotType.OUTGOING_WEBHOOK) api.botWebhooks()[bot.id] else null)

    private fun config(bot: User, key: String, webhook: ApiWebhook?, isBotserver: Boolean = false) =
        toolConfig(bot.email, key, login.account.realmUrl, webhook?.token, isBotserver)

    override fun onCleared() = closeSheet()
}
