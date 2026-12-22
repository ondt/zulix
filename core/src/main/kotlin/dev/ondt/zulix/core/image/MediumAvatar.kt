package dev.ondt.zulix.core.image

import java.net.URI

/** The server's usual profile pictures are this many pixels square (zerver/lib/thumbnail.py DEFAULT_AVATAR_SIZE). */
const val SMALL_AVATAR_SIZE = 100

private const val MEDIUM_AVATAR_SIZE = 500

/**
 * The 500 px version of the profile picture at the absolute [url], as zerver/lib/avatar.py names it,
 * or null if there's none to be found this way.
 *
 * Uploaded and generated pictures have it beside the small one, with "-medium" before ".png", on the
 * server or in its S3 bucket. Gravatar takes a size. The web app asks /avatar/<id>/medium instead,
 * which redirects to these, but needs your login, and another request for each person. That's also
 * the only way to the medium pictures of system bots, whose files have a hash in their names.
 */
fun mediumAvatarUrl(url: String): String? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    val path = uri.rawPath ?: return null
    if (uri.host == "secure.gravatar.com") {
        val query = uri.rawQuery.orEmpty().split('&').filter { it.isNotEmpty() && !it.startsWith("s=") }
        return url.substringBefore('?') + "?" + (query + "s=$MEDIUM_AVATAR_SIZE").joinToString("&")
    }
    // Files that come with the server, and organizations' icons (/user_avatars/<id>/realm/icon.png).
    if ("/static/" in path || "/realm/" in path) return null
    if (!path.endsWith(".png") || path.endsWith("-medium.png")) return null
    return url.substringBefore('?').removeSuffix(".png") + "-medium.png" + uri.rawQuery?.let { "?$it" }.orEmpty()
}
