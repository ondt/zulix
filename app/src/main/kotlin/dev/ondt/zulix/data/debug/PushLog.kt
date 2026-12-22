package dev.ondt.zulix.data.debug

import dev.ondt.zulix.core.session.Trouble
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

/** What Zulix did with a push, or something else that decides whether they come. */
@Serializable
data class PushEntry(
    /** When the push arrived, or when it happened, in milliseconds since 1970. */
    val at: Long,
    val what: What,
    val kind: Kind? = null,
    /** When the message was sent, by the server's clock. */
    val messageAt: Long? = null,
    /** When Google got the push, by its clock. */
    val googleAt: Long? = null,
    /** Whether Google took away the high priority that wakes a sleeping phone. */
    val wasLowered: Boolean = false,
    val messageId: Long? = null,
    val channelId: Int? = null,
    /** How many messages a push removed. */
    val count: Int? = null,
    val trouble: Trouble? = null,
) {
    enum class Kind { MESSAGE, REMOVE, TEST, UNKNOWN }

    enum class What {
        SHOWN,

        /** Added without a sound to a notification you were alerted to already. */
        SHOWN_QUIETLY,
        HIDDEN_CONVERSATION_OPEN,
        BLOCKED_BY_ANDROID,

        /** Its kind of notification is turned off in Android's settings. */
        CHANNEL_OFF,
        DUPLICATE,
        REMOVED,
        NOTHING_TO_REMOVE,
        OTHER_LOGIN,
        NOT_REGISTERED,
        OLD_FORMAT,
        UNREADABLE,
        FAILED,
        UNKNOWN_KIND,

        /** Google had too many for this phone, or kept them for too long. */
        DROPPED_BY_GOOGLE,
        NEW_TOKEN,
        REGISTERED,
        NO_TOKEN,
        SERVICE_REFUSED,
        REGISTRATION_FAILED,
        NOT_RECORDED,
    }
}

@Singleton
class PushLog @Inject constructor(private val logs: DebugLogs) {
    val isOn get() = logs.isRecording

    fun add(entry: PushEntry) = logs.pushes.add(entry)

    fun add(what: PushEntry.What, trouble: Trouble? = null) = add(PushEntry(System.currentTimeMillis(), what, trouble = trouble))

    /** Before the app may be ended again, as after a push. */
    suspend fun save() = logs.save(logs.pushes)
}
