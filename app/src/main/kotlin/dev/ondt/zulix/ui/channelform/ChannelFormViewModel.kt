package dev.ondt.zulix.ui.channelform

import androidx.compose.runtime.Composable
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.channelsettings.ChannelSettingsForms
import dev.ondt.zulix.ui.createchannel.NewChannelForms
import dev.ondt.zulix.ui.home.HomeStates
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** For the pages that a form's first page leads to: of the channel with [channelId], or of the new one. */
@HiltViewModel(assistedFactory = ChannelFormViewModel.Factory::class)
class ChannelFormViewModel @AssistedInject constructor(
    @Assisted channelId: Int?,
    shown: ShownLogin,
    newForms: NewChannelForms,
    settingsForms: ChannelSettingsForms,
    states: HomeStates,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(channelId: Int?): ChannelFormViewModel
    }

    private val login = shown.get()
    val realm: StateFlow<RealmState?> = login.session.state
    val form: ChannelForm = if (channelId == null) {
        newForms.of(login.account)
    } else {
        settingsForms.of(login.account, channelId).also { form -> viewModelScope.launch { form.follow(realm) } }
    }

    /** Everyone and every channel, worked out ahead. */
    val choices = states.picker(login)
}

@Composable
internal fun channelFormViewModel(channelId: Int?): ChannelFormViewModel =
    hiltViewModel<ChannelFormViewModel, ChannelFormViewModel.Factory> { it.create(channelId) }
