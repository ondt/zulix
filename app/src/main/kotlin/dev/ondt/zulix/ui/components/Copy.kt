package dev.ondt.zulix.ui.components

import android.content.ClipData
import android.os.Build
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.core.text.htmlEncode
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.parseInternalLink
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import kotlinx.coroutines.launch

/**
 * A link to copy (clipboard_handler.ts copy_link_to_clipboard). To a channel, topic or message in one it's also there with
 * a label, "#design > lunch @ 💬", which apps with formatted text paste instead of the address.
 */
internal fun linkClip(link: String, realmUrl: String, selfUserId: Int, emptyTopicName: String, channel: (Int) -> Channel?): ClipData {
    val to = parseInternalLink(link, realmUrl, selfUserId)
    val topic = (to?.narrow as? Narrow.InConversation)?.conversation as? Conversation.Topic
    val channelId = topic?.channelId ?: (to?.narrow as? Narrow.InChannel)?.channelId
    val name = channelId?.let(channel)?.name ?: return ClipData.newPlainText(null, link)
    val label =
        "#$name" + topic?.let { " > " + it.topic.ifEmpty { emptyTopicName } }.orEmpty() + if (to?.isToMessage == true) " @ 💬" else ""
    return ClipData.newHtmlText(null, link, "<a href=\"${link.htmlEncode()}\">${label.htmlEncode()}</a>")
}

/** Copies a link with its label, see [linkClip]. */
@Composable
internal fun rememberCopyLink(): (String) -> Unit {
    val here by rememberUpdatedState(LocalContentEnvironment.current)
    return rememberCopy(R.string.link_copied) { link ->
        linkClip(link, here.realmUrl, here.selfUserId, here.directory.emptyTopicName, here.directory.channel)
    }
}

/** Copies a text, and says so with [message] where Android doesn't. */
@Composable
internal fun rememberCopy(
    @StringRes message: Int = R.string.copied,
    clip: (String) -> ClipData = { ClipData.newPlainText(null, it) },
): (String) -> Unit {
    val toClip by rememberUpdatedState(clip)
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    return remember(clipboard, scope, context, message) {
        { text ->
            scope.launch {
                clipboard.setClipEntry(ClipEntry(toClip(text)))
                if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }
}
