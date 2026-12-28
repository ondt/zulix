package dev.ondt.zulix.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.ondt.zulix.R
import dev.ondt.zulix.data.DebugSettings
import dev.ondt.zulix.ui.channel.ChannelColorPicker
import dev.ondt.zulix.ui.channel.SwitchMotion
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.newconversation.NewMessageLayout
import dev.ondt.zulix.ui.person.ProfileLook
import dev.ondt.zulix.ui.search.RecentSearchesLook

/** The debug page's choices between two looks or motions of a part of the app. */
@Composable
internal fun DebugVariants(settings: DebugSettings, viewModel: DebugViewModel) {
    GroupHeading(stringResource(R.string.debug_variants))
    Group {
        SwitchMotionRow(settings.switchMotion, viewModel::choose)
        ProfileLookRow(settings.profileLook, viewModel::choose)
        NewMessageLayoutRow(settings.newMessageLayout, viewModel::choose)
        RecentSearchesLookRow(settings.recentSearchesLook, viewModel::choose)
        ChannelColorPickerRow(settings.channelColorPicker, viewModel::choose)
    }
}

/** How a tap switches between a channel's topics and its feed. */
@Composable
private fun SwitchMotionRow(selected: SwitchMotion, onSelect: (SwitchMotion) -> Unit) = DialogChoiceRow(
    stringResource(R.string.debug_switch_motion),
    selected,
    SwitchMotion.entries,
    name = {
        stringResource(
            when (it) {
                SwitchMotion.SMALL -> R.string.debug_switch_motion_small
                SwitchMotion.SLIDE -> R.string.debug_switch_motion_slide
            },
        )
    },
    onSelect,
    summary = {
        stringResource(
            when (it) {
                SwitchMotion.SMALL -> R.string.debug_switch_motion_small_summary
                SwitchMotion.SLIDE -> R.string.debug_switch_motion_slide_summary
            },
        )
    },
)

/** Where everything about a person is. */
@Composable
private fun ProfileLookRow(selected: ProfileLook, onSelect: (ProfileLook) -> Unit) = DialogChoiceRow(
    stringResource(R.string.debug_profile_look),
    selected,
    ProfileLook.entries,
    name = {
        stringResource(
            when (it) {
                ProfileLook.PAGE -> R.string.debug_profile_look_page
                ProfileLook.CARD -> R.string.debug_profile_look_card
            },
        )
    },
    onSelect,
    summary = {
        stringResource(
            when (it) {
                ProfileLook.PAGE -> R.string.debug_profile_look_page_summary
                ProfileLook.CARD -> R.string.debug_profile_look_card_summary
            },
        )
    },
)

/** How New message lists channels and people. */
@Composable
private fun NewMessageLayoutRow(selected: NewMessageLayout, onSelect: (NewMessageLayout) -> Unit) = DialogChoiceRow(
    stringResource(R.string.debug_new_message),
    selected,
    NewMessageLayout.entries,
    name = {
        stringResource(
            when (it) {
                NewMessageLayout.ONE_LIST -> R.string.debug_new_message_list
                NewMessageLayout.SECTIONS -> R.string.debug_new_message_sections
            },
        )
    },
    onSelect,
    summary = {
        stringResource(
            when (it) {
                NewMessageLayout.ONE_LIST -> R.string.debug_new_message_list_summary
                NewMessageLayout.SECTIONS -> R.string.debug_new_message_sections_summary
            },
        )
    },
)

/** How a recent search is written on the start page of Search. */
@Composable
private fun RecentSearchesLookRow(selected: RecentSearchesLook, onSelect: (RecentSearchesLook) -> Unit) = DialogChoiceRow(
    stringResource(R.string.debug_recent_searches),
    selected,
    RecentSearchesLook.entries,
    name = {
        stringResource(
            when (it) {
                RecentSearchesLook.PILLS -> R.string.debug_recent_searches_pills
                RecentSearchesLook.TEXT -> R.string.debug_recent_searches_text
                RecentSearchesLook.LINES -> R.string.debug_recent_searches_lines
            },
        )
    },
    onSelect,
    summary = {
        stringResource(
            when (it) {
                RecentSearchesLook.PILLS -> R.string.debug_recent_searches_pills_summary
                RecentSearchesLook.TEXT -> R.string.debug_recent_searches_text_summary
                RecentSearchesLook.LINES -> R.string.debug_recent_searches_lines_summary
            },
        )
    },
)

/** How any other color than the swatches is picked for a channel. */
@Composable
private fun ChannelColorPickerRow(selected: ChannelColorPicker, onSelect: (ChannelColorPicker) -> Unit) = DialogChoiceRow(
    stringResource(R.string.debug_color_picker),
    selected,
    ChannelColorPicker.entries,
    name = {
        stringResource(
            when (it) {
                ChannelColorPicker.FIELD -> R.string.debug_color_picker_field
                ChannelColorPicker.SLIDERS -> R.string.debug_color_picker_sliders
                ChannelColorPicker.ONE_HUE -> R.string.debug_color_picker_hue
                ChannelColorPicker.ONE_LIGHTNESS -> R.string.debug_color_picker_lightness
            },
        )
    },
    onSelect,
    summary = {
        stringResource(
            when (it) {
                ChannelColorPicker.FIELD -> R.string.debug_color_picker_field_summary
                ChannelColorPicker.SLIDERS -> R.string.debug_color_picker_sliders_summary
                ChannelColorPicker.ONE_HUE -> R.string.debug_color_picker_hue_summary
                ChannelColorPicker.ONE_LIGHTNESS -> R.string.debug_color_picker_lightness_summary
            },
        )
    },
)
