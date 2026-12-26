package dev.ondt.zulix.ui.person

import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where everything about a person is.
 *
 * TODO: Only one of these will stay. Then this file and ProfileLookRow in the settings go. Without PAGE, so do ProfileScreen.kt
 *  with both of its screens and the short card in PersonCardSheet.kt. Without CARD, so do ViewerOverSheet.kt and the card's
 *  part for [CARD].
 */
enum class ProfileLook {
    /** On a screen of its own, which the card leads to. */
    PAGE,

    /** On the card itself, with the lists of channels and groups as steps of the same sheet. */
    CARD,
}

/** The chosen [ProfileLook], kept on this phone. */
@Singleton
class ProfileLooks @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.PROFILE_LOOK]

    val chosen: StateFlow<ProfileLook> =
        store.state { saved -> ProfileLook.entries.find { it.name == saved[LOOK] } ?: ProfileLook.PAGE }

    fun choose(look: ProfileLook) = store.change { it[LOOK] = look.name }

    private companion object {
        val LOOK = stringPreferencesKey("look")
    }
}

@HiltViewModel
class ProfileLookViewModel @Inject constructor(private val looks: ProfileLooks) : ViewModel() {
    val chosen: StateFlow<ProfileLook> = looks.chosen

    fun choose(look: ProfileLook) = looks.choose(look)
}
