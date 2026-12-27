package dev.ondt.zulix.core.content

import java.net.URI

/*
 * YouTube previews. The server (zerver/lib/markdown/__init__.py at 13.5, youtube_image) shows
 * YouTube's 320x180 mqdefault.jpg, through its image proxy (zerver/lib/camo.py): the src is then
 * "{CAMO_URI}{digest}/{the original address in hex}", or the original itself with the proxy off.
 * A preview a phone's width across enlarges that picture about two and a half times, so the app
 * loads YouTube's larger ones of the same video in its place, keeping the server's as the last
 * resort.
 */

private val YOUTUBE_THUMBNAIL = Regex("""https://i\.ytimg\.com/vi/([0-9A-Za-z_-]+)/mqdefault\.jpg""")
private val VIDEO_ID = Regex("[0-9A-Za-z_-]+")
private val HEX = Regex("(?:[0-9a-fA-F]{2})+")

/**
 * The address the server's image proxy loads for [src], read from its last path segment; null
 * when [src] isn't a proxy address.
 */
fun proxiedOriginal(src: String): String? {
    val path = runCatching { URI(src).rawPath }.getOrNull() ?: return null
    val last = path.substringAfterLast('/')
    if (!HEX.matches(last)) return null
    val bytes = ByteArray(last.length / 2) { last.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    return bytes.decodeToString().takeIf { it.startsWith("https://") || it.startsWith("http://") }
}

/**
 * The ID of the YouTube video whose picture [src] is, when it is YouTube's 320x180 picture
 * (i.ytimg.com/vi/{id}/mqdefault.jpg), directly or through the server's image proxy. [dataId] is
 * the preview's data-id, the server's own reading of the link; when there is one it must name the
 * same video. Null for every other picture, which stays as the server gave it.
 */
fun youTubeVideoId(src: String, dataId: String?): String? {
    val original = if (YOUTUBE_THUMBNAIL.matches(src)) src else proxiedOriginal(src) ?: return null
    val id = YOUTUBE_THUMBNAIL.matchEntire(original)?.groupValues?.get(1) ?: return null
    if (!dataId.isNullOrEmpty() && dataId != id) return null
    return id.takeIf { VIDEO_ID.matches(it) }
}

/**
 * A picture to try for a preview. [cropsToWide] is for YouTube's 4:3 pictures of 16:9 videos,
 * which have black bars above and below: shown cropped to 16:9, the bars are cut off.
 */
data class PreviewSource(val url: String, val cropsToWide: Boolean = false, val isServers: Boolean = false)

/**
 * What to load for [image]'s preview, in order, each tried when the one before fails: for a
 * YouTube video, YouTube's 1280x720 picture (missing for videos without one in HD), then its
 * 480x360 one, then the server's; for everything else, the server's alone. [serverUrl] is the
 * server's picture, made absolute.
 */
fun previewSources(image: Image, serverUrl: String): List<PreviewSource> {
    val id = image.youTubeId?.takeIf { image.kind == MediaKind.YOUTUBE }
    return if (id == null) listOf(PreviewSource(serverUrl, isServers = true)) else previewSources(id, serverUrl)
}

/** The same for the YouTube video with [youTubeId]. */
fun previewSources(youTubeId: String, serverUrl: String): List<PreviewSource> = listOf(
    PreviewSource("https://i.ytimg.com/vi/$youTubeId/maxresdefault.jpg"),
    PreviewSource("https://i.ytimg.com/vi/$youTubeId/hqdefault.jpg", cropsToWide = true),
    PreviewSource(serverUrl, isServers = true),
)

/** The size of YouTube's mqdefault.jpg, which the preview keeps whichever picture fills it. */
const val YOUTUBE_PREVIEW_WIDTH = 320
const val YOUTUBE_PREVIEW_HEIGHT = 180

/**
 * Whether a request for [url] may carry your login ([realmUrl]'s API key): only uploaded files
 * (/user_uploads/) on your own server, by the same scheme, host and port. Never other hosts, such
 * as YouTube's pictures, nor your server's image proxy.
 */
fun sendsLoginTo(url: String, realmUrl: String): Boolean {
    val path = runCatching { URI(url).rawPath }.getOrNull() ?: return false
    return path.startsWith("/user_uploads/") && isSameOrigin(url, realmUrl)
}

/**
 * [url], and for a file that needs a login, whose: that of [userId] on [realmUrl]. Two accounts can be on one
 * server, and one may not see what the other does. It's in the part after #, which no server is sent, but by
 * which the caches of pictures tell the two apart.
 */
fun withLoginOf(url: String, realmUrl: String, userId: Int): String =
    if (sendsLoginTo(url, realmUrl)) "${url.substringBefore('#')}#$LOGIN$userId" else url.withoutLogin()

/**
 * Without the part after # if that names a login. Only the app itself may say whose login to use, never an address that a server
 * or a message has. Parsers of addresses drop line breaks and tabs, so those don't hide it.
 */
fun String.withoutLogin(): String {
    val fragment = substringAfter('#', "")
    return if (loginIn(fragment.filterNot { it.isWhitespace() || it.isISOControl() }) != null) substringBefore('#') else this
}

/** The user ID that [withLoginOf] put into an address with this [fragment], as it's written there, or null. */
fun loginIn(fragment: String?): Int? = fragment?.takeIf { it.startsWith(LOGIN) }?.removePrefix(LOGIN)?.toIntOrNull()

private const val LOGIN = "login-of-"

/**
 * Which of [sources] to try after the one at [index] failed, or first when [index] is -1,
 * passing over those [isMissing] says aren't there; the server's own picture is always tried.
 * Null when there is nothing left.
 */
fun nextPreviewSource(sources: List<PreviewSource>, index: Int, isMissing: (String) -> Boolean): Int? =
    (index + 1 until sources.size).firstOrNull { sources[it].isServers || !isMissing(sources[it].url) }
