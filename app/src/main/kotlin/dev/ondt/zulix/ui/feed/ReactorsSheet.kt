package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.session.Reactor
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.emojiByReactor
import dev.ondt.zulix.core.session.reactorsByEmoji
import dev.ondt.zulix.ui.LocalBuiltInParts
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SteadyMotion
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.components.isLastSheetStep
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberSheetCloser
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.rememberSlices
import dev.ondt.zulix.ui.sliced
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.launch

private val BottomPadding = 4.dp

/** On the "All" tab: how large a person's emoji are, and how many fit beside the name. */
private val PersonEmojiSize = 24.dp
private val PersonEmojiGap = 4.dp
private const val MAX_EMOJI_BESIDE_NAME = 5

/** The list has room for this many people even with fewer, for those with many emoji on the "All" tab. */
private const val MIN_PEOPLE = 3

/** The width of a :name: in a tab, as in a pill. */
private val TabNameMaxWidth = 160.dp

/** The message, while the feed has it and it has reactions. */
internal fun FeedUiState.reactedMessage(id: Long): Message? = feed.messages.find { it.id == id && it.reactions.isNotEmpty() }

/** Who reacted to the feed's message [messageId], as it changes. */
@Composable
fun ReactorsSheet(messageId: Long, held: Emoji?, viewModel: FeedViewModel, onDismiss: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val realm = state?.realm ?: return
    // Looked up each time, so the list stays current. When the last reaction goes, it stays as it was while it closes.
    val now = state?.reactedMessage(messageId)
    var last by remember(messageId) { mutableStateOf(now) }
    SideEffect { if (now != null) last = now }
    val message = now ?: last
    if (message == null) {
        LaunchedEffect(Unit) { onDismiss() }
    } else {
        ReactorsSheet(message, held, realm, isGone = now == null, onDismiss)
    }
}

/**
 * Who reacted to [message]: a tab for each reaction, in the order of the pills, and the people of
 * the chosen one, at first [held], or the first tab without it. The web app's tooltip gives their
 * order: you first, then the others as they reacted. With more than one reaction there's also a tab
 * with everyone, once each, with all their emoji, before the others. Swiping sideways goes to the
 * next tab's people. Holding a tab shows its emoji's name, as in the emoji picker.
 *
 * [isGone] says that the last reaction went. The sheet closes then, or with someone's card open in it, once you go back.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReactorsSheet(message: Message, held: Emoji?, realm: RealmState, isGone: Boolean, onDismiss: () -> Unit) {
    val groups = remember(message.reactions, realm) { realm.reactorsByEmoji(message.reactions) }
    val everyone = remember(message.reactions, realm) { realm.emojiByReactor(message.reactions) }
    val hasAll = groups.size > 1
    // Null is everyone.
    val tabs = if (hasAll) listOf(null) + groups else groups
    val keys = tabs.map { tabKey(it?.first) }
    var chosen by rememberSaveable { mutableStateOf(tabKey(held ?: groups.singleOrNull()?.first)) }
    var named by remember { mutableStateOf<Emoji?>(null) }
    // The pager reads how many pages there are and what they are at different times, so both have to
    // come from here: with the tabs of an earlier composition, it could ask for one that isn't there.
    val pages by rememberUpdatedState(tabs)
    val pager = remember { PagerState(keys.indexOf(chosen).coerceAtLeast(0)) { pages.size } }
    // The pager stays on the same reaction as others come and go. When the chosen one goes, everyone
    // is shown, and stays if it comes back.
    val isLost = chosen !in keys
    SideEffect { if (isLost) pager.requestScrollToPage(0) }
    LaunchedEffect(pager, isLost) {
        // Where a swipe or a tap is going, so the tabs passed on the way there aren't chosen.
        snapshotFlow { pager.targetPage }.collect { page ->
            if (page !in pages.indices) return@collect
            val key = tabKey(pages[page]?.first)
            if (key != chosen) named = null
            chosen = key
        }
    }
    val scope = rememberCoroutineScope()
    val pageSpec = SteadyMotion.defaultSpatialSpec<Float>()

    // Everyone's emoji go below their name if anyone's don't fit beside it. Then they stay there, so
    // that the list doesn't change its look while it's open.
    val needsBelow = realm.showsEmojiAsText || isLargeFont() ||
        everyone.any { (_, emoji) -> emoji.size > MAX_EMOJI_BESIDE_NAME }
    var wasBelow by remember { mutableStateOf(needsBelow) }
    LaunchedEffect(needsBelow) { if (needsBelow) wasBelow = true }
    val isBelow = needsBelow || wasBelow

    // Opens in full, as its height is limited below.
    AppBottomSheet(onDismiss, rememberFullSheetState(), title = stringResource(R.string.reactions)) {
        val close = rememberSheetCloser()
        val isOver = isGone && isLastSheetStep()
        LaunchedEffect(isOver) { if (isOver) close {} }
        val openPerson = LocalContentEnvironment.current.onOpenPerson
        fun open(person: Reactor) = openPerson(person.userId, message.conversation)
        ReactionTabs(tabs, keys, everyone.size, keys.indexOf(chosen).coerceAtLeast(0), realm, onShowName = { named = it }) { page ->
            named = null
            scope.launch { pager.animateScrollToPage(page, animationSpec = pageSpec) }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // The same height on every tab, with room for everyone, so that the sheet doesn't jump between them.
            val most = if (maxHeight < 480.dp) maxHeight else maxHeight * 0.7f
            val height = peopleHeight(everyone.size, isBelow).coerceAtMost(most)
            val slices = rememberSlices(pager, LocalBuiltInParts.current)
            HorizontalPager(pager, Modifier.fillMaxWidth().height(height).sliced(slices), key = { tabKey(pages[it]?.first) }) { page ->
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = BottomPadding)) {
                    val group = pages.getOrNull(page)
                    if (group != null) {
                        groupItems(group.second, key = { it.userId }) { person, shapes ->
                            PersonRow(person, realm, { open(person) }, shapes)
                        }
                    } else {
                        groupItems(everyone, key = { (reactor, _) -> reactor.userId }) { (reactor, emoji), shapes ->
                            if (isBelow) {
                                PersonRow(
                                    reactor,
                                    realm,
                                    { open(reactor) },
                                    shapes,
                                    below = { PersonEmoji(emoji, realm, Modifier.padding(top = PersonEmojiGap)) },
                                )
                            } else {
                                PersonRow(reactor, realm, { open(reactor) }, shapes, beside = { PersonEmoji(emoji, realm) })
                            }
                        }
                    }
                }
            }
            EmojiName(named, realm, Modifier.align(Alignment.BottomCenter), onDone = { named = null })
        }
    }
}

/** A reaction's tab and page. Null is everyone. An emoji may go by several names. */
private fun tabKey(emoji: Emoji?) = emoji?.let { "${it.type} ${it.code}" } ?: "all"

/**
 * The height of the list with [people] on it, and at least [MIN_PEOPLE], each with their name on one
 * line and, if [isBelow], a line of emoji below it.
 */
@Composable
private fun peopleHeight(people: Int, isBelow: Boolean): Dp = with(LocalDensity.current) {
    val name = MaterialTheme.typography.bodyLarge.lineHeight.toDp()
    val content = if (isBelow) name + PersonEmojiGap + PersonEmojiSize else name
    val padding = with(ListItemDefaults.ContentPadding) { calculateTopPadding() + calculateBottomPadding() }
    val row = maxOf(content, PersonRowAvatar) + padding
    val count = people.coerceAtLeast(MIN_PEOPLE)
    row * count + ListItemDefaults.SegmentedGap * (count - 1) + GroupMargin + BottomPadding
}

@Composable
private fun ReactionTabs(
    /** Null is everyone. */
    tabs: List<Pair<Emoji, List<Reactor>>?>,
    keys: List<String>,
    /** How many people reacted. */
    everyone: Int,
    index: Int,
    realm: RealmState,
    onShowName: (Emoji) -> Unit,
    onChoose: (Int) -> Unit,
) {
    // The chosen tab goes a little in from the edge, so that the one before it shows too.
    val inset = with(LocalDensity.current) { 72.dp.roundToPx() }
    val list = rememberLazyListState(index, if (index == 0) 0 else -inset)
    LaunchedEffect(keys[index]) {
        if (list.layoutInfo.visibleItemsInfo.isNotEmpty()) list.animateScrollToItem(index, if (index == 0) 0 else -inset)
    }
    LazyRow(
        Modifier.fillMaxWidth().selectableGroup(),
        list,
        contentPadding = PaddingValues(start = SheetMargin, end = SheetMargin, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        itemsIndexed(tabs, key = { i, _ -> keys[i] }) { i, group ->
            if (group == null) {
                val all = stringResource(R.string.reactors_all)
                val people = pluralStringResource(R.plurals.reactors_people, everyone, everyone)
                ReactionTab(i == index, "$all, $people", { onChoose(i) }, onShowName = null) {
                    TabText(all, i == index)
                    TabText("$everyone", i == index)
                }
            } else {
                val (emoji, people) = group
                val count = people.size
                val description = pluralStringResource(R.plurals.reaction_count, count, emoji.name, count)
                // Without a picture, the tab has the name on it already.
                val hasPicture = !realm.showsEmojiAsText && (emoji.text != null || realm.emojiUrls(emoji).isNotEmpty())
                ReactionTab(i == index, description, { onChoose(i) }, { onShowName(emoji) }.takeIf { hasPicture }) {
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
            .background(if (isChosen) MaterialTheme.colorScheme.secondaryContainer else colors.reactionBackground)
            .border(if (isChosen) 1.5.dp else 1.dp, if (isChosen) MaterialTheme.colorScheme.primary else colors.reactionBorder, CircleShape)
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
    color = if (isChosen) MaterialTheme.colorScheme.onSurface else ZulixTheme.colors.reactionText,
    fontWeight = if (isChosen) FontWeight.Medium else FontWeight.Normal,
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                EmojiView(it, realm, PersonEmojiSize, Modifier.widthIn(max = 120.dp))
            }
        }
    }
}
