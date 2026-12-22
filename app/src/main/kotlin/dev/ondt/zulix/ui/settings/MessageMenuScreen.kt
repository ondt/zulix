package dev.ondt.zulix.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.EmojiSection
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.EmojiImages
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.feed.EmojiPickerSheet
import dev.ondt.zulix.ui.feed.EmojiView
import dev.ondt.zulix.ui.feed.MessageAction
import dev.ondt.zulix.ui.feed.MessageMenu
import dev.ondt.zulix.ui.feed.QuickReactions
import dev.ondt.zulix.ui.home.MenuRow
import dev.ondt.zulix.ui.home.moved
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import sh.calvin.reorderable.ReorderableColumn
import javax.inject.Inject

@HiltViewModel
class MessageMenuViewModel @Inject constructor(private val menu: MessageMenu, sessions: SessionManager) : ViewModel() {
    private val login = sessions.requireLogin()
    private val session = login.session
    val realm: StateFlow<RealmState?> = session.state
    val reactions = menu.reactions
    val tiles = menu.tiles

    /** What each choice gives now, once counted. [QuickReactions.CUSTOM] is left out until it's first chosen. */
    val previews: StateFlow<Map<QuickReactions, List<Emoji>>> = menu.custom.map { custom ->
        (QuickReactions.entries - setOfNotNull(QuickReactions.CUSTOM.takeIf { custom == null })).associateWith { menu.emoji(it, session) }
    }.stateIn(viewModelScope, SharingStarted.Lazily, emptyMap())

    fun choose(reactions: QuickReactions) {
        // Your own list starts from what the row shows now.
        if (reactions == QuickReactions.CUSTOM && menu.custom.value == null) {
            chooseCustom(previews.value[menu.reactions.value] ?: menu.quickReactions.value)
        }
        menu.choose(reactions)
    }

    fun chooseCustom(emoji: List<Emoji>) = menu.chooseCustom(emoji, login.account)
    fun chooseTiles(tiles: List<MessageAction>) = menu.chooseTiles(tiles)

    suspend fun emojiSections(rowLength: Int): List<EmojiSection> = session.emojiSections(rowLength, EmojiImages.PICKER_FREQUENT_ROWS)
    val lastEmojiSections: List<EmojiSection>? get() = session.lastEmojiSections
}

/** What the menu of a message shows first: its quick reactions and its tiles. */
@Composable
fun MessageMenuScreen(onBack: () -> Unit, viewModel: MessageMenuViewModel = hiltViewModel()) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    val reactions by viewModel.reactions.collectAsStateWithLifecycle()
    val previews by viewModel.previews.collectAsStateWithLifecycle()
    val tiles by viewModel.tiles.collectAsStateWithLifecycle()
    val custom = previews[QuickReactions.CUSTOM].orEmpty()

    var picking by remember { mutableStateOf<Picking?>(null) }
    MessageMenuContent(
        realm,
        reactions,
        previews,
        tiles,
        onBack,
        viewModel::choose,
        viewModel::chooseCustom,
        onPickCustom = { picking = Picking(it) },
        viewModel::chooseTiles,
    )
    val now = realm
    picking?.let { (replaced) ->
        if (now != null) {
            EmojiPickerSheet(
                now,
                custom.toSet(),
                viewModel.lastEmojiSections,
                viewModel::emojiSections,
                { viewModel.chooseCustom(custom.with(it, replaced)) },
                { picking = null },
            )
        }
    }
}

/** What the emoji picker is open for: another emoji in the place of [replaced], or one more. */
private data class Picking(val replaced: Emoji?)

/** With [emoji] in the place of [replaced], or at the end. One that's there already trades places with it. */
private fun List<Emoji>.with(emoji: Emoji, replaced: Emoji?) = if (replaced == null) {
    (this + emoji).distinct()
} else {
    map {
        when (it) {
            replaced -> emoji
            emoji -> replaced
            else -> it
        }
    }
}

@Composable
fun MessageMenuContent(
    realm: RealmState?,
    reactions: QuickReactions,
    previews: Map<QuickReactions, List<Emoji>>,
    tiles: List<MessageAction>,
    onBack: () -> Unit,
    onChoose: (QuickReactions) -> Unit,
    onChooseCustom: (List<Emoji>) -> Unit,
    /** Opens the emoji picker for one to replace, or for one more. */
    onPickCustom: (Emoji?) -> Unit,
    onChooseTiles: (List<MessageAction>) -> Unit,
) = SettingsPage(stringResource(R.string.message_menu), onBack) {
    val muted = ZulixTheme.colors.textMuted
    val small = MaterialTheme.typography.bodySmall
    Section {
        SectionHeading(stringResource(R.string.quick_reactions))
        Column(Modifier.selectableGroup()) {
            for (choice in QuickReactions.entries) {
                val isSelected = choice == reactions
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .selectable(isSelected, role = Role.RadioButton, onClick = { onChoose(choice) }).padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(isSelected, onClick = null)
                    Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(choice.title))
                        choice.summary?.let { Text(stringResource(it), style = small, color = muted) }
                        val emoji = previews[choice].orEmpty()
                        val names = emoji.joinToString { it.name }
                        val size = EmojiImages.QUICK_REACTION_DP.dp
                        if (choice != QuickReactions.CUSTOM || emoji.isNotEmpty()) {
                            Row(Modifier.heightIn(min = size).semantics { contentDescription = names }, Arrangement.spacedBy(8.dp)) {
                                if (realm != null) emoji.forEach { EmojiView(it, realm, size) }
                            }
                        }
                    }
                }
            }
        }
        val help = if (reactions == QuickReactions.CUSTOM) {
            stringResource(R.string.quick_reactions_custom_help, QuickReactions.COUNT)
        } else {
            stringResource(R.string.quick_reactions_note)
        }
        Text(help, style = small, color = muted)
    }
    val custom = previews[QuickReactions.CUSTOM]
    if (reactions == QuickReactions.CUSTOM && realm != null && custom != null) {
        ReorderableRows(
            custom,
            onChooseCustom,
            name = { it.name },
            icon = { EmojiView(it, realm, 24.dp) },
            onClickLabel = stringResource(R.string.quick_reactions_replace),
            onClick = onPickCustom,
        )
        if (custom.size < QuickReactions.COUNT) {
            MenuRow(
                R.drawable.ic_plus,
                stringResource(R.string.quick_reactions_add),
                Modifier.clickable(role = Role.Button) { onPickCustom(null) },
            )
        }
    }
    SectionDivider()

    Section {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { SectionHeading(stringResource(R.string.quick_actions)) }
            TextButton({ onChooseTiles(MessageAction.defaultTiles) }, enabled = tiles != MessageAction.defaultTiles) {
                Text(stringResource(R.string.reset))
            }
        }
        Text(stringResource(R.string.quick_actions_help, MessageAction.MAX_TILES), style = small, color = muted)
    }
    ReorderableRows(
        tiles,
        onChooseTiles,
        name = { stringResource(it.look.label) },
        icon = { AppIcon(it.look.icon, size = 20.dp, tint = ZulixTheme.colors.icon) },
    )
    val rest = MessageAction.choosable - tiles.toSet()
    if (rest.isNotEmpty()) {
        Section { Text(stringResource(R.string.quick_actions_rest), style = small, color = muted) }
        rest.forEach { action ->
            val name = stringResource(action.look.label)
            MenuRow(action.look.icon, name) {
                AppIconButton(
                    R.drawable.ic_plus,
                    stringResource(R.string.add_tab, name),
                    { onChooseTiles(tiles + action) },
                    enabled = tiles.size < MessageAction.MAX_TILES,
                )
            }
        }
    }
}

/**
 * Rows to reorder and remove. Drag a handle, or tap it for the same moves in a menu. A screen
 * reader has them as actions of the row too.
 */
@Composable
private fun <T> ReorderableRows(
    rows: List<T>,
    onChange: (List<T>) -> Unit,
    name: @Composable (T) -> String,
    icon: @Composable (T) -> Unit,
    onClickLabel: String? = null,
    onClick: ((T) -> Unit)? = null,
) = ReorderableColumn(rows, onSettle = { from, to -> onChange(rows.moved(from, to)) }) { index, row, isDragging ->
    val title = name(row)
    val moves = listOfNotNull(
        (stringResource(R.string.move_up) to index - 1).takeIf { index > 0 },
        (stringResource(R.string.move_down) to index + 1).takeIf { index < rows.lastIndex },
    )
    ReorderableItem {
        Surface(shadowElevation = if (isDragging) 6.dp else 0.dp) {
            MenuRow(
                { icon(row) },
                title,
                Modifier.then(if (onClick == null) Modifier else Modifier.clickable(onClickLabel = onClickLabel) { onClick(row) })
                    .semantics(mergeDescendants = true) {
                        customActions = moves.map { (label, to) ->
                            CustomAccessibilityAction(label) {
                                onChange(rows.moved(index, to))
                                true
                            }
                        }
                    },
            ) {
                AppIconButton(R.drawable.ic_minus, stringResource(R.string.remove_tab, title), { onChange(rows - row) })
                Box {
                    var isOpen by remember { mutableStateOf(false) }
                    AppIconButton(
                        R.drawable.ic_grip_vertical,
                        stringResource(R.string.move_action, title),
                        { isOpen = true },
                        Modifier.draggableHandle(),
                        enabled = moves.isNotEmpty(),
                    )
                    DropdownMenu(isOpen, { isOpen = false }) {
                        moves.forEach { (label, to) ->
                            DropdownMenuItem({ Text(label) }, {
                                isOpen = false
                                onChange(rows.moved(index, to))
                            })
                        }
                    }
                }
            }
        }
    }
}
