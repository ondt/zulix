package dev.ondt.zulix.ui.components

import androidx.annotation.PluralsRes
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import dev.ondt.zulix.R

/** How many people a group or channel in a list has. That it's one shows its icon, and says [spoken]. */
@Composable
fun PeopleCount(@PluralsRes spoken: Int, count: Int) {
    val description = pluralStringResource(spoken, count, count)
    Text(
        pluralStringResource(R.plurals.direct_people, count, count),
        Modifier.semantics { contentDescription = description },
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
