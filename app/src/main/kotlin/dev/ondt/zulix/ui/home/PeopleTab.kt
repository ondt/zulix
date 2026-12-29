package dev.ondt.zulix.ui.home

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.PeopleGroup
import dev.ondt.zulix.core.session.PeopleSection
import dev.ondt.zulix.core.session.PresenceStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.Unreads
import dev.ondt.zulix.ui.LocalPlace
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.collectWhileShown
import dev.ondt.zulix.ui.collectWithoutUnreads
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.ChoiceGroup
import dev.ondt.zulix.ui.components.ConnectionBanner
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupSwitch
import dev.ondt.zulix.ui.components.ListedPerson
import dev.ondt.zulix.ui.components.LoadingSpinner
import dev.ondt.zulix.ui.components.NoMatches
import dev.ondt.zulix.ui.components.PresenceDot
import dev.ondt.zulix.ui.components.PresenceRingWidth
import dev.ondt.zulix.ui.components.RefreshFailed
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.components.UserPicture
import dev.ondt.zulix.ui.components.ViewSheet
import dev.ondt.zulix.ui.components.WithCheckingLine
import dev.ondt.zulix.ui.components.WithPresence
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.emptyItem
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.markReadAction
import dev.ondt.zulix.ui.components.rowContainer
import dev.ondt.zulix.ui.components.rowIconColor
import dev.ondt.zulix.ui.notices.noticeItem
import dev.ondt.zulix.ui.notices.rememberArriving
import dev.ondt.zulix.ui.notices.rememberNotice
import dev.ondt.zulix.ui.person.activeAgo
import dev.ondt.zulix.ui.person.rememberHold
import dev.ondt.zulix.ui.person.sheet
import dev.ondt.zulix.ui.rememberNow
import dev.ondt.zulix.ui.theme.drawnLine
import dev.ondt.zulix.ui.toScreen
import java.time.Duration
import java.time.Instant
import kotlin.math.ceil

// Everyone in the organization, the web app's right sidebar (buddy_list.ts). See PeopleViewModel for when it's sorted.

@Composable
private fun peopleViewModel(from: Narrow?) = hiltViewModel<PeopleViewModel, PeopleViewModel.Factory> { it.create(from) }

@Composable
internal fun PeopleTopBar(onBack: (() -> Unit)?, viewModel: PeopleViewModel = peopleViewModel(null)) = FilterTopBar(
    viewModel.filter,
    stringResource(R.string.people),
    stringResource(R.string.search_filter_people),
    count = if (viewModel.filter.text.isEmpty()) 0 else 1,
    onBack,
    onView = { viewModel.isViewOpen = true },
)

/** The list of people with those of the feed [from] first, as a screen of its own. */
@Composable
fun PeopleScreen(from: Narrow, onBack: () -> Unit, onNavigate: (Screen) -> Unit) {
    val viewModel = peopleViewModel(from)
    Scaffold(topBar = { WithCheckingLine { PeopleTopBar(onBack, viewModel) } }) { padding ->
        val bars = padding.behindGestureBar()
        val bottom = padding.bottomBehind(bars)
        Box(Modifier.padding(bars).consumeWindowInsets(bars).fillMaxSize()) {
            PeopleTab(PaddingValues(bottom = bottom), onNavigate, viewModel)
            ConnectionBanner(bottom)
        }
    }
}

@Composable
internal fun PeopleTab(listPadding: PaddingValues, onNavigate: (Screen) -> Unit, viewModel: PeopleViewModel = peopleViewModel(null)) {
    FollowShowing(viewModel)
    val view = viewModel.view.collectAsStateWithLifecycle().value ?: return
    val realm = viewModel.realm.collectWithoutUnreads().value ?: return
    val shown = viewModel.people.collectAsStateWithLifecycle().value ?: return LoadingSpinner(Modifier.fillMaxSize())
    val query = shown.asked.query
    val filter = viewModel.filter
    val listState = rememberTabListState()
    val shownVisit = remember(listState) { intArrayOf(shown.asked.visit) }
    SideEffect {
        // Otherwise it would hold on to its first row, and who comes above that stays out of sight.
        val isAtTop = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
        if (shownVisit[0] != shown.asked.visit && isAtTop) listState.requestScrollToItem(0)
        shownVisit[0] = shown.asked.visit
    }
    val facts = rememberPeopleFacts(viewModel)
    val focusManager = LocalFocusManager.current
    val reader = countReader()
    val open = { conversation: Conversation ->
        focusManager.clearFocus()
        onNavigate(conversation.toScreen(isFromList = true))
    }
    val onView = { viewModel.isViewOpen = true }
    val arriving = rememberArriving(rememberNotice(HomeView.PEOPLE))
    // Not read in the list below, which is only made again when what it captures changes.
    val shownNotice = arriving.shown
    Column(Modifier.fillMaxSize().nestedScroll(rememberStripScroll(filter, listState))) {
        FilterStrip(filter, listOfNotNull(filter.typed()), { filter.field.clearText() }, emptyList())
        FilteredColumn(
            query to shown.asked.showsOffline,
            filter,
            // Above the keyboard, so that every match can be scrolled into view.
            Modifier.weight(1f).fillMaxWidth().imePadding(),
            listState,
            PaddingValues(top = 4.dp, bottom = listPadding.calculateBottomPadding()),
            arriving.isStill,
        ) {
            if (query.isEmpty()) noticeItem(shownNotice)
            val groups = shown.list.groups
            if (query.isNotEmpty() && groups.all { it.people?.isEmpty() == true }) emptyItem(isAtTop = true) { NoMatches() }
            for (group in groups) {
                // What's found shows wherever it is.
                val isFolded = group.section != PeopleSection.ALL && query.isEmpty() && group.section in view.folded
                if (group.section != PeopleSection.ALL) {
                    item(key = group.section.name, contentType = "section") {
                        PeopleHeading(
                            group,
                            isFolded,
                            canFold = query.isEmpty(),
                            animatedRow().padding(horizontal = GroupMargin).clip(MaterialTheme.shapes.small),
                        ) { viewModel.fold(group.section, !isFolded) }
                    }
                }
                if (!isFolded) {
                    people(group, hasOthers = groups.first() != group, viewModel) { user, shapes ->
                        PersonRow(user, realm, view, facts, shapes, reader::read, open)
                    }
                }
            }
            if (shown.list.leavesOutOffline) {
                item(key = "hidden", contentType = "hidden") {
                    HiddenByView(stringResource(R.string.people_offline_hidden), onView, animatedRow())
                }
            }
        }
    }
    if (viewModel.isViewOpen) PeopleViewSheet(view, viewModel) { viewModel.isViewOpen = false }
}

/** Tells the view model whether the list shows, and asks for what only this list needs. */
@Composable
private fun FollowShowing(viewModel: PeopleViewModel) {
    val place = LocalPlace.current
    val isShown = place?.isShown != false
    WhenTabIsLeft(viewModel::onLeft)
    val isAwake = isShown || place?.isAwake == true
    LaunchedEffect(viewModel, isAwake) { if (isAwake) viewModel.onShown() }
    // Also before it's connected, so that the first report asks for it.
    LaunchedEffect(viewModel, isShown) { if (isShown) viewModel.findPresenceHistory() }
    val reselected = LocalTabReselected.current
    LaunchedEffect(viewModel, reselected) { reselected?.collect { viewModel.sortAgain() } }
    // The activity's, as the list is also stopped while something is open over it.
    val activity = LocalActivity.current as? ComponentActivity ?: return
    LifecycleStartEffect(viewModel, lifecycleOwner = activity) {
        viewModel.onAppStarted()
        onStopOrDispose { viewModel.onAppStopped() }
    }
}

private fun LazyListScope.people(
    group: PeopleGroup,
    hasOthers: Boolean,
    viewModel: PeopleViewModel,
    row: @Composable (User, ListItemShapes) -> Unit,
) {
    val people = group.people
    when {
        people == null -> item(key = "finding", contentType = "finding") {
            val finding = viewModel.finding
            val error = finding?.error
            Box(animatedRow().fillMaxWidth().heightIn(min = 72.dp), Alignment.Center) {
                if (error == null) {
                    LoadingSpinner(Modifier.height(72.dp), isSlow = finding?.hasFailed == true)
                } else {
                    Box(Modifier.padding(start = GroupMargin)) { RefreshFailed(error, finding::load, isRetrying = finding.isLoading) }
                }
            }
        }

        // Without matches in the whole organization, the list says so by itself.
        group.section == PeopleSection.CHANNEL && group.size == 0 -> item(key = "nobody", contentType = "nobody") {
            Text(
                stringResource(if (hasOthers) R.string.people_no_other_subscribers else R.string.people_no_subscribers),
                animatedRow().padding(start = GroupMargin + 16.dp, end = GroupMargin + 16.dp, top = 4.dp, bottom = 16.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        else -> groupItems(people, key = { it.id }, contentType = { "person" }, modifier = { animatedRow() }, row = row)
    }
}

@Composable
private fun PeopleHeading(group: PeopleGroup, isFolded: Boolean, canFold: Boolean, modifier: Modifier, onFold: () -> Unit) {
    val name = stringResource(
        when (group.section) {
            PeopleSection.ALL -> R.string.people
            PeopleSection.CONVERSATION -> R.string.people_this_conversation
            PeopleSection.CHANNEL -> R.string.people_this_channel
            PeopleSection.OTHERS -> R.string.people_others
        },
    )
    SectionHeading(
        if (group.people == null) name else stringResource(R.string.people_section, name, group.size),
        isFolded,
        canFold,
        unread = 0,
        hasMention = false,
        mentionsOnlyMuted = false,
        mutedUnread = 0,
        modifier,
        onFold = onFold,
    )
}

/** What changes in the rows while they stay where they are. Each is only read where it shows. */
private class PeopleFacts(
    val presenceOf: (User) -> PresenceStatus?,
    val lastActive: State<Map<Int, Instant>>,
    val now: State<Instant>,
    val unreads: State<Unreads?>,
)

@Composable
private fun rememberPeopleFacts(viewModel: PeopleViewModel): PeopleFacts {
    val presence = viewModel.presence.collectWhileShown()
    val lastActive = viewModel.lastActive.collectAsStateWithLifecycle()
    val now = rememberNow()
    val unreads = viewModel.unreads.collectAsStateWithLifecycle(remember(viewModel) { viewModel.realm.value?.unreads })
    return remember(presence, lastActive, now, unreads) { PeopleFacts({ presence.value?.of(it) }, lastActive, now, unreads) }
}

/**
 * The web app's row of the user list. It's as tall whatever is known about the person, so that no other row moves as that comes. Without
 * a status text, the name alone is in the middle.
 */
@Composable
private fun PersonRow(
    listed: User,
    realm: RealmState,
    view: PeopleView,
    facts: PeopleFacts,
    shapes: ListItemShapes,
    onRead: (Conversation) -> Unit,
    onOpen: (Conversation) -> Unit,
) {
    val user = realm.users[listed.id] ?: listed
    val conversation = remember(user.id, realm.selfUserId) { Conversation.Direct.of(listOf(user.id), realm.selfUserId) }
    val unread by remember(facts, conversation) { derivedStateOf { facts.unreads.value?.count(conversation) ?: 0 } }
    val status = remember(facts, user) { { facts.presenceOf(user) } }
    val markRead = { onRead(conversation) }.takeIf { unread > 0 }
    val onHold = rememberHold(user.sheet())?.onHold ?: {}
    val below: (@Composable () -> Unit)? = when (view.line) {
        PeopleLine.STATUS -> realm.statusText(user.id).ifEmpty { null }?.let { text -> { PersonLine(text) } }

        // Also while it isn't known yet. Where presence is off, it never will be.
        PeopleLine.LAST_ACTIVE -> if (realm.isPresenceOff && user.isActive && !user.isImportedStub) {
            null
        } else {
            { LastActiveLine(user, realm, status, facts) }
        }

        PeopleLine.NONE -> null
    }
    val hasLines = view.line != PeopleLine.NONE
    val padding = if (view.hasPictures && hasLines) TwoLinePadding else ListItemDefaults.ContentPadding
    ListedPerson(
        user,
        realm,
        shapes,
        Modifier.heightIn(min = if (hasLines) twoLineHeight(padding) else 0.dp).markReadAction(markRead),
        onClick = { onOpen(conversation) },
        contentPadding = padding,
        picture = {
            when {
                view.hasPictures -> WithPresence(status, rowContainer()) { UserPicture(user, 40.dp) }

                // Without anybody's presence, there's no dot to show.
                realm.isPresenceOff -> AppIcon(R.drawable.ic_symbol_person, size = 20.dp, tint = rowIconColor)

                // The dot itself starts where the headings do, without the ring around it.
                else -> Box(Modifier.size(16.dp, 20.dp), Alignment.CenterStart) {
                    PresenceDot(status, rowContainer(), Modifier.offset(x = -PresenceRingWidth), isAlone = true)
                }
            }
        },
        below = below,
        end = if (unread == 0) null else ({ UnreadCount(unread, onMarkRead = markRead, onHold = onHold) }),
    )
}

/** A little more than the library's, for the pictures' rows once larger text makes them higher than [twoLineHeight]'s least. */
private val TwoLinePadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)

/** Material's height of a row with two lines, or what they need if the text is larger. */
@Composable
private fun twoLineHeight(padding: PaddingValues): Dp = with(LocalDensity.current) {
    val type = MaterialTheme.typography
    // Rounded one by one, as they're laid out.
    val lines = ceil(type.bodyLarge.drawnLine(this).toPx()) + ceil(type.bodyMedium.drawnLine(this).toPx())
    val space = padding.calculateTopPadding().roundToPx() + padding.calculateBottomPadding().roundToPx()
    maxOf(72.dp, (lines + space).toDp())
}

@Composable
private fun PersonLine(text: String) = Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
private fun LastActiveLine(user: User, realm: RealmState, status: () -> PresenceStatus?, facts: PeopleFacts) {
    val presence by remember(status) { derivedStateOf(status) }
    PersonLine(activityLine(user, realm, presence, facts))
}

/** The web app's words (buddy_data.ts user_last_seen_time_status). */
@Composable
private fun activityLine(user: User, realm: RealmState, presence: PresenceStatus?, facts: PeopleFacts): String {
    val last = facts.lastActive.value[user.id]
    val now = facts.now.value
    return when {
        !user.isActive -> stringResource(R.string.presence_deactivated)

        user.isImportedStub -> stringResource(R.string.people_not_activated)

        realm.isPresenceOff -> ""

        user.id == realm.selfUserId && !realm.settings.isPresenceShared -> stringResource(R.string.person_appear_offline)

        presence == PresenceStatus.ACTIVE -> stringResource(R.string.person_active_now)

        presence == PresenceStatus.IDLE -> stringResource(R.string.presence_idle)

        last == null -> if (presence == null) "" else stringResource(R.string.presence_offline)

        // Just now, and the list of who is around doesn't say so yet.
        Duration.between(last, now).seconds < realm.presenceOfflineAfter.inWholeSeconds -> stringResource(R.string.person_active_now)

        else -> activeAgo(last, now)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PeopleViewSheet(view: PeopleView, viewModel: PeopleViewModel, onDismiss: () -> Unit) {
    val usual = PeopleView()
    ViewSheet(
        onDismiss,
        isDefault = view == usual.copy(folded = view.folded),
        onReset = { viewModel.change { usual.copy(folded = it.folded) } },
    ) {
        Group {
            GroupSwitch(
                stringResource(R.string.people_offline),
                view.showsOffline,
                { on -> viewModel.change { it.copy(showsOffline = on) } },
            )
            GroupSwitch(
                stringResource(R.string.people_pictures),
                view.hasPictures,
                { on -> viewModel.change { it.copy(hasPictures = on) } },
            )
        }
        GroupHeading(stringResource(R.string.people_line))
        ChoiceGroup(
            PeopleLine.entries.map { it to stringResource(it.label) },
            view.line,
            { chosen -> viewModel.change { it.copy(line = chosen) } },
            // The buttons' touch area adds the 4 dp that are missing here.
            Modifier.padding(horizontal = SheetMargin).padding(bottom = 8.dp),
        )
    }
}
