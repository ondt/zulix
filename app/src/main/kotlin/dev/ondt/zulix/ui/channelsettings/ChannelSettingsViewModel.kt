package dev.ondt.zulix.ui.channelsettings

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
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.ServerContent
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@HiltViewModel(assistedFactory = ChannelSettingsViewModel.Factory::class)
class ChannelSettingsViewModel @AssistedInject constructor(
    @Assisted private val channelId: Int,
    shown: ShownLogin,
    private val forms: ChannelSettingsForms,
    failures: UnseenFailures,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(channelId: Int): ChannelSettingsViewModel
    }

    private val login = shown.get()
    private val session = login.session
    val realm: StateFlow<RealmState?> = session.state
    val form = forms.of(login.account, channelId)
    val saving = failures.request(viewModelScope, session, R.string.unseen_channel_settings)

    /** Of archiving the channel, or taking that back. */
    val archiving = failures.request(viewModelScope, session, R.string.unseen_channel_settings)
    val subscribing = failures.request(viewModelScope, session, R.string.unseen_subscribe)

    /** You wanted to save it without a name. */
    var wasNameMissing by mutableStateOf(false)
        private set

    /** What the server says is another channel's name, which may be one you don't know of. */
    private var refusedName by mutableStateOf<String?>(null)
    val isNameRefused get() = refusedName != null && refusedName.equals(form.name.text.trim().toString(), ignoreCase = true)

    init {
        // For the first frame.
        realm.value?.channel(channelId)?.let(form::follow)
        viewModelScope.launch { form.follow(realm) }
    }

    fun hasName(): Boolean = form.name.text.isNotBlank().also { wasNameMissing = !it }

    fun save() {
        saving.reset()
        saving.start {
            // Again only what's left, if an earlier try did a part of it.
            val change = session.state.value?.let(form::changes) ?: return@start
            if (change.isEmpty) return@start
            try {
                session.api.updateChannel(channelId, change)
            } catch (e: ZulipException) {
                if (e.code == ZulipException.CHANNEL_ALREADY_EXISTS) refusedName = change.name
                throw e
            }
        }
    }

    fun archive() = archiving.start { session.api.archiveChannel(channelId) }

    fun unarchive() = archiving.start { session.api.unarchiveChannel(channelId) }

    fun subscribe() {
        val name = realm.value?.channel(channelId)?.name ?: return
        subscribing.reset()
        subscribing.start { session.api.subscribe(name) }
    }

    /** The channel's email address for messages from a sender, by its ID, or null for the server's own bot. */
    private val addresses = HashMap<Int?, ServerContent<String>>()

    fun address(senderId: Int?): ServerContent<String> = addresses.getOrPut(senderId) {
        ServerContent(viewModelScope, session.status) { session.api.channelEmailAddress(channelId, senderId) }
    }

    override fun onCleared() {
        // If it fails after this, it's all still there when the settings open again.
        if (!saving.isRunning) forms.drop(form)
    }
}
