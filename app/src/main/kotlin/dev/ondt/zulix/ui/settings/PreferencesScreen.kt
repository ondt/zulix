package dev.ondt.zulix.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.AccountSettings
import dev.ondt.zulix.core.model.ColorScheme
import dev.ondt.zulix.core.model.Emojiset
import dev.ondt.zulix.core.model.emojiText
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.EmojiImage
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupChoice
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupNote

private val THEMES = mapOf(
    ColorScheme.AUTOMATIC.apiValue to R.string.color_scheme_automatic,
    ColorScheme.LIGHT.apiValue to R.string.color_scheme_light,
    ColorScheme.DARK.apiValue to R.string.color_scheme_dark,
)
private val TIME_FORMATS = mapOf(true to R.string.time_format_24, false to R.string.time_format_12)
private val ANIMATIONS = mapOf(
    "always" to R.string.always,
    "on_hover" to R.string.animated_images_hover,
    "never" to R.string.animated_images_never,
)
private val HOME_VIEWS = mapOf(
    "inbox" to R.string.tab_inbox,
    "recent" to R.string.recent_conversations,
    "all_messages" to R.string.combined_feed,
)
private val CHANNEL_VIEWS = mapOf(
    1 to R.string.channel_view_top,
    4 to R.string.channel_view_top_unread,
    3 to R.string.channel_view_topics,
    2 to R.string.channel_view_feed,
)
private val INACTIVE = mapOf(1 to R.string.hides_inactive_automatic, 2 to R.string.always, 3 to R.string.never)
private val COUNTS = mapOf(
    1 to R.string.channel_counts_all,
    2 to R.string.channel_counts_unmuted,
    AccountSettings.COUNTS_FOR_NO_CHANNEL to R.string.channel_counts_none,
)

/**
 * The web app's preferences, but not those that only its own window has: its text size, width, contrast, list of people and Escape key.
 * The app has its own choice for Enter and for what counts as read.
 */
@Composable
fun PreferencesScreen(onBack: () -> Unit, onNavigate: (Screen) -> Unit, viewModel: AccountSettingsViewModel = hiltViewModel()) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    PreferencesContent(realm, rememberAccountEditor(viewModel), onBack, onNavigate)
}

@Composable
fun PreferencesContent(realm: RealmState?, editor: AccountEditor?, onBack: () -> Unit, onNavigate: (Screen) -> Unit) =
    SettingsPage(stringResource(R.string.preferences), onBack) {
        if (realm == null || editor == null) {
            GroupNote(stringResource(R.string.settings_connecting))
            return@SettingsPage
        }
        with(editor) {
            Look(realm)
            Emoji(realm)
            Navigation(onNavigate)
            Lists()
        }
    }

@Composable
private fun AccountEditor.Look(realm: RealmState) {
    val theme = AccountSettings.COLOR_SCHEME
    val ai = AccountSettings.HIDES_AI
    val time = AccountSettings.TWENTY_FOUR_HOURS
    val images = AccountSettings.ANIMATES_IMAGES
    val names = AccountSettings.REACTION_NAMES
    val typing = AccountSettings.SHOWS_TYPING
    GroupHeading(stringResource(R.string.preferences_look))
    Group {
        Choice(theme, stringResource(R.string.color_scheme), THEMES)
        Choice(time, stringResource(R.string.time_format), TIME_FORMATS)
        Choice(images, stringResource(R.string.animated_images), ANIMATIONS)
        Switch(names, stringResource(R.string.reaction_names), stringResource(R.string.reaction_names_summary))
        Switch(typing, stringResource(R.string.shows_typing))
        if (realm.messageRules.canSummarize != null) Switch(ai, stringResource(R.string.hides_ai))
    }
    Errors(theme, time, images, names, typing, ai)
}

@Composable
private fun AccountEditor.Emoji(realm: RealmState) {
    val set = AccountSettings.EMOJISET
    val emoticons = AccountSettings.CONVERTS_EMOTICONS
    GroupHeading(stringResource(R.string.settings_emojiset))
    EmojisetChoices(realm) { set(set, it) }
    Errors(set)
    GroupHeading(stringResource(R.string.emoji))
    Group { Switch(emoticons, stringResource(R.string.converts_emoticons), stringResource(R.string.converts_emoticons_summary)) }
    Errors(emoticons)
}

@Composable
private fun AccountEditor.Navigation(onNavigate: (Screen) -> Unit) {
    val home = AccountSettings.HOME_VIEW
    val sent = AccountSettings.GOES_TO_SENT
    val channel = AccountSettings.CHANNEL_VIEW
    GroupHeading(stringResource(R.string.settings_navigation))
    Group {
        Choice(home, stringResource(R.string.home_view), HOME_VIEWS)
        Switch(sent, stringResource(R.string.goes_to_sent), stringResource(R.string.goes_to_sent_summary))
        Choice(channel, stringResource(R.string.channel_view), CHANNEL_VIEWS)
    }
    if (has(channel)) {
        val page = stringResource(R.string.settings_app)
        GroupNote(stringResource(R.string.channel_view_note, page), page) { onNavigate(Screen.AppSettings(AppSetting.CHANNEL_TAP)) }
    }
    Errors(home, sent, channel)
}

@Composable
private fun AccountEditor.Lists() {
    val inbox = AccountSettings.INBOX_FOLDERS
    val channels = AccountSettings.CHANNELS_FOLDERS
    val inactive = AccountSettings.HIDES_INACTIVE
    val counts = AccountSettings.CHANNEL_COUNTS
    val views = AccountSettings.VIEW_COUNTS
    val starred = AccountSettings.STARRED_COUNT
    GroupHeading(stringResource(R.string.lists))
    Group {
        Switch(inbox, stringResource(R.string.folders_inbox))
        Switch(channels, stringResource(R.string.folders_channels))
        Choice(inactive, stringResource(R.string.hides_inactive), INACTIVE)
        Choice(counts, stringResource(R.string.channel_counts), COUNTS)
        Switch(views, stringResource(R.string.view_counts), stringResource(R.string.view_counts_summary))
        Switch(starred, stringResource(R.string.shows_starred_count))
    }
    if (has(counts)) GroupNote(stringResource(R.string.channel_counts_note))
    Errors(inbox, channels, inactive, counts, views, starred)
}

/** Each set of emoji the server offers, with a few emoji drawn in it. */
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
