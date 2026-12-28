package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.ui.BuiltInParts
import dev.ondt.zulix.ui.rememberPartsOfPlace

/**
 * A form that is a page of its own, with its [action] in the top bar and why that failed, the [error], at the bottom. Without an
 * [action], it only shows what there is.
 */
@Composable
fun FormPage(
    title: String,
    action: String?,
    canConfirm: Boolean,
    isBusy: Boolean,
    error: AnnotatedString?,
    onConfirm: () -> Unit,
    onClose: () -> Unit,
    /** Those that the [error] names, as in [TextWithNames]. */
    errorNames: List<NameInText> = emptyList(),
    content: @Composable () -> Unit,
) {
    val parts = rememberPartsOfPlace()
    Scaffold(
        topBar = {
            PageTopBar(title, onClose, isForm = action != null) {
                if (action != null) FormAction(action, onConfirm, canConfirm, isBusy)
            }
        },
    ) { padding ->
        BuiltInParts(parts) {
            Column(
                Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize().imePadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).widthIn(max = FormWidth).fillMaxWidth()
                        .padding(vertical = 12.dp),
                    Arrangement.spacedBy(12.dp),
                ) { content() }
                if (error != null) RequestErrorBanner(error, errorNames)
            }
        }
    }
}

/** The most that a form takes of a wide screen. */
private val FormWidth = 640.dp

/** As wide as a form and in the middle, for the pages that belong to one. */
internal fun Modifier.formWidth() = fillMaxWidth().wrapContentWidth().widthIn(max = FormWidth).fillMaxWidth()
