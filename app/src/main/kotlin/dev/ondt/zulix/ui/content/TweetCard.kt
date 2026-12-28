package dev.ondt.zulix.ui.content

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.ui.theme.ZulixTheme

/**
 * A tweet in an old message (.twitter-tweet): a 1px border, 0.5em and 0.75em inside it, and the author's picture of 48px, which
 * opens the tweet, beside the text.
 */
@Composable
internal fun TweetCard(tweet: Block.Tweet) {
    val environment = LocalContentEnvironment.current
    val em = emDp()
    val picture = webPx() * 48
    Row(
        Modifier.wholePart().fillMaxWidth().border(1.dp, ZulixTheme.colors.line)
            .padding(horizontal = em * 0.75f, vertical = em * 0.5f).heightIn(min = picture),
        Arrangement.spacedBy(em * 0.75f),
    ) {
        tweet.avatarUrl?.let {
            AsyncImage(
                environment.absolute(it),
                stringResource(R.string.tweet_open),
                Modifier.size(picture).leavesLongPress().clickable { environment.onOpenLink(tweet.url) },
                contentScale = ContentScale.Fit,
            )
        }
        Column(Modifier.weight(1f), Arrangement.spacedBy(em * 0.25f)) {
            if (tweet.text.isNotEmpty()) InlineText(tweet.text)
            DisableSelection { Text(tweet.author) }
            for (shown in tweet.pictures) {
                AsyncImage(
                    environment.absolute(shown.imageUrl),
                    stringResource(R.string.image),
                    // The height is fixed, so that nothing moves as it loads.
                    Modifier.fillMaxWidth().heightIn(min = em * 7, max = em * 7).leavesLongPress()
                        .clickable { environment.onOpenLink(shown.url) },
                    alignment = Alignment.CenterStart,
                    contentScale = ContentScale.Fit,
                )
            }
        }
    }
}
