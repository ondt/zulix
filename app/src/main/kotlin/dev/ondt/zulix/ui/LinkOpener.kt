package dev.ondt.zulix.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.net.toUri
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.content.InternalLink
import dev.ondt.zulix.core.content.isSameOrigin
import dev.ondt.zulix.core.content.parseInternalLink
import dev.ondt.zulix.core.content.parseUserLink
import dev.ondt.zulix.core.content.resolveRealmUrl
import dev.ondt.zulix.core.content.webAppPlace
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.search.parseSearchLink
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canCreateChannels
import dev.ondt.zulix.core.session.canCreateGroups
import dev.ondt.zulix.core.session.canInvite
import dev.ondt.zulix.core.session.canSeeSettings
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.home.HomeView
import dev.ondt.zulix.ui.person.HasSheet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.URI

/** What a link opens. */
sealed interface LinkTarget {
    data class Person(val userId: Int) : LinkTarget

    /** A screen of Zulix. */
    data object Screen : LinkTarget

    /** A sheet over the open screen. */
    data class Sheet(val of: HasSheet) : LinkTarget

    /** The browser or another app, or a word on why it can't be opened. */
    data object Other : LinkTarget
}

/**
 * Whether [link] is to anything on the server [realmUrl] that opens in Zulix rather than in the browser: messages, a person, a
 * channel, a group, or another view or setting that Zulix has. Whether that person, channel or group exists isn't known here.
 */
fun isZulipLink(link: String, realmUrl: String): Boolean {
    val place = webAppPlace(link, realmUrl) ?: return false
    return place.first() in setOf("narrow", "topics", "user") || WebAppPlaces.screenOf(place) != null || WebAppPlaces.isSheet(place)
}

/** What Zulix has for the places in the web app that aren't messages, see [webAppPlace]. */
private object WebAppPlaces {
    /** The one that shows what the web app has at [place], other than messages. Null if it's a sheet, or Zulix has none. */
    fun screenOf(place: List<String>): Screen? = when (place.first()) {
        "topics" -> place.takeIf { it.size > 2 && it[1] in CHANNEL }?.id(2)?.let(Screen::ChannelTopics)

        "inbox" -> HomeView.INBOX.toScreen()

        "recent", "recent_topics" -> HomeView.RECENT.toScreen()

        "feed", "all_messages" -> HomeView.COMBINED_FEED.toScreen()

        "drafts" -> HomeView.DRAFTS.toScreen()

        "scheduled" -> HomeView.SCHEDULED.toScreen()

        "reminders" -> HomeView.REMINDERS.toScreen()

        "message-formatting" -> Screen.FormattingHelp

        "about-zulip" -> Screen.About

        "settings" -> when (place.getOrNull(1)) {
            null, "" -> Screen.Settings
            "profile" -> Screen.EditProfile()
            "account-and-privacy" -> Screen.AccountSettings
            "preferences" -> Screen.Preferences
            "notifications" -> Screen.NotificationSettings
            "your-bots", "bots" -> Screen.Bots
            "alert-words" -> Screen.AlertWords
            "uploaded-files" -> Screen.Uploads
            "topics" -> Screen.ConfiguredTopics
            "muted-users" -> Screen.MutedPeople
            else -> null
        }

        // The rest of these is for administrators, and opens in the browser.
        "organization" -> when (place.getOrNull(1)) {
            "users" -> Screen.Invitations.takeIf { place.getOrNull(2) == "invitations" }
            "bots", "bot-list-admin" -> Screen.Bots
            "emoji-settings" -> Screen.CustomEmoji
            else -> null
        }

        "channels", "streams" -> when (place.getOrNull(1)) {
            null, "", "subscribed" -> HomeView.CHANNELS.toScreen()

            "available", "all" -> Screen.BrowseChannels()

            "archived" -> Screen.ArchivedChannels

            "new" -> Screen.CreateChannel()

            "folders" -> place.id(2)?.takeIf { place.getOrNull(3) == "new" }?.let { Screen.CreateChannel(it) }

            // The rest about a channel is in its sheet.
            else -> place.id(1)?.let { id ->
                when (place.getOrNull(3)) {
                    "subscribers" -> Screen.ChannelSubscribers(id)
                    "permissions" -> Screen.ChannelSettings(id)
                    else -> null
                }
            }
        }

        "groups" -> when (place.getOrNull(1)) {
            null, "", "all", "your" -> Screen.UserGroups

            "roles" -> Screen.Roles

            "new" -> Screen.CreateGroup

            else -> place.id(1)?.let { id ->
                when (place.getOrNull(3)) {
                    "members" -> Screen.GroupMembers(id)
                    "permissions" -> Screen.GroupSettings(id)
                    else -> null
                }
            }
        }

        else -> null
    }

    /** Whether it's a sheet here: a channel's or a group's own place, the ways to invite people, or the search operators. */
    fun isSheet(place: List<String>) = (place.first() in setOf("channels", "streams", "groups") && place.id(1) != null) ||
        place.first() in setOf("invite", "search-operators")

    fun List<String>.id(index: Int) = getOrNull(index)?.substringBefore('-')?.toIntOrNull()

    private val CHANNEL = setOf("channel", "stream")
}

/** Sends Zulip links to the right screen and everything else to the browser. */
class LinkOpener(
    private val context: Context,
    private val scope: CoroutineScope,
    private val api: ZulipApi,
    private val selfUserId: Int,
    private val onNavigate: (Screen) -> Unit,
    private val onOpenPerson: (Int) -> Unit,
    private val onOpenSheet: (HasSheet) -> Unit,
    /** Opens other apps in their own task, rather than inside this one (a bubble). */
    private val newTask: Boolean = false,
    /** As chosen when a link is opened. */
    private val browser: () -> LinkBrowser,
    /** Opens a link that leads into another of your organizations there. False if none has it. */
    private val openElsewhere: (link: String) -> Boolean = { false },
    /** The conversation that a message is in by now. Null if that can't be told. */
    private val placeOf: suspend (messageId: Long) -> Conversation? = { null },
    /** What's on screen. Once it's something else, a link that still looks for its message opens nothing. */
    private val shown: () -> Any? = { null },
    /** Names in links to searches need it, and it knows who there is. */
    private val realm: () -> RealmState? = { null },
) {
    private val realmUrl = api.credentials.realmUrl

    /** Whether the link tapped last still waits for the server to say where its message is. */
    val isLooking get() = looking != null

    /** Told apart by identity, as the one before may end after the next began. */
    private var looking by mutableStateOf<Any?>(null)

    private var opening: Job? = null

    private fun feed(link: InternalLink): Screen.Feed = when {
        // To a whole topic, whose message is only there to find it by. It opens at the first unread message.
        link.topic != null && !link.isToMessage -> Screen.Feed(link.narrow)

        else -> Screen.Feed(link.narrow, link.messageId, pulses = link.isToMessage)
    }

    private val InternalLink.topic get() = (narrow as? Narrow.InConversation)?.conversation as? Conversation.Topic

    /**
     * Where the messages of [link] are by now. Topics are renamed, resolved and moved to other channels, and the message in
     * the link leads to where they went. If nobody can tell, it's where the link says. Null once something else was opened.
     */
    private suspend fun followed(link: InternalLink): Screen.Feed? {
        val messageId = link.messageId
        if (link.topic == null || messageId == null) return feed(link)
        val before = shown()
        var place: Conversation? = null
        val look = Any()
        looking = look
        try {
            coroutineScope {
                val search = launch { place = placeOf(messageId) }
                val leave = launch {
                    snapshotFlow(shown).first { it != before }
                    search.cancel()
                }
                search.join()
                leave.cancel()
            }
        } finally {
            if (looking === look) looking = null
        }
        if (shown() != before) return null
        return feed(place?.let { link.copy(narrow = Narrow.InConversation(it)) } ?: link)
    }

    private fun screen(link: String): Screen? {
        parseInternalLink(link, realmUrl, selfUserId)?.let { return feed(it) }
        webAppPlace(link, realmUrl)?.let(WebAppPlaces::screenOf)?.let { screen -> return screen.takeIf(::isAllowed) }
        val search = realm()?.let { parseSearchLink(link, realmUrl, it) } ?: return null
        val narrow = search.toNarrow(selfUserId)
        return if (narrow is Narrow.Search) Screen.Search(search = search) else Screen.Feed(narrow)
    }

    /** The web app refuses the others too, or leaves them out. */
    private fun isAllowed(screen: Screen) = when (screen) {
        is Screen.CreateChannel -> realm()?.canCreateChannels != false
        is Screen.ChannelSubscribers -> canSeeSettings(screen.channelId)
        is Screen.ChannelSettings -> canSeeSettings(screen.channelId)
        is Screen.GroupMembers -> hasGroup(screen.groupId)
        is Screen.GroupSettings -> hasGroup(screen.groupId)
        Screen.CreateGroup -> realm()?.canCreateGroups != false
        Screen.Invitations -> realm()?.canInvite != false
        else -> true
    }

    private fun hasGroup(id: Int) = realm()?.userGroups?.containsKey(id) == true

    private fun canSeeSettings(channelId: Int) = realm()?.run { channel(channelId)?.let { canSeeSettings(it) } } == true

    /** What the web app has at the place of [link], if that's a sheet here. */
    private fun sheet(link: String): HasSheet? {
        val place = webAppPlace(link, realmUrl) ?: return null
        when (place.first()) {
            "invite" -> return HasSheet.Inviting.takeIf { realm()?.canInvite == true }
            "search-operators" -> return HasSheet.SearchOperators
        }
        val id = with(WebAppPlaces) { place.id(1) } ?: return null
        return when (place.first()) {
            "channels", "streams" -> HasSheet.InChannel(id).takeIf { realm()?.channel(id) != null }
            "groups" -> HasSheet.Group(id).takeIf { realm()?.userGroups?.containsKey(id) == true }
            else -> null
        }
    }

    /** Whether the web app would call it an invalid URL, rather than open it. Without the server's data, that can't be told. */
    private fun isInvalid(link: String) = realm() != null && webAppPlace(link, realmUrl)?.first() in setOf("narrow", "topics")

    private fun isKnown(userId: Int) = realm()?.users?.containsKey(userId) != false

    /** What [open] does with [link]. */
    fun targetOf(link: String): LinkTarget = when {
        screen(link) != null -> LinkTarget.Screen

        else -> sheet(link)?.let(LinkTarget::Sheet)
            ?: parseUserLink(link, realmUrl)?.takeIf(::isKnown)?.let(LinkTarget::Person) ?: LinkTarget.Other
    }

    fun open(link: String) {
        opening?.cancel()
        opening = scope.launch(start = CoroutineStart.UNDISPATCHED) { follow(link) }
    }

    /** Opens [link] like [open], once it's known where that leads, and right after [onReady]. False if you went elsewhere meanwhile. */
    suspend fun follow(link: String, onReady: () -> Unit = {}): Boolean {
        val messages = parseInternalLink(link, realmUrl, selfUserId)
        if (messages == null) {
            onReady()
            openNow(link)
            return true
        }
        val screen = followed(messages) ?: return false
        onReady()
        onNavigate(screen)
        return true
    }

    private fun openNow(link: String) {
        screen(link)?.let { return onNavigate(it) }
        sheet(link)?.let { return onOpenSheet(it) }
        if (isInvalid(link)) return toast(context.getString(R.string.link_invalid))
        parseUserLink(link, realmUrl)?.let {
            return if (isKnown(it)) onOpenPerson(it) else toast(context.getString(R.string.person_not_found))
        }
        val url = resolveRealmUrl(realmUrl, link)
        if (!isSameOrigin(url, realmUrl) && openElsewhere(url)) return
        val path = runCatching { URI(url).path }.getOrNull().orEmpty()
        if (isSameOrigin(url, realmUrl) && path.startsWith("/user_uploads/")) openUpload(path) else openInBrowser(url)
    }

    /**
     * A video, where the web app plays it in its lightbox: a site's video (YouTube, Vimeo) in that
     * site's app if there is one, else the browser; a video file ([isFile]) in an app that plays
     * videos, else the browser. Uploads go as a short-lived link, as other apps have no login.
     */
    fun openVideo(link: String, isFile: Boolean) {
        val url = resolveRealmUrl(realmUrl, link)
        val path = runCatching { URI(url).path }.getOrNull().orEmpty()
        if (!isSameOrigin(url, realmUrl) || !path.startsWith("/user_uploads/")) return openInApp(url, isFile)
        scope.launch {
            try {
                openInApp(api.temporaryFileUrl(path), isFile = true)
            } catch (e: ZulipException) {
                toast(context.resources.errorMessage(e))
            } catch (e: IOException) {
                toast(context.resources.errorMessage(e))
            }
        }
    }

    private fun openInApp(url: String, isFile: Boolean) {
        val uri = url.toUri()
        if (uri.scheme != "http" && uri.scheme != "https") return toast(context.getString(R.string.open_failed))
        val intent = Intent(Intent.ACTION_VIEW).addCategory(Intent.CATEGORY_BROWSABLE)
        if (isFile) {
            intent.setDataAndType(uri, videoType(uri.path.orEmpty()))
        } else {
            intent.data = uri
            // Only an app made for the site; a browser would open as a whole browser, not a tab.
            if (Build.VERSION.SDK_INT >= 30) intent.addFlags(Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER) else return openInBrowser(url)
        }
        try {
            context.startActivity(intent.inTask())
        } catch (_: ActivityNotFoundException) {
            openInBrowser(url)
        }
    }

    private fun videoType(path: String) = when (path.substringAfterLast('.', "").lowercase()) {
        "mp4", "m4v" -> "video/mp4"
        "mov" -> "video/quicktime"
        "webm" -> "video/webm"
        else -> "video/*"
    }

    /** The browser has no login, so it gets a short-lived link instead. */
    private fun openUpload(path: String) {
        scope.launch {
            try {
                openInBrowser(api.temporaryFileUrl(path))
            } catch (e: ZulipException) {
                toast(context.resources.errorMessage(e))
            } catch (e: IOException) {
                toast(context.resources.errorMessage(e))
            }
        }
    }

    private fun openInBrowser(url: String) {
        val uri = url.toUri()
        // Messages are written by other people: don't let one start arbitrary apps.
        if (uri.scheme !in setOf("http", "https", "mailto", "tel")) return toast(context.getString(R.string.open_failed))
        try {
            // Either way, an app that's made for the site goes first: Android looks for one with both.
            if (uri.scheme != "http" && uri.scheme != "https") {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri).inTask())
            } else if (browser() == LinkBrowser.APP) {
                // Without a task of its own, the browser would open as a part of Zulix.
                val intent = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).awayFromZulix(context, uri))
            } else {
                val tab = CustomTabsIntent.Builder().setShowTitle(true).build()
                tab.intent.inTask().awayFromZulix(context, uri)
                tab.launchUrl(context, uri)
            }
        } catch (_: ActivityNotFoundException) {
            toast(context.getString(R.string.open_failed))
        }
    }

    private fun Intent.inTask(): Intent = if (newTask) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) else this

    private fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
}
