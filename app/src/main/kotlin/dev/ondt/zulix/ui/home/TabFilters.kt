package dev.ondt.zulix.ui.home

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.recent.FolderFilter
import dev.ondt.zulix.core.session.PeopleSection
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

// What narrows down the lists of channels and of direct conversations. The web app only finds by name there.

/** They're for the channels you're subscribed to. The [folder] stays a number until a realm says whether it exists. */
data class ChannelFilters(val unread: Boolean = false, val mentions: Boolean = false, val folder: Int = FolderFilter.Any.value)

/** Who a direct conversation is with. */
enum class DirectKind(val key: String, val label: Int, val icon: Int) {
    ANY("any", R.string.direct_kind_any, R.drawable.ic_symbol_group),
    PEOPLE("people", R.string.direct_kind_people, R.drawable.ic_symbol_person),
    GROUPS("groups", R.string.direct_kind_groups, R.drawable.ic_symbol_group),
    BOTS("bots", R.string.direct_kind_bots, R.drawable.ic_bot),
}

data class DirectFilters(val unread: Boolean = false, val mentions: Boolean = false, val kind: DirectKind = DirectKind.ANY) {
    val count get() = listOf(unread, mentions, kind != DirectKind.ANY).count { it }
}

/** What the channels you aren't subscribed to are sorted by. The most come first (stream_settings_data.ts). */
enum class BrowseSort(val key: String, val label: Int) {
    TRAFFIC("traffic", R.string.channels_sort_traffic),
    SUBSCRIBERS("subscribers", R.string.channels_sort_subscribers),
    NAME("name", R.string.channels_sort_name),
}

/** How those channels are shown, [isGrouped] by their folders. */
data class BrowseView(val sort: BrowseSort = BrowseSort.TRAFFIC, val isGrouped: Boolean = false)

/** What's below someone's name in the list of people. */
enum class PeopleLine(val key: String, val label: Int) {
    STATUS("status", R.string.people_line_status),
    LAST_ACTIVE("last_active", R.string.people_line_last_active),
    NONE("none", R.string.people_line_none),
}

/**
 * What the list of people shows. With [hasPictures] and [line] it has the web app's three styles
 * (settings_config.ts user_list_style_values), and starts as there. The sections in [folded] are folded away.
 */
data class PeopleView(
    val hasPictures: Boolean = true,
    val line: PeopleLine = PeopleLine.STATUS,
    val showsOffline: Boolean = true,
    val folded: Set<PeopleSection> = setOf(PeopleSection.OTHERS),
)

/** Kept on this phone for each account. */
@Singleton
class TabFilterSettings @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.TAB_FILTERS]

    /** Null for a moment at startup. */
    fun channels(account: Account, scope: CoroutineScope): StateFlow<ChannelFilters?> = state(scope) { channels(it, Keys(account.key)) }

    /** Null for a moment at startup. */
    fun direct(account: Account, scope: CoroutineScope): StateFlow<DirectFilters?> = state(scope) { direct(it, Keys(account.key)) }

    /** Null for a moment at startup. */
    fun browse(account: Account, scope: CoroutineScope): StateFlow<BrowseView?> = state(scope) { browse(it, Keys(account.key)) }

    /** Null for a moment at startup. */
    fun people(account: Account, scope: CoroutineScope): StateFlow<PeopleView?> = state(scope) { people(it, Keys(account.key)) }

    private fun <T> state(scope: CoroutineScope, read: (Preferences) -> T): StateFlow<T?> =
        store.all.map { it?.let(read) }.stateIn(scope, SharingStarted.Eagerly, store.all.value?.let(read))

    fun changeChannels(account: Account, change: (ChannelFilters) -> ChannelFilters) = store.change { saved ->
        val keys = Keys(account.key)
        val filters = change(channels(saved, keys))
        saved[keys.channelsUnread] = filters.unread
        saved[keys.channelsMentions] = filters.mentions
        saved[keys.channelFolder] = filters.folder
    }

    fun changeDirect(account: Account, change: (DirectFilters) -> DirectFilters) = store.change { saved ->
        val keys = Keys(account.key)
        val filters = change(direct(saved, keys))
        saved[keys.directUnread] = filters.unread
        saved[keys.directMentions] = filters.mentions
        saved[keys.directKind] = filters.kind.key
    }

    fun changeBrowse(account: Account, change: (BrowseView) -> BrowseView) = store.change { saved ->
        val keys = Keys(account.key)
        val view = change(browse(saved, keys))
        saved[keys.browseSort] = view.sort.key
        saved[keys.browseGrouped] = view.isGrouped
    }

    fun changePeople(account: Account, change: (PeopleView) -> PeopleView) = store.change { saved ->
        val keys = Keys(account.key)
        val view = change(people(saved, keys))
        saved[keys.peoplePictures] = view.hasPictures
        saved[keys.peopleLine] = view.line.key
        saved[keys.peopleOffline] = view.showsOffline
        saved[keys.peopleFolded] = view.folded.mapTo(HashSet()) { it.name }
    }

    suspend fun delete(account: AccountKey) {
        store.change { saved: MutablePreferences -> Keys(account).all.forEach { saved.remove(it) } }
        store.save()
    }

    private fun channels(saved: Preferences, keys: Keys) = ChannelFilters(
        saved[keys.channelsUnread] ?: false,
        saved[keys.channelsMentions] ?: false,
        saved[keys.channelFolder] ?: FolderFilter.Any.value,
    )

    private fun direct(saved: Preferences, keys: Keys) = DirectFilters(
        saved[keys.directUnread] ?: false,
        saved[keys.directMentions] ?: false,
        DirectKind.entries.find { it.key == saved[keys.directKind] } ?: DirectKind.ANY,
    )

    private fun browse(saved: Preferences, keys: Keys) = BrowseView(
        BrowseSort.entries.find { it.key == saved[keys.browseSort] } ?: BrowseSort.TRAFFIC,
        saved[keys.browseGrouped] ?: false,
    )

    private fun people(saved: Preferences, keys: Keys) = PeopleView().let { usual ->
        PeopleView(
            saved[keys.peoplePictures] ?: usual.hasPictures,
            PeopleLine.entries.find { it.key == saved[keys.peopleLine] } ?: usual.line,
            saved[keys.peopleOffline] ?: usual.showsOffline,
            saved[keys.peopleFolded]?.let { names -> PeopleSection.entries.filterTo(HashSet()) { it.name in names } } ?: usual.folded,
        )
    }

    private class Keys(account: AccountKey) {
        val channelsUnread = booleanPreferencesKey("channels_unread ${account.name}")
        val channelsMentions = booleanPreferencesKey("channels_mentions ${account.name}")
        val channelFolder = intPreferencesKey("channels_folder ${account.name}")
        val directUnread = booleanPreferencesKey("direct_unread ${account.name}")
        val directMentions = booleanPreferencesKey("direct_mentions ${account.name}")
        val directKind = stringPreferencesKey("direct_kind ${account.name}")

        val browseGrouped = booleanPreferencesKey("browse_grouped ${account.name}")
        val browseSort = stringPreferencesKey("browse_sort ${account.name}")

        val peoplePictures = booleanPreferencesKey("people_pictures ${account.name}")
        val peopleLine = stringPreferencesKey("people_line ${account.name}")
        val peopleOffline = booleanPreferencesKey("people_offline ${account.name}")
        val peopleFolded = stringSetPreferencesKey("people_folded ${account.name}")

        val all = listOf(
            channelsUnread,
            channelsMentions,
            channelFolder,
            directUnread,
            directMentions,
            directKind,
            browseGrouped,
            browseSort,
            peoplePictures,
            peopleLine,
            peopleOffline,
            peopleFolded,
        )
    }
}

/**
 * What a list has shown while it's narrowed down to unread messages. It stays once it's read: taking it away would move the others
 * under the finger.
 */
class StayingRows<T : Any> {
    @Volatile
    var rows = emptySet<T>()
        private set

    @Volatile
    private var during: Any? = null

    /** They stay for as long as [during], such as the filters and the visit of the list, is the same. */
    fun begin(during: Any) {
        if (during != this.during) rows = emptySet()
        this.during = during
    }

    fun add(shown: List<T>) {
        rows = rows + shown
    }
}

/** The rows of a list with something typed or filtered: those that show, and those it finds that only the filters leave out. */
data class Narrowed<T>(val shown: List<T>, val leftOut: List<T>)

fun RealmState.narrowed(
    direct: List<ConversationRow>,
    filters: DirectFilters,
    query: String,
    staying: StayingRows<Conversation>,
): Narrowed<ConversationRow> {
    val found = if (query.isEmpty()) direct else direct.filter { isFound(it.conversation as Conversation.Direct, query) }
    val (shown, leftOut) = found.partition { row ->
        val isKind = filters.kind == DirectKind.ANY || filters.kind == kindOf(row.conversation as Conversation.Direct)
        isKind && isUnread(filters.unread, filters.mentions, row.unread, row.hasMention, row.conversation in staying.rows)
    }
    if (filters.unread || filters.mentions) staying.add(shown.map { it.conversation })
    return Narrowed(shown, if (query.isEmpty()) emptyList() else leftOut)
}

private fun isUnread(unread: Boolean, mentions: Boolean, count: Int, hasMention: Boolean, stays: Boolean) =
    stays || ((!unread || count > 0) && (!mentions || hasMention))

private fun RealmState.kindOf(conversation: Conversation.Direct): DirectKind {
    val others = conversation.otherUserIds
    return when {
        others.size > 1 -> DirectKind.GROUPS
        others.singleOrNull()?.let(users::get)?.isBot == true -> DirectKind.BOTS
        else -> DirectKind.PEOPLE
    }
}

fun FolderFilter.has(channel: Channel): Boolean = when (this) {
    FolderFilter.Any -> true
    FolderFilter.Uncategorized -> channel.folderId == null
    is FolderFilter.Folder -> channel.folderId == id
}

/** The channels you're subscribed to that the filters let through, still in their sections, and those only the filters leave out. */
data class NarrowedChannels(val groups: List<ChannelGroup>, val leftOut: List<ChannelRow>)

fun List<ChannelGroup>.narrowed(filters: ChannelFilters, folder: FolderFilter, query: String, staying: StayingRows<Int>): NarrowedChannels {
    val found = if (query.isEmpty()) this else found(query)
    if (!filters.unread && !filters.mentions && folder == FolderFilter.Any) return NarrowedChannels(found, emptyList())
    val leftOut = ArrayList<ChannelRow>()
    val groups = found.mapNotNull { group ->
        val (shown, others) = group.all.partition { row ->
            folder.has(row.channel) &&
                isUnread(filters.unread, filters.mentions, row.unread, row.hasMention, row.channel.id in staying.rows)
        }
        leftOut += others
        if (shown.isEmpty()) null else ChannelGroup(group.section, shown)
    }
    if (filters.unread || filters.mentions) staying.add(groups.flatMap { group -> group.active.map { it.channel.id } })
    return NarrowedChannels(groups, if (query.isEmpty()) emptyList() else leftOut)
}
