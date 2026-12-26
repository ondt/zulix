package dev.ondt.zulix.ui.settings

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.ColorScheme
import dev.ondt.zulix.core.model.MarkReadOnScroll
import dev.ondt.zulix.data.BuildCommit
import dev.ondt.zulix.data.LauncherIcon
import dev.ondt.zulix.data.LocalDebugOptions
import dev.ondt.zulix.push.PushVersion
import dev.ondt.zulix.push.ShortcutNamesViewModel
import dev.ondt.zulix.ui.LinkBrowser
import dev.ondt.zulix.ui.LinkBrowserViewModel
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.channel.ResolvedCheck
import dev.ondt.zulix.ui.channel.ResolvedCheckViewModel
import dev.ondt.zulix.ui.channel.SwitchMotion
import dev.ondt.zulix.ui.channel.SwitchMotionViewModel
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupChoice
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.GroupSwitch
import dev.ondt.zulix.ui.components.NoSidePadding
import dev.ondt.zulix.ui.components.PlainChoice
import dev.ondt.zulix.ui.components.QuestionsViewModel
import dev.ondt.zulix.ui.components.SteadyMotion
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.groupShapes
import dev.ondt.zulix.ui.compose.MessageBoxSettingsViewModel
import dev.ondt.zulix.ui.compose.isReordered
import dev.ondt.zulix.ui.feed.UnreadNoteViewModel
import dev.ondt.zulix.ui.home.AfterSwitch
import dev.ondt.zulix.ui.home.ChannelAction
import dev.ondt.zulix.ui.home.ChannelTaps
import dev.ondt.zulix.ui.home.InboxIndentViewModel
import dev.ondt.zulix.ui.home.OpeningChoices
import dev.ondt.zulix.ui.home.OpeningViewModel
import dev.ondt.zulix.ui.home.StartOn
import dev.ondt.zulix.ui.newconversation.NewMessageLayout
import dev.ondt.zulix.ui.newconversation.NewMessageLayoutViewModel
import dev.ondt.zulix.ui.organizations.LocalOrganizations
import dev.ondt.zulix.ui.person.ProfileLook
import dev.ondt.zulix.ui.person.ProfileLookViewModel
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
import dev.ondt.zulix.ui.theme.ThemeChoice
import dev.ondt.zulix.ui.theme.ThemeViewModel

// region Zulip account

/** Settings saved in the Zulip account: changing one here changes it in every Zulip app. */
@Composable
fun AccountSettingsScreen(onBack: () -> Unit, onNavigate: (Screen) -> Unit) =
    SettingsPage(stringResource(R.string.settings_account), onBack) {
        GroupNote(stringResource(R.string.settings_account_note))
        Group {
            PageRow(R.string.profile, R.drawable.ic_symbol_person_edit, R.string.profile_summary) { onNavigate(Screen.EditProfile) }
            PageRow(R.string.login, R.drawable.ic_symbol_lock, R.string.login_summary) { onNavigate(Screen.LoginSettings) }
        }
        Group {
            PageRow(R.string.settings_notifications, R.drawable.ic_symbol_notifications, R.string.account_notifications_summary) {
                onNavigate(Screen.NotificationSettings)
            }
            PageRow(R.string.configured_topics, R.drawable.ic_symbol_topic) { onNavigate(Screen.ConfiguredTopics) }
            PageRow(R.string.muted_people, R.drawable.ic_symbol_visibility_off) { onNavigate(Screen.MutedPeople) }
            PageRow(R.string.alert_words, R.drawable.ic_symbol_campaign) { onNavigate(Screen.AlertWords) }
        }
        Group {
            PageRow(R.string.preferences, R.drawable.ic_symbol_tune, R.string.preferences_summary) { onNavigate(Screen.Preferences) }
            PageRow(R.string.settings_privacy, R.drawable.ic_symbol_visibility, R.string.privacy_summary) { onNavigate(Screen.Privacy) }
        }
        Group {
            PageRow(R.string.uploads, R.drawable.ic_symbol_attach_file) { onNavigate(Screen.Uploads) }
            PageRow(R.string.bots, R.drawable.ic_bot, R.string.bots_summary) { onNavigate(Screen.Bots) }
        }
    }

@Composable
private fun PageRow(@StringRes title: Int, @DrawableRes icon: Int, @StringRes summary: Int? = null, onOpen: () -> Unit) =
    GroupRow(stringResource(title), icon = icon, summary = summary?.let { stringResource(it) }, onClick = onOpen)

// endregion

// region This app

/** Settings kept only on this phone, which no other Zulip app sees. */
@Composable
fun AppSettingsScreen(
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    /** The setting it opens at, or null for the top. */
    at: AppSetting? = null,
    viewModel: SettingsViewModel = hiltViewModel(),
    inboxIndent: InboxIndentViewModel = hiltViewModel(),
    themes: ThemeViewModel = hiltViewModel(),
    messageFonts: MessageFontViewModel = hiltViewModel(),
    feedLooks: FeedLookViewModel = hiltViewModel(),
    counterLooks: CounterLookViewModel = hiltViewModel(),
    switchMotions: SwitchMotionViewModel = hiltViewModel(),
    resolvedChecks: ResolvedCheckViewModel = hiltViewModel(),
    newMessageLayouts: NewMessageLayoutViewModel = hiltViewModel(),
    searchLooks: SearchLookViewModel = hiltViewModel(),
    profileLooks: ProfileLookViewModel = hiltViewModel(),
    launcherIcons: LauncherIconViewModel = hiltViewModel(),
    messageBox: MessageBoxSettingsViewModel = hiltViewModel(),
    shortcutNames: ShortcutNamesViewModel = hiltViewModel(),
    bouncyAnimations: BouncyAnimationsViewModel = hiltViewModel(),
    webDifferences: DifferencesViewModel = hiltViewModel(),
    questions: QuestionsViewModel = hiltViewModel(),
    openings: OpeningViewModel = hiltViewModel(),
    unreadNote: UnreadNoteViewModel = hiltViewModel(),
    linkBrowsers: LinkBrowserViewModel = hiltViewModel(),
    reset: SettingsResetViewModel = hiltViewModel(),
) {
    val questionsOff by questions.off.collectAsStateWithLifecycle()
    val linkBrowser by linkBrowsers.chosen.collectAsStateWithLifecycle()
    val opening by openings.choices.collectAsStateWithLifecycle()
    val hasUnreadNote by unreadNote.isOn.collectAsStateWithLifecycle()
    val hasBouncyAnimations by bouncyAnimations.isOn.collectAsStateWithLifecycle()
    val differences by webDifferences.chosen.collectAsStateWithLifecycle()
    val hasShortNames by shortcutNames.areShort.collectAsStateWithLifecycle()
    val tools by messageBox.tools.collectAsStateWithLifecycle()
    val entersSend by messageBox.enterSends.collectAsStateWithLifecycle()
    val searchStart by searchLooks.start.collectAsStateWithLifecycle()
    val searchResults by searchLooks.results.collectAsStateWithLifecycle()
    val profileLook by profileLooks.chosen.collectAsStateWithLifecycle()
    val launcherIcon by launcherIcons.chosen.collectAsStateWithLifecycle()
    val channelTaps by viewModel.channelTaps.collectAsStateWithLifecycle()
    val switchMotion by switchMotions.chosen.collectAsStateWithLifecycle()
    val resolvedCheck by resolvedChecks.place.collectAsStateWithLifecycle()
    val newMessageLayout by newMessageLayouts.chosen.collectAsStateWithLifecycle()
    val isInboxIndented by inboxIndent.isOn.collectAsStateWithLifecycle()
    val theme by themes.chosen.collectAsStateWithLifecycle()
    val desktopTheme by viewModel.desktopTheme.collectAsStateWithLifecycle()
    val messageFont by messageFonts.chosen.collectAsStateWithLifecycle()
    val feedLook by feedLooks.chosen.collectAsStateWithLifecycle()
    val counterLook by counterLooks.chosen.collectAsStateWithLifecycle()
    val markReadOnScroll by viewModel.markReadOnScroll.collectAsStateWithLifecycle()
    val readsOnlyWhole by viewModel.readsOnlyWhole.collectAsStateWithLifecycle()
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
        profileLook = profileLook,
        onChooseProfileLook = profileLooks::choose,
        newMessageLayout = newMessageLayout,
        onChooseNewMessageLayout = newMessageLayouts::choose,
        differences = differences,
        onChooseDifferences = webDifferences::choose,
        readsOnlyWhole = readsOnlyWhole,
        onSetReadsOnlyWhole = viewModel::setReadsOnlyWhole,
        hasUnreadNote = hasUnreadNote,
        onSetUnreadNote = unreadNote::set,
        onResetAll = reset::reset,
        theme = theme ?: ThemeChoice.PHONE,
        onChooseTheme = themes::choose,
        desktopTheme = desktopTheme,
        at = at,
        linkBrowser = linkBrowser,
        onChooseLinkBrowser = linkBrowsers::choose,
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
    counterLook: CounterLook = CounterLook.STEP,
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
    newMessageLayout: NewMessageLayout = NewMessageLayout.ONE_LIST,
    onChooseNewMessageLayout: (NewMessageLayout) -> Unit = {},
    profileLook: ProfileLook = ProfileLook.PAGE,
    onChooseProfileLook: (ProfileLook) -> Unit = {},
    differences: Differences = Differences(),
    onChooseDifferences: (Differences) -> Unit = {},
    readsOnlyWhole: Boolean = true,
    onSetReadsOnlyWhole: (Boolean) -> Unit = {},
    hasUnreadNote: Boolean = true,
    onSetUnreadNote: (Boolean) -> Unit = {},
    onResetAll: () -> Unit = {},
    theme: ThemeChoice = ThemeChoice.PHONE,
    onChooseTheme: (ThemeChoice) -> Unit = {},
    /** The account's own, or null before Zulix has heard it. */
    desktopTheme: ColorScheme? = null,
    at: AppSetting? = null,
    linkBrowser: LinkBrowser = LinkBrowser.TAB,
    onChooseLinkBrowser: (LinkBrowser) -> Unit = {},
) = SettingsPage(stringResource(R.string.settings_app), onBack, at = at) {
    GroupNote(stringResource(R.string.settings_app_note))

    GroupHeading(stringResource(R.string.settings_mark_read))
    MarkReadChoices(markReadOnScroll, desktopMarkReadOnScroll, onSetMarkReadOnScroll) {
        GroupSwitch(
            stringResource(R.string.settings_read_whole),
            readsOnlyWhole,
            onSetReadsOnlyWhole,
            summary = stringResource(R.string.settings_read_whole_summary),
        )
        GroupSwitch(stringResource(R.string.settings_unread_note), hasUnreadNote, onSetUnreadNote)
    }
    GroupNote(stringResource(R.string.settings_mark_read_note))

    GroupHeading(stringResource(R.string.settings_look))
    Group {
        ThemeRow(theme, desktopTheme, onChooseTheme)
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
        ChannelTapRow(R.string.settings_channel_tap, channelTaps.channels, ChannelTaps.inChannels, AppSetting.CHANNEL_TAP) { tap ->
            onChangeChannelTaps { it.copy(channels = tap) }
        }
        ChannelTapRow(R.string.settings_inbox_tap, channelTaps.inbox, ChannelTaps.inInbox) { tap ->
            onChangeChannelTaps { it.copy(inbox = tap) }
        }
        SwitchMotionRow(switchMotion, onChooseSwitchMotion)
        ResolvedCheckRow(resolvedCheck, onSetResolvedCheck)
        NewMessageLayoutRow(newMessageLayout, onChooseNewMessageLayout)
        SearchStartRow(searchStart, onChooseSearchStart)
        SearchResultsRow(searchResults, onChooseSearchResults)
        ProfileLookRow(profileLook, onChooseProfileLook)
    }

    GroupHeading(stringResource(R.string.settings_navigation))
    Group {
        StartRow(opening, onSetStart)
        if (onSetAfterSwitch != null) AfterSwitchRow(opening.opening.afterSwitch, onSetAfterSwitch)
        LinkBrowserRow(linkBrowser, onChooseLinkBrowser)
        GroupRow(
            stringResource(R.string.going_on),
            icon = R.drawable.ic_symbol_keyboard_arrow_down,
            summary = stringResource(R.string.going_on_summary),
            onClick = { onNavigate(Screen.GoingOnSettings) },
        )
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
private fun MarkReadChoices(
    selected: MarkReadOnScroll,
    desktop: MarkReadOnScroll?,
    onSelect: (MarkReadOnScroll) -> Unit,
    below: @Composable () -> Unit,
) = Group(Modifier.selectableGroup()) {
    for (policy in MarkReadOnScroll.entries) {
        val summary = when {
            policy != MarkReadOnScroll.SAME_AS_DESKTOP -> null
            desktop == null -> stringResource(R.string.settings_mark_read_desktop_unknown)
            else -> stringResource(R.string.settings_mark_read_desktop_now, markReadName(desktop))
        }
        GroupChoice(markReadName(policy), policy == selected, { onSelect(policy) }, summary)
    }
    below()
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

/** The theme on this phone. */
@Composable
private fun ThemeRow(selected: ThemeChoice, desktop: ColorScheme?, onSelect: (ThemeChoice) -> Unit) = DialogChoiceRow(
    stringResource(R.string.settings_theme),
    selected,
    ThemeChoice.entries,
    name = {
        stringResource(
            when (it) {
                ThemeChoice.PHONE -> R.string.settings_theme_system
                ThemeChoice.LIGHT -> R.string.color_scheme_light
                ThemeChoice.DARK -> R.string.color_scheme_dark
                ThemeChoice.DESKTOP -> R.string.settings_theme_desktop
            },
        )
    },
    onSelect,
    summary = {
        when {
            it != ThemeChoice.DESKTOP -> null

            desktop == null -> stringResource(R.string.settings_mark_read_desktop_unknown)

            else -> {
                val name = when (desktop) {
                    ColorScheme.AUTOMATIC -> R.string.settings_theme_automatic
                    ColorScheme.LIGHT -> R.string.color_scheme_light
                    ColorScheme.DARK -> R.string.color_scheme_dark
                }
                stringResource(R.string.settings_mark_read_desktop_now, stringResource(name))
            }
        }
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

/** Where links to web pages open. */
@Composable
private fun LinkBrowserRow(selected: LinkBrowser, onSelect: (LinkBrowser) -> Unit) = DialogChoiceRow(
    stringResource(R.string.settings_links),
    selected,
    LinkBrowser.entries,
    name = {
        stringResource(
            when (it) {
                LinkBrowser.TAB -> R.string.settings_links_tab
                LinkBrowser.APP -> R.string.settings_links_app
            },
        )
    },
    onSelect,
)

/** What a tap on a channel does in one of the two lists of channels. */
@Composable
private fun ChannelTapRow(
    title: Int,
    selected: ChannelAction,
    choices: List<ChannelAction>,
    setting: AppSetting? = null,
    onSelect: (ChannelAction) -> Unit,
) = DialogChoiceRow(stringResource(title), selected, choices, { stringResource(it.title) }, onSelect, setting = setting)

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
                CounterLook.STEP -> R.string.settings_counter_look_step
                CounterLook.EVERYWHERE -> R.string.settings_counter_look_everywhere
            },
        )
    },
    onSelect,
    summary = {
        stringResource(
            when (it) {
                CounterLook.STEP -> R.string.settings_counter_look_step_summary
                CounterLook.EVERYWHERE -> R.string.settings_counter_look_everywhere_summary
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

/** The same for how New message lists channels and people. */
@Composable
private fun NewMessageLayoutRow(selected: NewMessageLayout, onSelect: (NewMessageLayout) -> Unit) = DialogChoiceRow(
    stringResource(R.string.settings_new_message),
    selected,
    NewMessageLayout.entries,
    name = {
        stringResource(
            when (it) {
                NewMessageLayout.ONE_LIST -> R.string.settings_new_message_list
                NewMessageLayout.SECTIONS -> R.string.settings_new_message_sections
            },
        )
    },
    onSelect,
    summary = {
        stringResource(
            when (it) {
                NewMessageLayout.ONE_LIST -> R.string.settings_new_message_list_summary
                NewMessageLayout.SECTIONS -> R.string.settings_new_message_sections_summary
            },
        )
    },
)

/** The same for where everything about a person is. */
@Composable
private fun ProfileLookRow(selected: ProfileLook, onSelect: (ProfileLook) -> Unit) = DialogChoiceRow(
    stringResource(R.string.settings_profile_look),
    selected,
    ProfileLook.entries,
    name = {
        stringResource(
            when (it) {
                ProfileLook.PAGE -> R.string.settings_profile_look_page
                ProfileLook.CARD -> R.string.settings_profile_look_card
            },
        )
    },
    onSelect,
    summary = {
        stringResource(
            when (it) {
                ProfileLook.PAGE -> R.string.settings_profile_look_page_summary
                ProfileLook.CARD -> R.string.settings_profile_look_card_summary
            },
        )
    },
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

/** A row that shows what's [selected] and opens a dialog with the [choices]. Other pages can lead to it if it has a [setting]. */
@Composable
internal fun <T> DialogChoiceRow(
    title: String,
    selected: T,
    choices: List<T>,
    name: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    summary: @Composable (T) -> String? = { null },
    isEnabled: Boolean = true,
    setting: AppSetting? = null,
) {
    var isChoosing by rememberSaveable { mutableStateOf(false) }
    // A longer name may take another line.
    val growing = Modifier.animateContentSize(SteadyMotion.defaultSpatialSpec())
    val shapes = groupShapes()
    AskedSettingRow(setting, shapes.shape) {
        GroupRow(title, growing, summary = name(selected), onClick = { isChoosing = true }, isEnabled = isEnabled, shapes = shapes)
    }
    if (!isChoosing) return
    val saver = Saver<T, Int>({ choices.indexOf(it) }, { choices.getOrNull(it) })
    var chosen by rememberSaveable(stateSaver = saver) { mutableStateOf(selected) }
    // The choices can change while the dialog is open.
    val shown = if (chosen in choices) choices else choices + chosen
    ChoiceDialog(title, isChanged = chosen != selected, { onSelect(chosen) }, { isChoosing = false }) {
        Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
            for (choice in shown) {
                PlainChoice(name(choice), choice == chosen, { chosen = choice }, summary = summary(choice), contentPadding = NoSidePadding)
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
                below = { Text(stringResource(R.string.settings_version, BuildCommit.version(LocalContext.current))) },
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
        PushVersion.note?.let { note ->
            Group { GroupRow(stringResource(R.string.push_log), icon = R.drawable.ic_symbol_notifications, summary = stringResource(note)) }
        }
    }
}

// endregion
