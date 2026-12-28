package dev.ondt.zulix.core.model

import kotlinx.serialization.Serializable
import java.net.URI
import java.net.URISyntaxException
import kotlin.random.Random

/** Who makes the links to calls, by the server's number (realm_available_video_chat_providers). */
enum class CallProvider(
    val id: Int,
    val title: String,
    val hasVoice: Boolean,
    /** For one that makes calls for an account of your own there, which has to be connected to Zulip first: its name in addresses. */
    val slug: String? = null,
) {
    JITSI(1, "Jitsi Meet", hasVoice = true),
    ZOOM(3, "Zoom", hasVoice = true, slug = "zoom"),
    BIG_BLUE_BUTTON(4, "BigBlueButton", hasVoice = true),

    /** Zoom without everyone connecting an account of their own. */
    ZOOM_FOR_ALL(5, "Zoom", hasVoice = true),
    CONSTRUCTOR_GROUPS(6, "Constructor Groups", hasVoice = false),
    NEXTCLOUD_TALK(7, "Nextcloud Talk", hasVoice = false),
    WEBEX(8, "Webex", hasVoice = false, slug = "webex"),
    GOOGLE_MEET(9, "Google Meet", hasVoice = false, slug = "google_meet"),
    ;

    /**
     * The page on the Zulip server that connects the account (video_calls.py register_user). It needs the web app's login, so
     * it's for the browser.
     */
    val connectPath: String? get() = slug?.let { "/calls/$it/register" }

    companion object {
        /** The one that events of this [type] tell of, such as "has_zoom_token". */
        internal fun ofEvent(type: String) = entries.find { it.slug != null && type == "has_${it.slug}_token" }
    }
}

/** What the organization makes links to calls with. */
@Serializable
data class CallSettings(
    /** The server's number for the provider: 0 for none, or one of [CallProvider]. */
    val providerId: Int = 0,
    /** The organization's own Jitsi server, if it isn't the one the Zulip server has for everybody. */
    val jitsiUrl: String? = null,
    val serverJitsiUrl: String? = null,
    /** Those your account is connected to. */
    val connected: Set<CallProvider> = emptySet(),
    /** Whether only accounts of the organization's own Google Workspace can make Google Meet calls. */
    val isGoogleInternal: Boolean = false,
) {
    /** Whether [provider] makes calls only once your account there is connected. */
    fun needsAccount(provider: CallProvider): Boolean = provider.slug != null && provider !in connected

    internal fun withAccount(provider: CallProvider, isConnected: Boolean) =
        copy(connected = if (isConnected) connected + provider else connected - provider)

    /** Null if there are no calls (compose_call.ts compute_show_video_chat_button). */
    val provider: CallProvider?
        get() = CallProvider.entries.find { it.id == providerId }.takeIf { it != CallProvider.JITSI || jitsi != null }

    private val jitsi get() = (jitsiUrl ?: serverJitsiUrl)?.takeIf { it.isNotEmpty() }

    /** The address of a new call on the Jitsi server, which starts as soon as someone opens it. Null without a server. */
    fun newJitsiCall(isVoice: Boolean, random: Random = Random.Default): String? {
        val base = try {
            URI(jitsi ?: return null)
        } catch (_: URISyntaxException) {
            return null
        }
        val path = base.rawPath.orEmpty().removeSuffix("/") + "/" + random.nextLong(100_000_000_000_000, 1_000_000_000_000_000)
        // Said both ways, because Jitsi remembers how you joined the last call.
        return "${base.scheme}://${base.rawAuthority}$path#config.startWithVideoMuted=$isVoice"
    }
}
