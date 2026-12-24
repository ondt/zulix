package dev.ondt.zulix.ui.compose

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.components.ServerContentView
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.pillFieldColor
import dev.ondt.zulix.ui.content.MessageContentView
import dev.ondt.zulix.ui.theme.messageTextStyle

/** A message as it will look once it's sent, in place of the box it's written in. */
@Composable
fun PreviewBox(
    preview: ServerContent<MessageContent>,
    isExpanded: Boolean,
    onEdit: () -> Unit,
    onBack: () -> Unit,
    onSend: () -> Unit,
    isSendable: Boolean,
    sendIcon: (@Composable () -> Unit)? = null,
    waitsFor: String? = null,
    header: @Composable () -> Unit = {},
) {
    BackHandler(onBack = onBack)
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { keyboard?.hide() }
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).then(
            if (isExpanded) Modifier.fillMaxHeight().statusBarsPadding() else Modifier,
        )
            .navigationBarsPadding(),
    ) {
        header()
        Column(
            Modifier.padding(8.dp).then(if (isExpanded) Modifier.weight(1f) else Modifier).fillMaxWidth()
                // As the pill of the text.
                .background(pillFieldColor(isActive = true), RoundedCornerShape(28.dp)).padding(4.dp),
        ) {
            Text(
                stringResource(R.string.tool_preview),
                Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp).semantics { heading() },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
            )
            Column(
                Modifier.weight(1f, fill = isExpanded).then(if (isExpanded) Modifier else Modifier.heightIn(max = 320.dp))
                    .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            ) {
                ServerContentView(preview, isCompact = true) {
                    val style = messageTextStyle.copy(color = MaterialTheme.colorScheme.onSurface)
                    CompositionLocalProvider(LocalTextStyle provides style) { MessageContentView(it) }
                }
            }
            Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextAction(stringResource(R.string.action_edit_short), onEdit)
                Spacer(Modifier.weight(1f))
                SendButton(onSend, isSendable, sendIcon, waitsFor)
            }
        }
    }
}
