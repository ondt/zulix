package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.Event
import dev.ondt.zulix.core.model.MessageFlag
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * A reason why applying events may not lead to what the server has, so the account's whole state is downloaded
 * again: at once if it [isUrgent], and otherwise at the next quiet moment, as what's missing is minor.
 */
internal class Doubt(val reason: String, val isUrgent: Boolean)

/** An event as it came, and what it says. */
internal class Heard(val json: JsonObject, val event: Event) {
    val id: Long = Event.id(json)
    val type: String get() = (json["type"] as? JsonPrimitive)?.contentOrNull.orEmpty()

    /** Whether it's one of those that [RealmState.reduce] has nothing to do for. */
    val isForState: Boolean get() = type !in STATELESS_EVENTS
}

/** The types of events that never change a [RealmState]: they're about what's going on, or only about messages. */
private val STATELESS_EVENTS = setOf(
    "heartbeat", "typing", "typing_edit_message", "presence", "reaction", "submessage", "attachment", "invites_changed", "restart",
)

/**
 * What's doubtful about [answer], the events that came after the one with the ID [after], or null if nothing is.
 *
 * The server numbers the events of a queue without gaps, except that it merges changes of message flags that wait in the
 * queue: all of them that add the same flag become one, with the ID of the last, and so do those that take one away. Only
 * marking as unread is never merged, nor is "all" (Zulip's event_queue.py EventQueue.push). So a gap is fine where such an event
 * comes later. Merging also loses the order of adding and taking away, so where one answer does both to one message,
 * there's no telling which was last.
 */
internal fun doubtIn(answer: List<Heard>, after: Long, state: RealmState): Doubt? {
    val lastMerged = answer.lastOrNull { it.isMerged }?.id ?: -1
    var expected = after + 1
    for (heard in answer) {
        if (heard.id < expected) return Doubt("event ${heard.id} came where $expected was due", isUrgent = true)
        if (heard.id > expected && heard.id > lastMerged) return Doubt("no event $expected before ${heard.id}", isUrgent = true)
        expected = heard.id + 1
    }
    flagsInDoubt(answer)?.let { return it }
    var minor: Doubt? = null
    for (heard in answer) {
        val doubt = heard.doubt(state) ?: continue
        if (doubt.isUrgent) return doubt
        minor = doubt
    }
    return minor
}

private val Heard.isMerged: Boolean
    get() = event is Event.UpdateFlags && !event.all && !(event.op == "remove" && event.flag == MessageFlag.READ)

/** The messages for which [answer] both adds and takes away the same flag, in an order that's lost, where only the messages have it. */
internal fun messagesInDoubt(answer: List<Heard>): Set<Long> {
    val changes =
        answer.map { it.event }.filterIsInstance<Event.UpdateFlags>().filter {
            it.flag != MessageFlag.READ && it.flag != MessageFlag.STARRED
        }
    return changes.groupBy { it.flag }.values.flatMapTo(HashSet()) { ofFlag ->
        val (added, removed) = ofFlag.partition { it.op == "add" }
        added.flatMapTo(HashSet()) { it.messages } intersect removed.flatMapTo(HashSet()) { it.messages }
    }
}

private fun flagsInDoubt(answer: List<Heard>): Doubt? {
    val changes = answer.map { it.event }.filterIsInstance<Event.UpdateFlags>().filter {
        !it.all && (it.flag == MessageFlag.READ || it.flag == MessageFlag.STARRED)
    }
    if (changes.isEmpty()) return null
    val deleted = answer.flatMapTo(HashSet()) { (it.event as? Event.DeleteMessages)?.ids.orEmpty() }
    for ((flag, ofFlag) in changes.groupBy { it.flag }) {
        val (added, removed) = ofFlag.partition { it.op == "add" }
        val both = added.flatMapTo(HashSet()) { it.messages }
        if (removed.any { change -> change.messages.any { it in both } }) return Doubt("$flag was added and removed", isUrgent = true)
        // The merged one comes after the deletion, however early the message was starred.
        if (flag == MessageFlag.STARRED && both.any { it in deleted }) return Doubt("a starred message was deleted", isUrgent = true)
    }
    return null
}

/** What's doubtful about this event by itself, once [state] has those before it. */
internal fun Heard.doubt(state: RealmState): Doubt? = when (val event = event) {
    is Event.Ignored -> Doubt("unknown event $type", isUrgent = true).takeIf { isForState }

    is Event.Restarted -> if (event.featureLevel != state.featureLevel) {
        Doubt("the server is at feature level ${event.featureLevel} now", isUrgent = true)
    } else {
        // Its own settings may be others, which no event tells.
        Doubt("the server was restarted", isUrgent = false)
    }

    is Event.UserUpdated -> when {
        // What you can see and do changes in many places, not all of which have events.
        event.person.id == state.selfUserId && event.person.role != null -> Doubt("your role changed", isUrgent = true)

        // Their groups and permissions are back too, without events.
        event.person.isActive == true -> Doubt("someone was reactivated", isUrgent = false)

        else -> null
    }

    // Its subscribers were counted before it was sent, and the events about those who came last may follow or not.
    is Event.ChannelsCreated -> Doubt("a channel appeared", isUrgent = false).takeIf { event.streams.any { (it.subscriberCount ?: 0) > 0 } }

    // It has two numbers of subscribers: a count from before you came, and a list. They usually fit together.
    is Event.SubscriptionsAdded -> Doubt("the subscribers of a channel don't add up", isUrgent = false).takeIf {
        event.subscriptions.any { it.subscribers != null && it.subscribers.size <= (it.subscriberCount ?: 0) }
    }

    // What you chose for its topics is back too, without events.
    is Event.ChannelChanged ->
        Doubt("a channel was unarchived", isUrgent = false).takeIf {
            event.property == "is_archived" && event.value.jsonPrimitive.booleanOrNull == false
        }

    // Some of what register says is in your language.
    is Event.UserSettingUpdated -> Doubt("your language changed", isUrgent = false).takeIf { event.property == "default_language" }

    else -> null
}

/** Every message it deletes. */
internal val Event.DeleteMessages.ids: List<Long> get() = messageIds + listOfNotNull(messageId)

/** [Heard.json] for the journal: without the text of messages, which the state doesn't need and the messages' own table has. */
internal fun Heard.forJournal(): String = when (type) {
    "message" -> JsonObject(json + ("message" to JsonObject((json["message"] as JsonObject).with("content", JsonPrimitive("")))))
    "update_message" -> if ("rendered_content" in json) json.with("rendered_content", JsonPrimitive("")) else json
    else -> json
}.toString()

private fun JsonObject.with(name: String, value: JsonElement) = JsonObject(this + (name to value))
