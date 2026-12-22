package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.session.Reactor
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.emojiByReactor
import dev.ondt.zulix.core.session.reactorsByEmoji
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.theme.ZulixTheme

private val SheetPadding = PersonRowSizes.SidePadding
private val RowPadding = PersonRowSizes.VerticalPadding

/** On the "All" tab: how large a person's emoji are, and how many fit beside the name. */
private val PersonEmojiSize = 24.dp
private val PersonEmojiGap = 4.dp
private const val MAX_EMOJI_BESIDE_NAME = 5

/** From this font size on, none fit beside the name, which needs the width. */
private const val LARGE_FONT = 1.3f

/** The list has room for this many people even with fewer, for those with many emoji on the "All" tab. */
private const val MIN_PEOPLE = 3

/** The width of a :name: in a tab, as in a pill. */
private val TabNameMaxWidth = 160.dp

/**
 * Who reacted to [message]: a tab for each reaction, in the order of the pills, and the people of
 * the chosen one, at first [held]. The web app's tooltip gives their order: you first, then the
 * others as they reacted. With more than one reaction there's also a tab with everyone, once each,
 * with all their emoji. Holding a tab shows its emoji's name, as in the emoji picker.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReactorsSheet(message: Message, held: Emoji, realm: RealmState, onDismiss: () -> Unit) {
    val groups = remember(message.reactions, realm) { realm.reactorsByEmoji(message.reactions) }
    val everyone = remember(message.reactions, realm) { realm.emojiByReactor(message.reactions) }
    // Null is everyone.
    var chosen by rememberSaveable(stateSaver = ChosenSaver) { mutableStateOf<Emoji?>(held) }
    var named by remember { mutableStateOf<Emoji?>(null) }
    val hasAll = groups.size > 1
    val group = groups.find { it.first == chosen } ?: groups.first().takeUnless { hasAll }
    // When the chosen reaction goes, everyone is shown, and stays if it comes back.
    LaunchedEffect(group?.first) { chosen = group?.first }

    // Everyone's emoji go below their name if anyone's don't fit beside it. Then they stay there, so
    // that the list doesn't change its look while it's open.
    val needsBelow = realm.showsEmojiAsText || LocalDensity.current.fontScale >= LARGE_FONT ||
        everyone.any { (_, emoji) -> emoji.size > MAX_EMOJI_BESIDE_NAME }
    var wasBelow by remember { mutableStateOf(needsBelow) }
    LaunchedEffect(needsBelow) { if (needsBelow) wasBelow = true }
    val isBelow = needsBelow || wasBelow

    val environment = LocalContentEnvironment.current

    // In place of this sheet, rather than one over the other.
    fun open(person: Reactor) {
        onDismiss()
        environment.onOpenPerson(person.userId, message.conversation)
    }

    // Opens in full, as its height is limited below.
    AppBottomSheet(onDismiss, rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        ReactionTabs(groups, everyone.size.takeIf { hasAll }, group?.first, realm, onShowName = { named = it }) {
            chosen = it
            named = null
        }
        HorizontalDivider(color = ZulixTheme.colors.divider)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // The same height on every tab, with room for everyone, so that the sheet doesn't jump between them.
            val most = if (maxHeight < 480.dp) maxHeight else maxHeight * 0.7f
            val height = peopleHeight(everyone.size, isBelow).coerceAtMost(most)
            key(group?.first) {
                LazyColumn(Modifier.fillMaxWidth().height(height), contentPadding = PaddingValues(vertical = RowPadding)) {
                    if (group != null) {
                        items(group.second, key = { it.userId }) { PersonRow(it, realm, { open(it) }) }
                    } else {
                        items(everyone, key = { (reactor, _) -> reactor.userId }) { (reactor, emoji) ->
                            if (isBelow) {
                                PersonRow(
                                    reactor,
                                    realm,
                                    { open(reactor) },
                                    below = { PersonEmoji(emoji, realm, Modifier.padding(top = PersonEmojiGap)) },
                                )
                            } else {
                                PersonRow(reactor, realm, { open(reactor) }, beside = { PersonEmoji(emoji, realm) })
                            }
                        }
                    }
                }
            }
            EmojiName(named, realm, Modifier.align(Alignment.BottomCenter), onDone = { named = null })
        }
    }
}

private val ChosenSaver = listSaver<Emoji?, String>(
    save = { if (it == null) emptyList() else listOf(it.type, it.code, it.name) },
    restore = { if (it.isEmpty()) null else Emoji(it[0], it[1], it[2]) },
)

/**
 * The height of the list with [people] on it, and at least [MIN_PEOPLE], each with their name on one
 * line and, if [isBelow], a line of emoji below it.
 */
@Composable
private fun peopleHeight(people: Int, isBelow: Boolean): Dp = with(LocalDensity.current) {
    val name = MaterialTheme.typography.bodyLarge.lineHeight.toDp()
    val row = if (isBelow) {
        name + PersonEmojiGap + PersonEmojiSize + PersonRowSizes.TallVerticalPadding * 2
    } else {
        maxOf(name, PersonRowSizes.Avatar) + RowPadding * 2
    }
    row * people.coerceAtLeast(MIN_PEOPLE) + RowPadding * 2
}

@Composable
private fun ReactionTabs(
    groups: List<Pair<Emoji, List<Reactor>>>,
    /** How many people reacted, or null to leave out the tab with everyone. */
    everyone: Int?,
    chosen: Emoji?,
    realm: RealmState,
    onShowName: (Emoji) -> Unit,
    onChoose: (Emoji?) -> Unit,
) {
    val tabs = if (everyone == null) groups.map { it.first } else listOf(null) + groups.map { it.first }
    val index = tabs.indexOf(chosen).coerceAtLeast(0)
    // The chosen tab goes a little in from the edge, so that the one before it shows too.
    val inset = with(LocalDensity.current) { 72.dp.roundToPx() }
    val list = rememberLazyListState(index, if (index == 0) 0 else -inset)
    LaunchedEffect(chosen) {
        if (list.layoutInfo.visibleItemsInfo.isNotEmpty()) list.animateScrollToItem(index, if (index == 0) 0 else -inset)
    }
    LazyRow(
        Modifier.fillMaxWidth().selectableGroup(),
        list,
        contentPadding = PaddingValues(start = SheetPadding, end = SheetPadding, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        itemsIndexed(tabs, key = { _, emoji -> emoji?.let { "${it.type} ${it.code}" } ?: "all" }) { i, emoji ->
            if (emoji == null) {
                val all = stringResource(R.string.reactors_all)
                val people = pluralStringResource(R.plurals.reactors_people, everyone ?: 0, everyone ?: 0)
                ReactionTab(i == index, "$all, $people", { onChoose(null) }, onShowName = null) {
                    TabText(all, i == index)
                    TabText("$everyone", i == index)
                }
            } else {
                val count = groups.first { it.first == emoji }.second.size
                val description = pluralStringResource(R.plurals.reaction_count, count, emoji.name, count)
                // Without a picture, the tab has the name on it already.
                val hasPicture = !realm.showsEmojiAsText && (emoji.text != null || realm.emojiUrls(emoji).isNotEmpty())
                ReactionTab(i == index, description, { onChoose(emoji) }, { onShowName(emoji) }.takeIf { hasPicture }) {
                    if (realm.showsEmojiAsText) {
                        TabText(":${emoji.name}:", i == index, Modifier.widthIn(max = TabNameMaxWidth))
                    } else {
                        EmojiView(emoji, realm, 24.dp, Modifier.widthIn(max = TabNameMaxWidth))
                    }
                    TabText("$count", i == index)
                }
            }
        }
    }
}

/** A larger reaction pill. The chosen one has the fill of the app's other selected tabs, and a ring in the brand color. */
@Composable
private fun ReactionTab(
    isChosen: Boolean,
    description: String,
    onClick: () -> Unit,
    onShowName: (() -> Unit)?,
    content: @Composable () -> Unit,
) {
    val colors = ZulixTheme.colors
    Row(
        Modifier
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .background(if (isChosen) colors.inputPill else colors.reactionBackground)
            .border(if (isChosen) 1.5.dp else 1.dp, if (isChosen) colors.brandText else colors.reactionBorder, CircleShape)
            .emojiClickable(Role.Tab, onClick, onShowName)
            .semantics {
                contentDescription = description
                selected = isChosen
            }
            .heightIn(min = 40.dp)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
private fun TabText(text: String, isChosen: Boolean, modifier: Modifier = Modifier) = Text(
    text,
    modifier.clearAndSetSemantics {},
    color = if (isChosen) ZulixTheme.colors.text else ZulixTheme.colors.reactionText,
    fontWeight = if (isChosen) FontWeight.SemiBold else FontWeight.Normal,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    style = MaterialTheme.typography.bodyLarge,
)

@Composable
private fun PersonEmoji(emoji: List<Emoji>, realm: RealmState, modifier: Modifier = Modifier) {
    val names = emoji.joinToString(", ") { it.name }
    FlowRow(
        modifier.semantics { contentDescription = names },
        horizontalArrangement = Arrangement.spacedBy(if (realm.showsEmojiAsText) 8.dp else PersonEmojiGap),
        verticalArrangement = Arrangement.spacedBy(PersonEmojiGap),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        emoji.forEach {
            if (realm.showsEmojiAsText) {
                Text(
                    ":${it.name}:",
                    Modifier.clearAndSetSemantics {},
                    color = ZulixTheme.colors.textMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                EmojiView(it, realm, PersonEmojiSize, Modifier.widthIn(max = 120.dp))
            }
        }
    }
}
