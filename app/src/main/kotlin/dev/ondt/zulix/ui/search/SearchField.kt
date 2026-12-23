package dev.ondt.zulix.ui.search

import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.components.PillField

/**
 * The field a search is typed in, with operators as plain text. Its cross clears only the text, not where the search
 * looks. How the text looks is up to this file alone.
 */
@Composable
internal fun SearchField(
    state: TextFieldState,
    isActive: Boolean,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
    start: @Composable () -> Unit,
) = PillField(
    state,
    stringResource(R.string.search_messages),
    stringResource(R.string.search_clear),
    isActive,
    modifier,
    ImeAction.Search,
    onKeyboardAction = KeyboardActionHandler { onSubmit() },
    start = start,
)
