package dev.ondt.zulix.ui.channel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.components.MainButton
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.theme.ZulixTheme

/**
 * At the bottom of the topics of a channel you aren't subscribed to, in place of the button for a new one. The page ends above it.
 * [below] is what the system's bar covers of it.
 */
@Composable
internal fun SubscribeBanner(below: Dp, onSubscribe: () -> Unit) =
    Surface(Modifier.fillMaxWidth(), color = ZulixTheme.colors.bottomBanner, contentColor = MaterialTheme.colorScheme.onSurface) {
        // With the 48 dp that a button takes, the same space is on all sides of it.
        val padding = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp + below)
        if (isLargeFont()) {
            Column(padding.padding(top = 4.dp)) {
                Label()
                SubscribeButton(onSubscribe, Modifier.align(Alignment.End))
            }
        } else {
            // As much as the list's end leaves for the button that comes instead, so that nothing moves then.
            Row(padding.heightIn(min = 48.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Label(Modifier.weight(1f))
                SubscribeButton(onSubscribe)
            }
        }
    }

@Composable
private fun Label(modifier: Modifier = Modifier) =
    Text(stringResource(R.string.feed_not_subscribed_short), modifier, style = MaterialTheme.typography.bodyLarge)

@Composable
private fun SubscribeButton(onSubscribe: () -> Unit, modifier: Modifier = Modifier) =
    MainButton(stringResource(R.string.channels_subscribe), onSubscribe, modifier)
