package dev.ondt.zulix.ui.bots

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
import dev.ondt.zulix.core.model.Integration
import dev.ondt.zulix.core.model.IntegrationChoice
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.ServerContent
import kotlinx.coroutines.flow.StateFlow

@HiltViewModel(assistedFactory = IntegrationUrlViewModel.Factory::class)
class IntegrationUrlViewModel @AssistedInject constructor(@Assisted private val botId: Int, shown: ShownLogin, failures: UnseenFailures) :
    ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(botId: Int): IntegrationUrlViewModel
    }

    private val login = shown.get()
    val realmUrl get() = login.account.realmUrl
    val realm: StateFlow<RealmState?> = login.session.state
    val integrations = ServerContent(viewModelScope, login.session.status) { login.session.api.integrations() }
    val copying = failures.request(viewModelScope, login.session, R.string.unseen_bot)

    /** With the key in it, so it goes to the clipboard and nowhere else. */
    var url by mutableStateOf<String?>(null)
        private set

    fun makeUrl(choice: IntegrationChoice, service: Integration) {
        copying.reset()
        copying.start { url = choice.url(realmUrl, service, login.session.api.botApiKey(botId)) }
    }

    fun onCopied() {
        url = null
    }

    override fun onCleared() = copying.close()
}
