package dev.ondt.zulix.ui.components

import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import dev.ondt.zulix.data.Account
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Forms with several pages, one for each account and [kind][of], so that they outlive the pages, and Android stopping the app
 * doesn't lose what's in them.
 */
abstract class AccountForms<Form : Any, Saved>(
    handle: SavedStateHandle,
    /** What they're saved as. */
    name: String,
    serializer: KSerializer<Saved>,
    private val make: (userId: Int, kind: String, Saved?) -> Form,
    private val save: (Form) -> Saved,
) {
    private val forms = HashMap<String, Form>()

    /** Those that weren't opened since the app started again, maybe of an account that isn't open now. */
    private val left = HashMap<String, Saved>()

    init {
        val all = MapSerializer(String.serializer(), serializer)
        handle.get<Bundle>(name)?.getString(name)?.let { text ->
            // Another version of the app may have saved them in its own way.
            try {
                left += Json.decodeFromString(all, text)
            } catch (_: IllegalArgumentException) {
            }
        }
        handle.setSavedStateProvider(name) {
            Bundle().apply { putString(name, Json.encodeToString(all, left + forms.mapValues { (_, form) -> save(form) })) }
        }
    }

    fun of(account: Account, kind: String = ""): Form =
        (account.key.name + kind).let { key -> forms.getOrPut(key) { make(account.key.userId, kind, left.remove(key)) } }

    /** The form was used, or left. */
    fun drop(form: Form) {
        forms.values.removeAll { it === form }
    }
}
