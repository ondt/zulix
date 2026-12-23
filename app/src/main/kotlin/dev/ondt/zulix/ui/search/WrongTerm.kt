package dev.ondt.zulix.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.ChannelsKind
import dev.ondt.zulix.core.model.HasKind
import dev.ondt.zulix.core.model.InKind
import dev.ondt.zulix.core.model.IsKind
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.search.TypedTerm
import dev.ondt.zulix.core.search.closestChannels
import dev.ondt.zulix.core.search.closestPeople
import dev.ondt.zulix.core.search.toText
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.theme.ZulixTheme

private val PEOPLE = setOf("sender", "dm", "dm-including", "mentions")

/** Says what's wrong with a [term] that means nothing, and offers what may have been meant in its place. */
@Composable
internal fun WrongTerm(
    term: TypedTerm,
    realm: RealmState,
    onReplace: (SearchTerm) -> Unit,
    onChoose: (NarrowWay) -> Unit,
    modifier: Modifier = Modifier,
) = Column(modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()) {
    val resources = LocalResources.current
    val meant = remember(term, realm) { term.meant(realm) }
    Row(
        Modifier.fillMaxWidth().padding(start = GroupMargin + 16.dp, end = GroupMargin + 16.dp, top = 4.dp, bottom = 12.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        AppIcon(R.drawable.ic_symbol_error, tint = ZulixTheme.colors.error)
        Text(term.problem(meant, realm), color = ZulixTheme.colors.error, style = MaterialTheme.typography.bodyMedium)
    }
    Group {
        for (choice in meant) {
            GroupRow(
                listOf(choice).inWords(resources, realm).title,
                // With a few to choose from, how to type it the next time.
                summary = if (choice is SearchTerm.Has || choice is SearchTerm.Is) choice.toText(realm) else null,
                lead = { SearchIcon(choice, realm) },
                onClick = { onReplace(choice) },
            )
        }
        when (term.operator) {
            in PEOPLE -> Choose(stringResource(R.string.search_choose_person), R.drawable.ic_symbol_person) { onChoose(NarrowWay.PERSON) }
            "channel" -> Choose(stringResource(R.string.search_choose_channel), R.drawable.ic_symbol_tag) { onChoose(NarrowWay.CHANNEL) }
            "date" -> Choose(stringResource(R.string.search_choose_date), R.drawable.ic_symbol_calendar_today) { onChoose(NarrowWay.DATE) }
        }
        if (term.operand.isNotBlank()) {
            Choose(stringResource(R.string.search_word_instead, term.operand), R.drawable.ic_symbol_search) {
                onReplace(SearchTerm.Words(term.operand, term.isNegated))
            }
        }
    }
}

@Composable
private fun Choose(text: String, icon: Int, onClick: () -> Unit) =
    GroupRow(text, lead = { Box(Modifier.size(28.dp), Alignment.Center) { AppIcon(icon, size = 24.dp) } }, onClick = onClick)

/** How many close names to offer. */
private const val CLOSEST = 3

private fun TypedTerm.meant(realm: RealmState): List<SearchTerm> = when (operator) {
    "has" -> listOf(HasKind.IMAGE, HasKind.LINK, HasKind.ATTACHMENT, HasKind.REACTION).map { SearchTerm.Has(it, isNegated) }

    "is" -> IsKind.entries.map { SearchTerm.Is(it, isNegated) }

    "in" -> InKind.entries.map { SearchTerm.In(it, isNegated) }

    "channels" -> ChannelsKind.entries.map { SearchTerm.Channels(it, isNegated) }

    "channel" -> realm.closestChannels(operand, CLOSEST).map { SearchTerm.InChannel(it.id, isNegated) }

    in PEOPLE -> realm.closestPeople(operand, CLOSEST).map { person ->
        when (operator) {
            "sender" -> SearchTerm.Sender(person.id, isNegated)

            "dm" -> SearchTerm.Dm(listOf(person.id), isNegated)

            "dm-including" -> SearchTerm.DmIncluding(listOf(person.id), isNegated)

            else -> if (person.id ==
                realm.selfUserId
            ) {
                SearchTerm.Is(IsKind.MENTIONED, isNegated)
            } else {
                SearchTerm.Mentions(person.id, isNegated)
            }
        }
    }

    else -> emptyList()
}

@Composable
private fun TypedTerm.problem(meant: List<SearchTerm>, realm: RealmState): String = when {
    operand.isBlank() && meant.isNotEmpty() -> stringResource(R.string.search_bad_unfinished_pick, text)

    operand.isBlank() -> stringResource(R.string.search_bad_unfinished, text)

    else -> when (operator) {
        "channel" -> stringResource(R.string.search_bad_channel, operand)

        in PEOPLE -> {
            val namesakes = remember(operand, realm) { realm.users.values.count { it.name.equals(operand.trim(), ignoreCase = true) } }
            stringResource(if (namesakes > 1) R.string.search_bad_people else R.string.search_bad_person, operand)
        }

        "date" -> stringResource(R.string.search_bad_date, operand)

        "id", "near", "with" -> stringResource(R.string.search_bad_message, operand)

        else -> stringResource(R.string.search_bad_value, text)
    }
}
