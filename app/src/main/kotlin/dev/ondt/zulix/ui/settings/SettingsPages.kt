package dev.ondt.zulix.ui.settings

import androidx.annotation.StringRes
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.BuildConfig
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Emojiset
import dev.ondt.zulix.core.model.MarkReadOnScroll
import dev.ondt.zulix.core.model.emojiText
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.LauncherIcon
import dev.ondt.zulix.data.LocalDebugOptions
import dev.ondt.zulix.push.ShortcutNamesViewModel
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.channel.ResolvedCheck
import dev.ondt.zulix.ui.channel.ResolvedCheckViewModel
import dev.ondt.zulix.ui.channel.SwitchMotion
import dev.ondt.zulix.ui.channel.SwitchMotionViewModel
import dev.ondt.zulix.ui.components.EmojiImage
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupChoice
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.GroupSwitch
import dev.ondt.zulix.ui.components.NoSidePadding
import dev.ondt.zulix.ui.components.PartVisibility
import dev.ondt.zulix.ui.components.PlainChoice
import dev.ondt.zulix.ui.components.QuestionsViewModel
import dev.ondt.zulix.ui.components.SteadyMotion
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.compose.MessageBoxSettingsViewModel
import dev.ondt.zulix.ui.compose.isReordered
import dev.ondt.zulix.ui.home.AfterSwitch
import dev.ondt.zulix.ui.home.ChannelAction
import dev.ondt.zulix.ui.home.ChannelTaps
import dev.ondt.zulix.ui.home.HomeView
import dev.ondt.zulix.ui.home.InboxIndentViewModel
import dev.ondt.zulix.ui.home.OpeningChoices
import dev.ondt.zulix.ui.home.OpeningViewModel
import dev.ondt.zulix.ui.home.StartOn
import dev.ondt.zulix.ui.organizations.LocalOrganizations
import dev.ondt.zulix.ui.search.SearchLookViewModel
import dev.ondt.zulix.ui.search.SearchResults
import dev.ondt.zulix.ui.search.SearchStart
import dev.ondt.zulix.ui.theme.BouncyAnimationsViewModel
import dev.ondt.zulix.ui.theme.CounterLook
import dev.ondt.zulix.ui.theme.CounterLookViewModel
import dev.ondt.zulix.ui.theme.Differences
import dev.ondt.zulix.ui.theme.DifferencesViewModel
import dev.ondt.zulix.ui.theme.FeedLook
import dev.ondt.zulix.ui.theme.FeedLookViewModel
import dev.ondt.zulix.ui.theme.MessageFont
import dev.ondt.zulix.ui.theme.MessageFontViewModel

// region Zulip account

/** Settings saved in the Zulip account: changing one here changes it in every Zulip app. */
@Composable
fun AccountSettingsScreen(onBack: () -> Unit, onNavigate: (Screen) -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    val emojisetError by viewModel.emojisetError.collectAsStateWithLifecycle()
    val goesToSentError by viewModel.goesToSentError.collectAsStateWithLifecycle()
    val typingError by viewModel.typingError.collectAsStateWithLifecycle()
    AccountSettingsContent(
        realm,
        onBack,
        onNavigate,
        emojisetError = emojisetError,
        onSetEmojiset = viewModel::setEmojiset,
        goesToSentError = goesToSentError,
        onSetGoesToSent = viewModel::setGoesToSentMessage,
        typingError = typingError,
        onSetTypingInDirect = viewModel::setSendsTypingInDirect,
        onSetTypingInChannels = viewModel::setSendsTypingInChannels,
    )
}

@Composable
fun AccountSettingsContent(
    realm: RealmState?,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    emojisetError: Throwable? = null,
    onSetEmojiset: (String) -> Unit = {},
    goesToSentError: Throwable? = null,
    onSetGoesToSent: (Boolean) -> Unit = {},
    typingError: Throwable? = null,
    onSetTypingInDirect: (Boolean) -> Unit = {},
    onSetTypingInChannels: (Boolean) -> Unit = {},
) = SettingsPage(stringResource(R.string.settings_account), onBack) {
    GroupNote(stringResource(R.string.settings_account_note))
    if (realm == null) {
        GroupNote(stringResource(R.string.settings_connecting))
        return@SettingsPage
    }

    Group {
        GroupRow(
            stringResource(R.string.profile),
            icon = R.drawable.ic_symbol_person_edit,
            summary = stringResource(R.string.profile_summary),
            onClick = { onNavigate(Screen.EditProfile) },
        )
    }
    Group {
        GroupRow(
            stringResource(R.string.settings_notifications),
            icon = R.drawable.ic_symbol_notifications,
            summary = stringResource(R.string.account_notifications_summary),
            onClick = { onNavigate(Screen.NotificationSettings) },
        )
        GroupRow(
            stringResource(R.string.configured_topics),
            icon = R.drawable.ic_symbol_topic,
            onClick = { onNavigate(Screen.ConfiguredTopics) },
        )
        GroupRow(
            stringResource(R.string.muted_people),
            icon = R.drawable.ic_symbol_visibility_off,
            onClick = { onNavigate(Screen.MutedPeople) },
        )
        GroupRow(
            stringResource(R.string.alert_words),
            icon = R.drawable.ic_symbol_campaign,
            onClick = { onNavigate(Screen.AlertWords) },
        )
    }

    GroupHeading(stringResource(R.string.settings_emojiset))
    EmojisetChoices(realm, onSetEmojiset)
    ErrorNote(emojisetError, R.string.settings_emojiset_error)

    GroupHeading(stringResource(R.string.settings_navigation))
    Group { GroupSwitch(stringResource(R.string.settings_goes_to_sent), realm.settings.goesToSentMessage, onSetGoesToSent) }
    ErrorNote(goesToSentError, R.string.settings_goes_to_sent_error)

    GroupHeading(stringResource(R.string.settings_privacy))
    Group {
        GroupSwitch(stringResource(R.string.settings_typing_direct), realm.settings.sendsTypingInDirect, onSetTypingInDirect)
        GroupSwitch(stringResource(R.string.settings_typing_channels), realm.settings.sendsTypingInChannels, onSetTypingInChannels)
    }
    ErrorNote(typingError, R.string.settings_typing_error)

    GroupNote(stringResource(R.string.settings_account_follows))
}

/** Under the choice that failed: [text] with the reason. */
@Composable
private fun ErrorNote(error: Throwable?, @StringRes text: Int) = PartVisibility(error) {
    GroupNote(stringResource(text, errorMessage(it)), color = MaterialTheme.colorScheme.error)
}

/** The web app's "Emoji theme" setting: each set the server offers, with a few emoji drawn in it. */
@Composable
private fun EmojisetChoices(realm: RealmState, onSelect: (String) -> Unit) = Group(Modifier.selectableGroup()) {
    for (set in realm.emojisets) {
        GroupChoice(
            set.name,
            isSelected = set.key == realm.settings.emojiset,
            onSelect = { onSelect(set.key) },
            end = {
                Row(
                    Modifier.clearAndSetSemantics {},
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (set.isText) {
                        Text(":relaxed:", style = MaterialTheme.typography.bodyLarge)
                    } else {
                        for (code in PREVIEW) {
                            EmojiImage(
                                listOf(absoluteUrl(Emojiset.imageUrl(set.key, code))),
                                size = 22.dp,
                                Modifier.size(22.dp),
                                fallback = emojiText(code),
                            )
                        }
                    }
                }
            },
        )
    }
}

/** The ones the web app's setting shows. */
private val PREVIEW = listOf("1f604", "1f44d", "1f680", "1f389")

// endregion

// region This app

/** Settings kept only on this phone, which no other Zulip app sees. */
@Composable
fun AppSettingsScreen(
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
    inboxIndent: InboxIndentViewModel = hiltViewModel(),
    messageFonts: MessageFontViewModel = hiltViewModel(),
    feedLooks: FeedLookViewModel = hiltViewModel(),
    counterLooks: CounterLookViewModel = hiltViewModel(),
    switchMotions: SwitchMotionViewModel = hiltViewModel(),
    resolvedChecks: ResolvedCheckViewModel = hiltViewModel(),
    searchLooks: SearchLookViewModel = hiltViewModel(),
    launcherIcons: LauncherIconViewModel = hiltViewModel(),
    messageBox: MessageBoxSettingsViewModel = hiltViewModel(),
    shortcutNames: ShortcutNamesViewModel = hiltViewModel(),
    bouncyAnimations: BouncyAnimationsViewModel = hiltViewModel(),
    webDifferences: DifferencesViewModel = hiltViewModel(),
    questions: QuestionsViewModel = hiltViewModel(),
    openings: OpeningViewModel = hiltViewModel(),
    reset: SettingsResetViewModel = hiltViewModel(),
) {
    val questionsOff by questions.off.collectAsStateWithLifecycle()
    val opening by openings.choices.collectAsStateWithLifecycle()
    val hasBouncyAnimations by bouncyAnimations.isOn.collectAsStateWithLifecycle()
    val differences by webDifferences.chosen.collectAsStateWithLifecycle()
    val hasShortNames by shortcutNames.areShort.collectAsStateWithLifecycle()
    val tools by messageBox.tools.collectAsStateWithLifecycle()
    val entersSend by messageBox.enterSends.collectAsStateWithLifecycle()
    val searchStart by searchLooks.start.collectAsStateWithLifecycle()
    val searchResults by searchLooks.results.collectAsStateWithLifecycle()
    val launcherIcon by launcherIcons.chosen.collectAsStateWithLifecycle()
    val channelTaps by viewModel.channelTaps.collectAsStateWithLifecycle()
    val switchMotion by switchMotions.chosen.collectAsStateWithLifecycle()
    val resolvedCheck by resolvedChecks.place.collectAsStateWithLifecycle()
    val isInboxIndented by inboxIndent.isOn.collectAsStateWithLifecycle()
    val messageFont by messageFonts.chosen.collectAsStateWithLifecycle()
    val feedLook by feedLooks.chosen.collectAsStateWithLifecycle()
    val counterLook by counterLooks.chosen.collectAsStateWithLifecycle()
    val markReadOnScroll by viewModel.markReadOnScroll.collectAsStateWithLifecycle()
    val desktopMarkReadOnScroll by viewModel.desktopMarkReadOnScroll.collectAsStateWithLifecycle()
    AppSettingsContent(
        markReadOnScroll,
        onBack,
        onNavigate,
        viewModel::setMarkReadOnScroll,
        desktopMarkReadOnScroll,
        isInboxIndented,
        inboxIndent::set,
        messageFont == MessageFont.SOURCE_SANS,
        messageFonts::setSourceSans,
        feedLook,
        feedLooks::choose,
        counterLook,
        counterLooks::choose,
        channelTaps ?: ChannelTaps(),
        viewModel::changeChannelTaps,
        switchMotion,
        switchMotions::choose,
        resolvedCheck,
        resolvedChecks::set,
        searchStart,
        searchLooks::choose,
        searchResults,
        searchLooks::choose,
        launcherIcon,
        launcherIcons::choose,
        hasShortNames,
        shortcutNames::setShort,
        hasBouncyAnimations,
        bouncyAnimations::set,
        opening,
        openings::setStart,
        openings::setAfterSwitch.takeIf { LocalOrganizations.current?.list?.hasSeveral == true },
        questionsOff = questionsOff.orEmpty().size,
        onAskAgain = questions::askAllAgain,
        entersSend = entersSend,
        onSetEnterSends = messageBox::setEnterSends,
        onResetTools = messageBox::resetOrder.takeIf { tools.isReordered() },
        differences = differences,
        onChooseDifferences = webDifferences::choose,
        onResetAll = reset::reset,
    )
}

/** [desktopMarkReadOnScroll] is the account's own setting, or null before Zulix has heard it. */
@Composable
fun AppSettingsContent(
    markReadOnScroll: MarkReadOnScroll,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    onSetMarkReadOnScroll: (MarkReadOnScroll) -> Unit = {},
    desktopMarkReadOnScroll: MarkReadOnScroll? = null,
    isInboxIndented: Boolean = true,
    onSetInboxIndented: (Boolean) -> Unit = {},
    hasSourceSans: Boolean = false,
    onSetSourceSans: (Boolean) -> Unit = {},
    feedLook: FeedLook = FeedLook.MESSAGES,
    onChooseFeedLook: (FeedLook) -> Unit = {},
    counterLook: CounterLook = CounterLook.GRAY,
    onChooseCounterLook: (CounterLook) -> Unit = {},
    channelTaps: ChannelTaps = ChannelTaps(),
    onChangeChannelTaps: ((ChannelTaps) -> ChannelTaps) -> Unit = {},
    switchMotion: SwitchMotion = SwitchMotion.SLIDE,
    onChooseSwitchMotion: (SwitchMotion) -> Unit = {},
    resolvedCheck: ResolvedCheck = ResolvedCheck.AT_END,
    onSetResolvedCheck: (ResolvedCheck) -> Unit = {},
    searchStart: SearchStart = SearchStart.CHIPS,
    onChooseSearchStart: (SearchStart) -> Unit = {},
    searchResults: SearchResults = SearchResults.CARDS,
    onChooseSearchResults: (SearchResults) -> Unit = {},
    launcherIcon: LauncherIcon? = LauncherIcon.ZULIX,
    onChooseLauncherIcon: (LauncherIcon) -> Unit = {},
    hasShortNames: Boolean = true,
    onSetShortNames: (Boolean) -> Unit = {},
    hasBouncyAnimations: Boolean = true,
    onSetBouncyAnimations: (Boolean) -> Unit = {},
    opening: OpeningChoices = OpeningChoices(),
    onSetStart: (StartOn) -> Unit = {},
    /** Null with a single organization. */
    onSetAfterSwitch: ((AfterSwitch) -> Unit)? = null,
    /** How many questions "Don't ask again" turned off. */
    questionsOff: Int = 0,
    onAskAgain: () -> Unit = {},
    entersSend: Boolean = false,
    onSetEnterSends: (Boolean) -> Unit = {},
    /** Null while the message box has its tools in the order they come in. */
    onResetTools: (() -> Unit)? = null,
    differences: Differences = Differences(),
    onChooseDifferences: (Differences) -> Unit = {},
    onResetAll: () -> Unit = {},
) = SettingsPage(stringResource(R.string.settings_app), onBack) {
    GroupNote(stringResource(R.string.settings_app_note))

    GroupHeading(stringResource(R.string.settings_mark_read))
    MarkReadChoices(markReadOnScroll, desktopMarkReadOnScroll, onSetMarkReadOnScroll)
    GroupNote(stringResource(R.string.settings_mark_read_note))

    GroupHeading(stringResource(R.string.settings_look))
    Group {
        LauncherIconRow(launcherIcon, onChooseLauncherIcon)
        GroupSwitch(
            stringResource(R.string.settings_short_names),
            hasShortNames,
            onSetShortNames,
            summary = stringResource(R.string.settings_short_names_summary),
        )
        GroupSwitch(
            stringResource(R.string.settings_inbox_indent),
            isInboxIndented,
            onSetInboxIndented,
            summary = stringResource(R.string.settings_inbox_indent_summary),
        )
        GroupSwitch(
            stringResource(R.string.settings_source_sans),
            hasSourceSans,
            onSetSourceSans,
            summary = stringResource(R.string.settings_source_sans_summary),
        )
        GroupSwitch(
            stringResource(R.string.settings_bouncy_animations),
            hasBouncyAnimations,
            onSetBouncyAnimations,
            summary = stringResource(R.string.settings_bouncy_animations_summary),
        )
        FeedLookRow(feedLook, onChooseFeedLook)
        CounterLookRow(counterLook, onChooseCounterLook)
        ChannelTapRow(R.string.settings_channel_tap, channelTaps.channels, ChannelTaps.inChannels) { tap ->
            onChangeChannelTaps { it.copy(channels = tap) }
        }
        ChannelTapRow(R.string.settings_inbox_tap, channelTaps.inbox, ChannelTaps.inInbox) { tap ->
            onChangeChannelTaps { it.copy(inbox = tap) }
        }
        SwitchMotionRow(switchMotion, onChooseSwitchMotion)
        ResolvedCheckRow(resolvedCheck, onSetResolvedCheck)
        SearchStartRow(searchStart, onChooseSearchStart)
        SearchResultsRow(searchResults, onChooseSearchResults)
    }

    GroupHeading(stringResource(R.string.settings_navigation))
    Group {
        StartRow(opening, onSetStart)
        if (onSetAfterSwitch != null) AfterSwitchRow(opening.opening.afterSwitch, onSetAfterSwitch)
        GroupRow(
            stringResource(R.string.customize_tabs),
            icon = R.drawable.ic_symbol_edit,
            summary = stringResource(R.string.settings_customize_tabs_summary),
            onClick = { onNavigate(Screen.CustomizeTabs) },
        )
        GroupRow(
            stringResource(R.string.message_menu),
            icon = R.drawable.ic_symbol_add_reaction,
            summary = stringResource(R.string.message_menu_summary),
            onClick = { onNavigate(Screen.MessageMenuSettings) },
        )
    }

    GroupHeading(stringResource(R.string.settings_message_box))
    Group {
        GroupSwitch(
            stringResource(R.string.tool_enter_sends),
            entersSend,
            onSetEnterSends,
            summary = stringResource(R.string.settings_enter_sends_summary),
        )
        // At the page's end, all of it would slide down if this went at a press of its own button. So it stays until the page is left.
        var hadToolsMoved by rememberSaveable { mutableStateOf(false) }
        if (onResetTools != null) hadToolsMoved = true
        if (hadToolsMoved) {
            GroupRow(
                stringResource(R.string.settings_tool_order),
                summary = stringResource(
                    if (onResetTools != null) R.string.settings_tool_order_summary else R.string.settings_tool_order_usual,
                ),
                buttons = {
                    TextAction(
                        stringResource(R.string.settings_tool_order_reset),
                        { onResetTools?.invoke() },
                        enabled = onResetTools != null,
                    )
                },
            )
        }
    }

    GroupHeading(stringResource(R.string.settings_differences))
    Group {
        GroupSwitch(
            stringResource(R.string.settings_topics_follow_channel),
            differences.topicsFollowChannel,
            { onChooseDifferences(differences.copy(topicsFollowChannel = it)) },
            summary = stringResource(R.string.settings_topics_follow_channel_summary),
        )
    }
    GroupNote(stringResource(R.string.settings_differences_note))

    Group {
        GroupRow(
            stringResource(R.string.settings_questions),
            summary = if (questionsOff == 0) {
                stringResource(R.string.settings_questions_none)
            } else {
                pluralStringResource(R.plurals.settings_questions_off, questionsOff, questionsOff)
            },
            buttons = { TextAction(stringResource(R.string.settings_questions_ask), onAskAgain, enabled = questionsOff > 0) },
        )
    }

    ResetSettingsRow(
        onResetAll,
        hasOtherIcon = launcherIcon != null && launcherIcon != LauncherIcon.entries.first(),
        hasSeveralOrganizations = onSetAfterSwitch != null,
        showsDebug = LocalDebugOptions.current.isOn,
    )
}

/**
 * The web app's "Automatically mark messages as read", with its three choices and their names,
 * and a fourth that follows the account's own setting, saying what that is now.
 */
@Composable
private fun MarkReadChoices(selected: MarkReadOnScroll, desktop: MarkReadOnScroll?, onSelect: (MarkReadOnScroll) -> Unit) =
    Group(Modifier.selectableGroup()) {
        for (policy in MarkReadOnScroll.entries) {
            val summary = when {
                policy != MarkReadOnScroll.SAME_AS_DESKTOP -> null
                desktop == null -> stringResource(R.string.settings_mark_read_desktop_unknown)
                else -> stringResource(R.string.settings_mark_read_desktop_now, markReadName(desktop))
            }
            GroupChoice(markReadName(policy), policy == selected, { onSelect(policy) }, summary)
        }
    }

@Composable
private fun markReadName(policy: MarkReadOnScroll) = stringResource(
    when (policy) {
        MarkReadOnScroll.ALWAYS -> R.string.settings_mark_read_always
        MarkReadOnScroll.CONVERSATIONS_ONLY -> R.string.settings_mark_read_conversations
        MarkReadOnScroll.NEVER -> R.string.settings_mark_read_never
        MarkReadOnScroll.SAME_AS_DESKTOP -> R.string.settings_mark_read_desktop
    },
)

/** What a start of Zulix shows. */
@Composable
private fun StartRow(choices: OpeningChoices, onSelect: (StartOn) -> Unit) = DialogChoiceRow(
    stringResource(R.string.settings_start_tab),
    choices.opening.start,
    listOf(StartOn.HomeOfAccount, StartOn.LastScreens) + choices.tabs.map(StartOn::Tab),
    name = {
        stringResource(
            when (it) {
                StartOn.HomeOfAccount -> R.string.settings_start_tab_desktop
                StartOn.LastScreens -> R.string.settings_after_switch_last
                is StartOn.Tab -> it.view.title
            },
        )
    },
    onSelect,
    summary = {
        val desktop = choices.desktop
        when {
            it != StartOn.HomeOfAccount -> null
            desktop == null -> stringResource(R.string.settings_mark_read_desktop_unknown)
            else -> stringResource(R.string.settings_mark_read_desktop_now, stringResource(desktop.title))
        }
    },
)

/** The same for a switch to another organization. */
@Composable
private fun AfterSwitchRow(selected: AfterSwitch, onSelect: (AfterSwitch) -> Unit) = DialogChoiceRow(
    stringResource(R.string.settings_after_switch),
    selected,
    AfterSwitch.entries,
    name = {
        stringResource(
            when (it) {
                AfterSwitch.START -> R.string.settings_after_switch_start
                AfterSwitch.SAME_TAB -> R.string.settings_after_switch_tab
                AfterSwitch.LAST -> R.string.settings_after_switch_last
            },
        )
    },
    onSelect,
    summary = { if (it == AfterSwitch.LAST) stringResource(R.string.settings_after_switch_last_summary) else null },
)

/** What a tap on a channel does in one of the two lists of channels. */
@Composable
private fun ChannelTapRow(title: Int, selected: ChannelAction, choices: List<ChannelAction>, onSelect: (ChannelAction) -> Unit) =
    DialogChoiceRow(stringResource(title), selected, choices, { stringResource(it.title) }, onSelect)

/** The same for how feeds look. */
@Composable
private fun FeedLookRow(selected: FeedLook, onSelect: (FeedLook) -> Unit) = DialogChoiceRow(
    stringResource(R.string.settings_feed_look),
    selected,
    FeedLook.entries,
    name = {
        stringResource(
            when (it) {
                FeedLook.MESSAGES -> R.string.settings_feed_look_messages
                FeedLook.BARS -> R.string.settings_feed_look_bars
                FeedLook.GAPS -> R.string.settings_feed_look_gaps
            },
        )
    },
    onSelect,
    summary = {
        stringResource(
            when (it) {
                FeedLook.MESSAGES -> R.string.settings_feed_look_messages_summary
                FeedLook.BARS -> R.string.settings_feed_look_bars_summary
                FeedLook.GAPS -> R.string.settings_feed_look_gaps_summary
            },
        )
    },
)

/** The same for the color of unread counters and of what goes with them. */
@Composable
private fun CounterLookRow(selected: CounterLook, onSelect: (CounterLook) -> Unit) = DialogChoiceRow(
    stringResource(R.string.settings_counter_look),
    selected,
    CounterLook.entries,
    name = {
        stringResource(
            when (it) {
                CounterLook.GRAY -> R.string.settings_counter_look_gray
                CounterLook.VIOLET -> R.string.settings_counter_look_violet
            },
        )
    },
    onSelect,
    summary = {
        stringResource(
            when (it) {
                CounterLook.GRAY -> R.string.settings_counter_look_gray_summary
                CounterLook.VIOLET -> R.string.settings_counter_look_violet_summary
            },
        )
    },
)

/** The same for how a tap switches between a channel's topics and its feed. */
@Composable
private fun SwitchMotionRow(selected: SwitchMotion, onSelect: (SwitchMotion) -> Unit) = DialogChoiceRow(
    stringResource(R.string.settings_switch_motion),
    selected,
    SwitchMotion.entries,
    name = {
        stringResource(
            when (it) {
                SwitchMotion.SLIDE -> R.string.settings_switch_motion_slide
                SwitchMotion.SLIDE_FROM_HALF -> R.string.settings_switch_motion_half
                SwitchMotion.SLIDE_FROM_FULL -> R.string.settings_switch_motion_full
                SwitchMotion.SMALL -> R.string.settings_switch_motion_small
            },
        )
    },
    onSelect,
    summary = {
        stringResource(
            when (it) {
                SwitchMotion.SLIDE -> R.string.settings_switch_motion_slide_summary
                SwitchMotion.SLIDE_FROM_HALF -> R.string.settings_switch_motion_half_summary
                SwitchMotion.SLIDE_FROM_FULL -> R.string.settings_switch_motion_full_summary
                SwitchMotion.SMALL -> R.string.settings_switch_motion_small_summary
            },
        )
    },
)

/** The same for where a read topic in a channel's list has its check. */
@Composable
private fun ResolvedCheckRow(selected: ResolvedCheck, onSelect: (ResolvedCheck) -> Unit) = DialogChoiceRow(
    stringResource(R.string.settings_resolved_check),
    selected,
    ResolvedCheck.entries,
    name = {
        stringResource(
            when (it) {
                ResolvedCheck.AT_END -> R.string.settings_resolved_check_end
                ResolvedCheck.BEFORE_NAME -> R.string.settings_resolved_check_before
            },
        )
    },
    onSelect,
)

/** The same for what search opens with. */
@Composable
private fun SearchStartRow(selected: SearchStart, onSelect: (SearchStart) -> Unit) = DialogChoiceRow(
    stringResource(R.string.settings_search_start),
    selected,
    SearchStart.entries,
    name = {
        stringResource(
            when (it) {
                SearchStart.ROWS -> R.string.settings_search_start_rows
                SearchStart.CHIPS -> R.string.settings_search_start_chips
            },
        )
    },
    onSelect,
    summary = {
        stringResource(
            when (it) {
                SearchStart.ROWS -> R.string.settings_search_start_rows_summary
                SearchStart.CHIPS -> R.string.settings_search_start_chips_summary
            },
        )
    },
)

/** The same for what search finds. */
@Composable
private fun SearchResultsRow(selected: SearchResults, onSelect: (SearchResults) -> Unit) = DialogChoiceRow(
    stringResource(R.string.settings_search_results),
    selected,
    SearchResults.entries,
    name = {
        stringResource(
            when (it) {
                SearchResults.FEED -> R.string.settings_search_results_feed
                SearchResults.CARDS -> R.string.settings_search_results_cards
            },
        )
    },
    onSelect,
    summary = {
        stringResource(
            when (it) {
                SearchResults.FEED -> R.string.settings_search_results_feed_summary
                SearchResults.CARDS -> R.string.settings_search_results_cards_summary
            },
        )
    },
)

/** A row that shows what's [selected] and opens a dialog with the [choices]. */
@Composable
internal fun <T> DialogChoiceRow(
    title: String,
    selected: T,
    choices: List<T>,
    name: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    summary: @Composable (T) -> String? = { null },
    isEnabled: Boolean = true,
) {
    var isChoosing by rememberSaveable { mutableStateOf(false) }
    // A longer name may take another line.
    val growing = Modifier.animateContentSize(SteadyMotion.defaultSpatialSpec())
    GroupRow(title, growing, summary = name(selected), onClick = { isChoosing = true }, isEnabled = isEnabled)
    if (!isChoosing) return
    var chosen by rememberSaveable { mutableIntStateOf(choices.indexOf(selected)) }
    ChoiceDialog(title, isChanged = choices[chosen] != selected, { onSelect(choices[chosen]) }, { isChoosing = false }) {
        Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
            choices.forEachIndexed { index, choice ->
                PlainChoice(name(choice), index == chosen, { chosen = index }, summary = summary(choice), contentPadding = NoSidePadding)
            }
        }
    }
}

private val ChannelAction.title
    get() = when (this) {
        ChannelAction.TOPICS -> R.string.channel_tap_topics
        ChannelAction.FEED -> R.string.channel_feed
        ChannelAction.FOLD -> R.string.channel_tap_fold
    }

// endregion

// region About

private const val SOURCE_CODE_URL = "https://github.com/ondt/zulix"

@Composable
fun AboutScreen(onBack: () -> Unit, debug: DebugViewModel = hiltViewModel(), onOpenLink: (String) -> Unit, onOpenLicenses: () -> Unit) {
    ReadLicenseIndexAhead()
    val onVersionClick = rememberDebugUnlock(isOn = { debug.effective.value.isOn }, turnOn = { debug.setOn(true) })
    AboutContent(onBack, onVersionClick, onOpenLink, onOpenLicenses)
}

@Composable
fun AboutContent(onBack: () -> Unit, onVersionClick: () -> Unit, onOpenLink: (String) -> Unit, onOpenLicenses: () -> Unit) {
    SettingsPage(stringResource(R.string.settings_about), onBack) {
        Group {
            // All of it takes the taps meant for the version, which is a small line on its own.
            GroupRow(
                onClick = onVersionClick,
                below = { Text(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME)) },
            ) { Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge) }
        }
        Group {
            GroupRow(
                stringResource(R.string.settings_source_code),
                icon = R.drawable.ic_symbol_code,
                summary = SOURCE_CODE_URL.removePrefix("https://"),
                onClick = { onOpenLink(SOURCE_CODE_URL) },
            )
            GroupRow(
                stringResource(R.string.licenses),
                icon = R.drawable.ic_symbol_info,
                summary = stringResource(R.string.licenses_summary),
                onClick = onOpenLicenses,
            )
        }
    }
}

// endregion
