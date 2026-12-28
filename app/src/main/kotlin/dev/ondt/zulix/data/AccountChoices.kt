package dev.ondt.zulix.data

import dev.ondt.zulix.ui.channel.TopicViewSettings
import dev.ondt.zulix.ui.compose.ComposeSettings
import dev.ondt.zulix.ui.home.InboxSettings
import dev.ondt.zulix.ui.home.LastChannels
import dev.ondt.zulix.ui.home.OpeningSettings
import dev.ondt.zulix.ui.home.RecentSettings
import dev.ondt.zulix.ui.home.TabFilterSettings
import dev.ondt.zulix.ui.home.WelcomeBack
import dev.ondt.zulix.ui.notices.ClosedNotices
import javax.inject.Inject

/** What you chose on an account's own screens. No other account has any of it, and logging out deletes it. */
class AccountChoices @Inject constructor(
    private val recent: RecentSettings,
    private val inbox: InboxSettings,
    private val tabs: TabFilterSettings,
    private val topics: TopicViewSettings,
    private val box: ComposeSettings,
    private val opening: OpeningSettings,
    private val channels: LastChannels,
    private val welcomeBack: WelcomeBack,
    private val notices: ClosedNotices,
) {
    suspend fun delete(account: AccountKey) {
        recent.delete(account)
        inbox.delete(account)
        tabs.delete(account)
        topics.delete(account)
        box.delete(account)
        opening.delete(account)
        channels.delete(account)
        welcomeBack.delete(account)
        notices.delete(account)
    }
}
