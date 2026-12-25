package dev.ondt.zulix.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.recent.FolderFilter
import dev.ondt.zulix.core.recent.RecentFilters
import dev.ondt.zulix.core.recent.folderChoices
import dev.ondt.zulix.core.recent.hasFolders
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppFilterChip
import dev.ondt.zulix.ui.components.ChoiceMenu

// What's above Recent's rows: the title with its buttons, and the filters. What they have in common with the Inbox is in ListFilter.kt.

@Composable
fun RecentTopBar(onBack: (() -> Unit)?, viewModel: RecentViewModel = hiltViewModel()) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    val filter = viewModel.filter
    FilterTopBar(
        filter,
        stringResource(HomeView.RECENT.label),
        stringResource(R.string.recent_filter),
        (ui?.filters?.count ?: 0) + if (filter.text.isEmpty()) 0 else 1,
        onBack,
        onView = { viewModel.isViewOpen = true },
    )
}

private val RecentFilters.count get() = listOf(unread, followed, participated, folder != FolderFilter.Any).count { it }

@Composable
internal fun RecentFilterStrip(ui: RecentUiState, viewModel: RecentViewModel) {
    val filters = ui.filters
    val done = viewModel.filter.rememberDone()
    val choices = buildList<@Composable () -> Unit> {
        add {
            AppFilterChip(
                stringResource(R.string.recent_unread),
                filters.unread,
                {
                    viewModel.setUnread(!filters.unread)
                    done()
                },
                icon = R.drawable.ic_symbol_mark_chat_unread,
            )
        }
        add {
            AppFilterChip(
                stringResource(R.string.recent_followed),
                filters.followed,
                {
                    viewModel.setFollowed(!filters.followed)
                    done()
                },
                icon = R.drawable.ic_follow,
            )
        }
        add {
            AppFilterChip(
                stringResource(R.string.recent_took_part),
                filters.participated,
                {
                    viewModel.setParticipated(!filters.participated)
                    done()
                },
                icon = R.drawable.ic_symbol_person_edit,
            )
        }
        if (ui.realm.hasFolders || filters.folder != FolderFilter.Any) {
            add {
                FolderChip(ui.realm, filters.folder) {
                    viewModel.setFolder(it)
                    done()
                }
            }
        }
    }
    FilterStrip(viewModel.filter, setFilters(ui, viewModel), viewModel::resetFilters, choices)
}

@Composable
private fun FolderChip(realm: RealmState, folder: FolderFilter, onChoose: (FolderFilter) -> Unit) = Box {
    var isOpen by remember { mutableStateOf(false) }
    AppFilterChip(
        if (folder == FolderFilter.Any) stringResource(R.string.recent_folder) else folderName(folder, realm),
        folder != FolderFilter.Any,
        { isOpen = true },
        icon = R.drawable.ic_symbol_folder,
        opensMore = true,
    )
    ChoiceMenu(isOpen, { isOpen = false }, realm.folderChoices().map { it to folderName(it, realm) }, folder, onChoose)
}

/** What's typed, then the others in the order of their chips. */
@Composable
private fun setFilters(ui: RecentUiState, viewModel: RecentViewModel): List<SetFilter> {
    val filters = ui.filters
    return buildList {
        viewModel.filter.typed()?.let(::add)
        if (filters.unread) {
            add(SetFilter(R.drawable.ic_symbol_mark_chat_unread, stringResource(R.string.recent_unread)) { viewModel.setUnread(false) })
        }
        if (filters.followed) {
            add(SetFilter(R.drawable.ic_follow, stringResource(R.string.recent_followed)) { viewModel.setFollowed(false) })
        }
        if (filters.participated) {
            add(SetFilter(R.drawable.ic_symbol_person_edit, stringResource(R.string.recent_took_part)) { viewModel.setParticipated(false) })
        }
        if (filters.folder != FolderFilter.Any) {
            add(SetFilter(R.drawable.ic_symbol_folder, folderName(filters.folder, ui.realm)) { viewModel.setFolder(FolderFilter.Any) })
        }
    }
}

@Composable
private fun folderName(folder: FolderFilter, realm: RealmState) = when (folder) {
    FolderFilter.Any -> stringResource(R.string.recent_folder_any)
    FolderFilter.Uncategorized -> stringResource(R.string.recent_folder_uncategorized)
    is FolderFilter.Folder -> realm.folders[folder.id]?.name.orEmpty()
}
