package dev.ondt.zulix.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.content.isSameOrigin
import dev.ondt.zulix.core.content.parseInternalLink
import dev.ondt.zulix.core.content.parseUserLink
import dev.ondt.zulix.core.content.resolveRealmUrl
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.search.parseSearchLink
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.errorMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.URI

/** What a link opens. */
sealed interface LinkTarget {
    data class Person(val userId: Int) : LinkTarget

    /** A screen of Zulix. */
    data object Screen : LinkTarget

    /** The browser or another app, or a word on why it can't be opened. */
    data object Other : LinkTarget
}

/** Sends Zulip links to the right screen and everything else to the browser. */
class LinkOpener(
    private val context: Context,
    private val scope: CoroutineScope,
    private val api: ZulipApi,
    private val selfUserId: Int,
    private val onNavigate: (Screen) -> Unit,
    private val onOpenPerson: (Int) -> Unit,
    /** Opens other apps in their own task, rather than inside this one (a bubble). */
    private val newTask: Boolean = false,
    /** Names in links to searches need it, and it knows who there is. */
    private val realm: () -> RealmState? = { null },
) {
    private val realmUrl = api.credentials.realmUrl

    private fun screen(link: String): Screen? {
        parseInternalLink(link, realmUrl, selfUserId)?.let { return Screen.Feed(it.narrow, it.messageId) }
        val search = realm()?.let { parseSearchLink(link, realmUrl, it) } ?: return null
        val narrow = search.toNarrow(selfUserId)
        return if (narrow is Narrow.Search) Screen.Search(search = search) else Screen.Feed(narrow)
    }

    private fun isKnown(userId: Int) = realm()?.users?.containsKey(userId) != false

    /** What [open] does with [link]. */
    fun targetOf(link: String): LinkTarget = when {
        screen(link) != null -> LinkTarget.Screen
        else -> parseUserLink(link, realmUrl)?.takeIf(::isKnown)?.let(LinkTarget::Person) ?: LinkTarget.Other
    }

    fun open(link: String) {
        screen(link)?.let { return onNavigate(it) }
        parseUserLink(link, realmUrl)?.let {
            return if (isKnown(it)) onOpenPerson(it) else toast(context.getString(R.string.person_not_found))
        }
        val url = resolveRealmUrl(realmUrl, link)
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
            if (uri.scheme == "http" || uri.scheme == "https") {
                CustomTabsIntent.Builder().setShowTitle(true).build().apply { intent.inTask() }.launchUrl(context, uri)
            } else {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri).inTask())
            }
        } catch (_: ActivityNotFoundException) {
            toast(context.getString(R.string.open_failed))
        }
    }

    private fun Intent.inTask(): Intent = if (newTask) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) else this

    private fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
}
