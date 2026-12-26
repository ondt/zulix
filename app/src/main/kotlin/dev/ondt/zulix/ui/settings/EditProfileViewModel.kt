package dev.ondt.zulix.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.ProfileField
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.ServerRequest
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import javax.inject.Inject

@HiltViewModel
class EditProfileViewModel @Inject constructor(shown: ShownLogin, private val failures: UnseenFailures) : ViewModel() {
    private val session = shown.get().session
    val realm: StateFlow<RealmState?> = session.state

    /** What the open form asks of the server. Each form starts with a new one. */
    var saving by mutableStateOf(newRequest())
        private set

    private fun newRequest(): ServerRequest = failures.request(viewModelScope, session, R.string.unseen_profile)

    /** The form closes. One that's still being saved goes on. */
    fun closeForm() {
        saving.close()
        saving = newRequest()
    }

    fun setName(name: String) = saving.start { session.api.setName(name) }

    /** Null clears it. */
    fun setField(field: ProfileField, value: String?) = saving.start {
        if (value.isNullOrEmpty()) session.api.removeProfileValue(field.id) else save(field, JsonPrimitive(value))
    }

    fun setPeople(field: ProfileField, userIds: List<Int>) = saving.start {
        if (userIds.isEmpty()) session.api.removeProfileValue(field.id) else save(field, JsonArray(userIds.map(::JsonPrimitive)))
    }

    private suspend fun save(field: ProfileField, value: JsonElement) = session.api.setProfileValue(field.id, value)

    fun removePicture() = saving.start { session.api.removeAvatar() }

    internal fun setPicture(picture: CroppedPicture) = saving.start { session.api.setAvatar(picture.square().toPicture()) }
}
