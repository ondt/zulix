package dev.ondt.zulix.ui.search

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.content.LocalContentEnvironment

/** What can be typed to filter a search, and what it finds. What stands for something else is in braces. */
private class FilterHelp(val filter: String, @StringRes val effect: Int) {
    /** With that in italics instead. */
    fun styled() = buildAnnotatedString {
        for ((index, part) in filter.split('{', '}').withIndex()) {
            if (index % 2 == 0) append(part) else withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(part) }
        }
    }
}

/** In the web app's order (search_operators.hbs). */
private fun filterHelp(isGuest: Boolean) = listOf(
    FilterHelp("{keyword}", R.string.filter_help_keyword),
    FilterHelp("channel:{channel}", R.string.filter_help_channel),
    FilterHelp("topic:{topic}", R.string.filter_help_topic),
    FilterHelp("is:dm", R.string.filter_help_is_dm),
    FilterHelp("dm:{person}", R.string.filter_help_dm),
    FilterHelp("dm:{person A}, {person B}", R.string.filter_help_dm_group),
    FilterHelp("dm-including:{person}", R.string.filter_help_dm_including),
    FilterHelp("date:{date}", R.string.filter_help_date),
    FilterHelp("channels:public", if (isGuest) R.string.filter_help_public_guest else R.string.filter_help_public),
    FilterHelp("channels:web-public", R.string.filter_help_web_public),
    FilterHelp("channels:archived", R.string.filter_help_archived),
    FilterHelp("sender:{person}", R.string.filter_help_sender),
    FilterHelp("sender:me", R.string.filter_help_sender_me),
    FilterHelp("has:link", R.string.filter_help_has_link),
    FilterHelp("has:attachment", R.string.filter_help_has_attachment),
    FilterHelp("has:image", R.string.filter_help_has_image),
    FilterHelp("has:reaction", R.string.filter_help_has_reaction),
    FilterHelp("is:alerted", R.string.filter_help_is_alerted),
    FilterHelp("is:mentioned", R.string.filter_help_is_mentioned),
    FilterHelp("mentions:{person}", R.string.filter_help_mentions),
    FilterHelp("is:starred", R.string.filter_help_is_starred),
    FilterHelp("is:resolved", R.string.filter_help_is_resolved),
    FilterHelp("-is:resolved", R.string.filter_help_is_unresolved),
    FilterHelp("is:followed", R.string.filter_help_is_followed),
    FilterHelp("is:unread", R.string.filter_help_is_unread),
    FilterHelp("is:muted", R.string.filter_help_is_muted),
    FilterHelp("near:{id}", R.string.filter_help_near),
    FilterHelp("id:{id}", R.string.filter_help_id),
    FilterHelp("-topic:{topic}", R.string.filter_help_not_topic),
)

/** The list of filters that the web app's help menu has under "Search filters". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchHelpSheet(realm: RealmState, onDismiss: () -> Unit) {
    val title = stringResource(R.string.filter_help)
    val filters = filterHelp(isGuest = realm.users[realm.selfUserId]?.isGuest == true)
    val open = LocalContentEnvironment.current.onOpenLink
    AppBottomSheet(onDismiss, rememberFullSheetState(), title) {
        SheetTitle(AnnotatedString(title))
        LazyColumn(contentPadding = PaddingValues(top = 4.dp)) {
            item { GroupNote(stringResource(R.string.filter_help_note)) }
            groupItems(filters) { help, shapes ->
                GroupRow(shapes = shapes, below = { Text(stringResource(help.effect)) }) { Text(help.styled()) }
            }
            groupItems(listOf(R.string.learn_more)) { text, shapes ->
                GroupRow(
                    stringResource(text),
                    icon = R.drawable.ic_symbol_open_in_new,
                    shapes = shapes,
                    onClick = { open("/help/search-for-messages#search-filters") },
                )
            }
        }
    }
}
