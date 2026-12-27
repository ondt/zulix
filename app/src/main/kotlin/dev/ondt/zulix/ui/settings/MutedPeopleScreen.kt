package dev.ondt.zulix.ui.settings

import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.EmptyMessage
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.ListedPerson
import dev.ondt.zulix.ui.components.NoMatches
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.UserPicture
import dev.ondt.zulix.ui.components.WithDeactivation
import dev.ondt.zulix.ui.components.emptyItem
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.home.hasWords

/** Everyone you muted. */
@Composable
fun MutedPeopleScreen(onBack: () -> Unit, viewModel: AccountSettingsViewModel = hiltViewModel()) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    MutedPeopleContent(realm, onBack, viewModel::unmute)
}

@Composable
fun MutedPeopleContent(realm: RealmState?, onBack: () -> Unit, onUnmute: (userId: Int) -> Unit) {
    val filter = rememberTextFieldState()
    val query = filter.text.trim().toString()
    val all = remember(realm?.mutedUserIds, realm?.users) {
        realm?.mutedUserIds.orEmpty().mapNotNull { realm?.users?.get(it) }
            .sortedWith(compareBy<User, String>(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.id })
    }
    val shown = remember(all, query) { if (query.isEmpty()) all else all.filter { it.name.hasWords(query) } }
    ListPage(stringResource(R.string.muted_people), onBack, filter) {
        if (realm == null) {
            item(key = "connecting") { GroupNote(stringResource(R.string.settings_connecting)) }
            return@ListPage
        }
        if (all.isEmpty()) {
            emptyItem { EmptyMessage(R.drawable.ic_symbol_person_off, stringResource(R.string.muted_people_none)) }
            return@ListPage
        }
        // It stays while there's text in it, however few are left.
        if (all.size >= FILTERED_FROM || query.isNotEmpty()) {
            item(key = "filter") { ListFilterField(filter, stringResource(R.string.muted_people_filter)) }
        }
        groupItems(shown, key = { it.id }, contentType = { "person" }, modifier = { Modifier.animateItem() }) { user, shapes ->
            ListedPerson(
                user,
                realm,
                shapes,
                picture = {
                    WithDeactivation(user, MaterialTheme.colorScheme.surfaceContainer) {
                        UserPicture(user, 40.dp)
                    }
                },
                buttons = { TextAction(stringResource(R.string.muted_people_unmute), { onUnmute(user.id) }) },
            )
        }
        if (shown.isEmpty()) emptyItem(isAtTop = true) { NoMatches() }
    }
}
