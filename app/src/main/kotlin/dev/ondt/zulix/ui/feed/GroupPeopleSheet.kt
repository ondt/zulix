package dev.ondt.zulix.ui.feed

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.pluralStringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.Presence
import dev.ondt.zulix.core.session.PresenceStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import kotlinx.coroutines.flow.StateFlow

/** Everyone in a group conversation, you included. A tap on someone goes on to their card. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GroupPeopleSheet(group: Conversation.Direct, realm: RealmState, presence: StateFlow<Presence?>, onDismiss: () -> Unit) {
    val people = remember(group, realm.selfUserId) { group.otherUserIds + realm.selfUserId }
    val title = pluralStringResource(R.plurals.direct_people, people.size, people.size)
    val current = presence.collectAsStateWithLifecycle()
    val presenceOf: (User) -> PresenceStatus? = remember(current) { { current.value?.of(it) } }
    // Opens in full, as the list's height is limited.
    AppBottomSheet(onDismiss, rememberFullSheetState(), title = title) {
        SheetTitle(title)
        val environment = LocalContentEnvironment.current
        PeopleList(people, realm, presenceOf = presenceOf) { environment.onOpenPerson(it, group) }
    }
}
