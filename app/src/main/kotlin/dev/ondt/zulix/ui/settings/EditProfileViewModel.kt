package dev.ondt.zulix.ui.settings

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.graphics.scale
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.ProfileField
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.ServerRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import java.io.ByteArrayOutputStream
import javax.inject.Inject

@HiltViewModel
class EditProfileViewModel @Inject constructor(
    shown: ShownLogin,
    private val failures: UnseenFailures,
    @param:ApplicationContext private val context: Context,
) : ViewModel() {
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

    /** The picture at [uri], upright and small enough to work with, or null if it can't be read. */
    suspend fun loadPicture(uri: Uri): Bitmap? {
        val request = ImageRequest.Builder(context).data(uri).size(MAX_LOADED).allowHardware(false)
            .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED).build()
        return (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
    }

    /** The square of [picture] from [left] and [top], [size] long, becomes your picture. */
    fun setPicture(picture: Bitmap, left: Int, top: Int, size: Int) = saving.start {
        val (bytes, type) = withContext(Dispatchers.Default) {
            val square = Bitmap.createBitmap(picture, left, top, size, size)
            val shown = if (size > MAX_SENT) square.scale(MAX_SENT, MAX_SENT) else square
            val out = ByteArrayOutputStream()
            if (picture.hasAlpha()) {
                shown.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.toByteArray() to "image/png"
            } else {
                shown.compress(Bitmap.CompressFormat.JPEG, 92, out)
                out.toByteArray() to "image/jpeg"
            }
        }
        session.api.setAvatar(bytes, type)
    }

    private companion object {
        /** In pixels. A crop of a part of it is still sharper than the server keeps. */
        const val MAX_LOADED = 2048

        /** The server shrinks it to 500 pixels. A picture this large stays below its limit of a few megabytes. */
        const val MAX_SENT = 1000
    }
}
