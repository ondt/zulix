package dev.ondt.zulix.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.EmojiImages
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.ui.components.AddButton
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupChoice
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.IconAlignment
import dev.ondt.zulix.ui.components.ReorderableRows
import dev.ondt.zulix.ui.feed.EmojiChoices
import dev.ondt.zulix.ui.feed.EmojiPickerSheet
import dev.ondt.zulix.ui.feed.EmojiView
import dev.ondt.zulix.ui.feed.MessageAction
import dev.ondt.zulix.ui.feed.MessageMenu
import dev.ondt.zulix.ui.feed.QuickReactions
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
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

    /** Set while the emoji picker is open. */
    var picking by mutableStateOf<Picking?>(null)

    /** Opens the emoji picker for another emoji in the place of [replaced], or one more. */
    fun pick(replaced: Emoji?) {
        picking = Picking(replaced, EmojiChoices(session, viewModelScope))
    }

    class Picking(val replaced: Emoji?, val choices: EmojiChoices)
}

/** What the menu of a message shows first: its quick reactions and its tiles. */
@Composable
fun MessageMenuScreen(onBack: () -> Unit, viewModel: MessageMenuViewModel = hiltViewModel()) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    val reactions by viewModel.reactions.collectAsStateWithLifecycle()
    val previews by viewModel.previews.collectAsStateWithLifecycle()
    val tiles by viewModel.tiles.collectAsStateWithLifecycle()
    val custom = previews[QuickReactions.CUSTOM].orEmpty()

    MessageMenuContent(
        realm,
        reactions,
        previews,
        tiles,
        onBack,
        viewModel::choose,
        viewModel::chooseCustom,
        onPickCustom = viewModel::pick,
        viewModel::chooseTiles,
    )
    val now = realm
    viewModel.picking?.let { picking ->
        if (now != null) {
            EmojiPickerSheet(
                now,
                custom.toSet(),
                picking.choices,
                { viewModel.chooseCustom(custom.with(it, picking.replaced)) },
                { viewModel.picking = null },
            )
        }
    }
}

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
    GroupHeading(stringResource(R.string.quick_reactions))
    Group(Modifier.selectableGroup()) {
        for (choice in QuickReactions.entries) {
            GroupChoice(
                stringResource(choice.title),
                isSelected = choice == reactions,
                onSelect = { onChoose(choice) },
                below = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        choice.summary?.let { Text(stringResource(it)) }
                        val emoji = previews[choice].orEmpty()
                        val names = emoji.joinToString { it.name }
                        val size = EmojiImages.QUICK_REACTION_DP.dp
                        if (choice != QuickReactions.CUSTOM || emoji.isNotEmpty()) {
                            Row(Modifier.heightIn(min = size).semantics { contentDescription = names }, Arrangement.spacedBy(8.dp)) {
                                if (realm != null) emoji.forEach { EmojiView(it, realm, size) }
                            }
                        }
                    }
                },
            )
        }
    }
    val help = if (reactions == QuickReactions.CUSTOM) {
        stringResource(R.string.quick_reactions_custom_help, QuickReactions.COUNT)
    } else {
        stringResource(R.string.quick_reactions_note)
    }
    GroupNote(help)
    val custom = previews[QuickReactions.CUSTOM]
    if (reactions == QuickReactions.CUSTOM && realm != null && custom != null) {
        Group {
            ReorderableRows(
                custom,
                onChooseCustom,
                name = { it.name },
                lead = { EmojiView(it, realm, 24.dp) },
                onClickLabel = stringResource(R.string.quick_reactions_replace),
                onClick = onPickCustom,
            )
            if (custom.size < QuickReactions.COUNT) {
                GroupRow(
                    stringResource(R.string.quick_reactions_add),
                    Modifier.semantics { role = Role.Button },
                    icon = R.drawable.ic_symbol_add_circle,
                    onClick = { onPickCustom(null) },
                )
            }
        }
    }

    GroupHeading(stringResource(R.string.quick_actions)) {
        TextButton({ onChooseTiles(MessageAction.defaultTiles) }, enabled = tiles != MessageAction.defaultTiles) {
            Text(stringResource(R.string.reset))
        }
    }
    Group {
        ReorderableRows(
            tiles,
            onChooseTiles,
            name = { stringResource(it.look.label) },
            lead = { ActionIcon(it) },
        )
    }
    GroupNote(stringResource(R.string.quick_actions_help, MessageAction.MAX_TILES))
    val rest = MessageAction.choosable - tiles.toSet()
    if (rest.isNotEmpty()) {
        GroupHeading(stringResource(R.string.quick_actions_rest))
        Group {
            for (action in rest) {
                val name = stringResource(action.look.label)
                GroupRow(
                    name,
                    lead = { ActionIcon(action) },
                    verticalAlignment = IconAlignment,
                    buttons = { AddButton(name, { onChooseTiles(tiles + action) }, tiles.size < MessageAction.MAX_TILES) },
                )
            }
        }
    }
}

/** Zulip's icons fill their squares, so they're drawn smaller than Material's, in as much room. */
@Composable
private fun ActionIcon(action: MessageAction) =
    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { AppIcon(action.look.icon, size = 20.dp) }
