package dev.ondt.zulix.ui.theme

import dev.ondt.zulix.ui.channel.ResolvedChecks
import dev.ondt.zulix.ui.components.ChannelSquares
import dev.ondt.zulix.ui.compose.ComposeSettings
import dev.ondt.zulix.ui.feed.MessageMenu
import dev.ondt.zulix.ui.home.InboxIndent
import dev.ondt.zulix.ui.search.SearchLooks
import kotlinx.coroutines.joinAll
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Everything that's chosen in the settings and changes how screens look. Each has its default until it's read, so
 * nothing shows before all of them are, or it would change right after.
 */
@Singleton
class SavedLooks @Inject constructor(
    squares: ChannelSquares,
    indent: InboxIndent,
    fonts: MessageFonts,
    feeds: FeedLooks,
    checks: ResolvedChecks,
    searches: SearchLooks,
    box: ComposeSettings,
    menu: MessageMenu,
    animations: BouncyAnimations,
) {
    private val loading = listOf(
        squares.loading,
        indent.loading,
        fonts.loading,
        feeds.loading,
        checks.loading,
        searches.loading,
        box.loading,
        menu.loading,
        animations.loading,
    )

    val areRead: Boolean get() = loading.all { it.isCompleted }

    suspend fun awaitRead() = loading.joinAll()
}
