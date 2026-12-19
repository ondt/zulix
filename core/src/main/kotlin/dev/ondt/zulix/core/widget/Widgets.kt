package dev.ondt.zulix.core.widget

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/*
 * Polls and to-do lists, which the web app calls widgets (web/src/submessage.ts, poll_data.ts,
 * todo_data.ts, widget_schema.ts at the reference commit). A widget message has submessages:
 * the first says what the widget is, and each later one is an event, such as a vote, a new
 * option or a task checked. The widget's state is what replaying them in order gives, with the
 * same rules as the web app, so every client agrees on it.
 */

/** One submessage of a message, as the server sends it. */
data class Submessage(val id: Long, val senderId: Int, val msgType: String, val content: String) {
    companion object {
        /** The ones in the server's list that have every field; the rest are left out. */
        fun listOf(array: JsonArray?): List<Submessage> = array.orEmpty().mapNotNull(::of)

        /** From the raw JSON kept in the store, see [dev.ondt.zulix.core.store.StoredMessage.submessages]. */
        fun decode(json: String?): List<Submessage> =
            if (json == null) emptyList() else listOf(runCatching { Json.parseToJsonElement(json) as? JsonArray }.getOrNull())

        private fun of(element: JsonElement): Submessage? {
            val obj = element as? JsonObject ?: return null
            fun field(name: String) = obj[name] as? JsonPrimitive
            return Submessage(
                id = field("id")?.longOrNull ?: return null,
                senderId = field("sender_id")?.longOrNull?.toInt() ?: return null,
                msgType = field("msg_type")?.takeIf { it.isString }?.content ?: return null,
                content = field("content")?.takeIf { it.isString }?.content ?: return null,
            )
        }

        /**
         * [raw], the server's JSON list, with [submessage] added at the end, as the web app's
         * submessage.update_message does; null if it has one with that ID already.
         */
        fun appended(raw: String?, messageId: Long, submessage: Submessage): String? {
            val array = raw?.let { runCatching { Json.parseToJsonElement(it) as? JsonArray }.getOrNull() } ?: JsonArray(emptyList())
            if (listOf(array).any { it.id == submessage.id }) return null
            return JsonArray(
                array + buildJsonObject {
                    put("id", submessage.id)
                    put("message_id", messageId)
                    put("sender_id", submessage.senderId)
                    put("msg_type", submessage.msgType)
                    put("content", submessage.content)
                },
            ).toString()
        }
    }
}

/**
 * A submessage of yours that the server hasn't sent back yet, shown meanwhile. [after] is the
 * newest submessage of the message when it was sent: the server's copy is newer than that.
 */
data class LocalSubmessage(val messageId: Long, val content: String, val after: Long, val localId: Long)

/** What a widget message shows instead of its text. */
sealed interface Widget

/**
 * A poll. Options are in the order they were added, the ones written in the message first.
 * [isYours] if you sent the message: only you may change the question.
 */
data class Poll(
    val question: String,
    val options: List<PollOption>,
    val isYours: Boolean,
    /** The idx your next new option takes, the web app's my_idx. */
    val nextIdx: Long,
) : Widget {
    /** The web app's "We are about to have a poll. Please wait for the question." */
    val isWaitingForQuestion get() = !isYours && question.trim().isEmpty()

    /** The web app asks its author for a question at once when there's none. */
    val asksForQuestion get() = isYours && question.isEmpty()

    fun hasOption(text: String) = options.any { it.text == text }

    /** Votes for the option, or takes your vote back if you voted for it. */
    fun voteEvent(key: String): JsonObject = buildJsonObject {
        put("type", "vote")
        put("key", key)
        put("vote", if (options.find { it.key == key }?.isYourVote == true) -1 else 1)
    }

    /** Null for an empty option, or one the poll has. */
    fun newOptionEvent(text: String): JsonObject? {
        val option = text.trim()
        if (option.isEmpty() || hasOption(option)) return null
        return buildJsonObject {
            put("type", "new_option")
            put("idx", nextIdx)
            put("option", option)
        }
    }

    /** Null if it's not your poll, or nothing changes: an empty question keeps the old one, as in the web app. */
    fun questionEvent(text: String): JsonObject? {
        val new = text.trim()
        if (!isYours || new.isEmpty() || new == question) return null
        return buildJsonObject {
            put("type", "question")
            put("question", new)
        }
    }
}

/** [voterIds] in the order they voted, which is the order the web app names them in. */
data class PollOption(val key: String, val text: String, val voterIds: List<Int>, val isYourVote: Boolean)

/**
 * A to-do list. [title] is null for the default, which the web app shows as "Task list". Tasks
 * are in the order they were added, done or not.
 */
data class TodoList(
    val title: String?,
    val tasks: List<Task>,
    val isYours: Boolean,
    /** The web app's my_idx: your next task takes the one after it. */
    val lastIdx: Long,
) : Widget {
    fun hasTask(name: String) = tasks.any { it.name == name }

    /** Null for a task without a name, or one the list has. The description may be empty. */
    fun newTaskEvent(name: String, description: String): JsonObject? {
        val task = name.trim()
        if (task.isEmpty() || hasTask(task)) return null
        return buildJsonObject {
            put("type", "new_task")
            put("key", lastIdx + 1)
            put("task", task)
            put("desc", description.trim())
            put("completed", false)
        }
    }

    /** Null if it's not your list, or nothing changes. */
    fun titleEvent(text: String): JsonObject? {
        val new = text.trim()
        if (!isYours || new.isEmpty() || new == (title ?: DEFAULT_TITLE)) return null
        return buildJsonObject {
            put("type", "new_task_list_title")
            put("title", new)
        }
    }

    /** Checks the task, or unchecks it. */
    fun strikeEvent(key: String): JsonObject = buildJsonObject {
        put("type", "strike")
        put("key", key)
    }

    companion object {
        /** The web app's default title, untranslated. Screens show their own translation. */
        const val DEFAULT_TITLE = "Task list"
    }
}

data class Task(val key: String, val name: String, val description: String, val isDone: Boolean)

/**
 * A bot's buttons, which the web app calls a zform (zform.ts, zform_data.ts): a [heading], then
 * [choices], each a button with its short name and the long name next to it. Tapping one sends
 * its [Choice.reply] as your reply (see [Choice.replyContent]). A zform with no form at all
 * (null extra_data) shows nothing, as in the web app.
 */
data class ChoiceForm(val heading: String, val choices: List<Choice>) : Widget {
    companion object {
        val EMPTY = ChoiceForm("", emptyList())
    }
}

data class Choice(val shortName: String, val longName: String, val reply: String) {
    /**
     * What the reply to a message from [senderName] says, as the web app's transmit.reply_message
     * writes it: in a channel it starts by mentioning the sender (people.get_mention_syntax, with
     * the ID when two people share the name or the name is a wildcard's); in a direct message
     * it's just the reply.
     */
    fun replyContent(isChannel: Boolean, senderName: String, senderId: Int, nameIsShared: Boolean): String {
        if (!isChannel) return reply
        val withId = nameIsShared || senderName in WILDCARDS
        return "@**$senderName${if (withId) "|$senderId" else ""}** $reply"
    }

    private companion object {
        val WILDCARDS = setOf("all", "everyone", "stream", "channel", "topic")
    }
}

object Widgets {
    /**
     * The widget [submessages] make, for a message from [senderId], or null when they make none
     * (then the message shows its text, as in the web app). [local] are yours on their way to
     * the server; the ones the server already sent back are left out.
     */
    fun of(senderId: Int, submessages: List<Submessage>, selfUserId: Int, local: List<LocalSubmessage> = emptyList()): Widget? {
        if (submessages.isEmpty()) return null
        val sorted = submessages.sortedBy { it.id }
        val pending = notYetIn(sorted, local, selfUserId)
        // submessage.ts get_message_events: every one must be JSON; the first says what the
        // widget is, and the others must each be an object with a "type".
        val events = (sorted.map { it.senderId to it.content } + pending.map { selfUserId to it.content }).map { (sender, content) ->
            sender to (runCatching { Json.parseToJsonElement(content) }.getOrNull() ?: return null)
        }
        val (widgetSender, widgetData) = events.first()
        val data = widgetData as? JsonObject ?: return null
        val rest = events.drop(1)
        if (rest.any { (_, event) -> (event as? JsonObject)?.get("type").string() == null }) return null
        // do_process_submessages: someone else's widget can't take over a message.
        if (widgetSender != senderId) return null
        val replay = rest.map { (sender, event) -> sender to event as JsonObject }
        return when (data["widget_type"].string()) {
            "poll" -> poll(data["extra_data"] ?: return null, senderId, selfUserId, replay)
            "todo" -> todo(data["extra_data"] ?: return null, senderId, selfUserId, replay)
            "zform" -> choices(data["extra_data"] ?: return null)
            else -> null // not a widget, like the removed "tictactoe"
        }
    }

    /**
     * Those of [local] that [submessages] don't have yet. Each of your submessages there that's
     * newer than when one was sent, with the same content, accounts for one.
     */
    fun notYetIn(submessages: List<Submessage>, local: List<LocalSubmessage>, selfUserId: Int): List<LocalSubmessage> {
        if (local.isEmpty()) return local
        val used = HashSet<Long>()
        return local.filter { pending ->
            val echo = submessages.firstOrNull {
                it.senderId == selfUserId && it.id > pending.after && it.id !in used && it.content == pending.content
            }
            if (echo != null) used += echo.id
            echo == null
        }
    }

    /**
     * Whether a poll's question or options changed after it was sent, which the web app marks
     * as edited (submessage.ts is_widget_edited). Votes don't count.
     */
    fun isPollEdited(submessages: List<Submessage>): Boolean {
        if (submessages.isEmpty()) return false
        val sorted = submessages.sortedBy { it.id }
        val first = sorted.first().json() as? JsonObject ?: return false
        if (first["widget_type"].string() != "poll") return false
        return sorted.drop(1).any { (it.json() as? JsonObject)?.get("type").string() in setOf("question", "new_option") }
    }

    private fun Submessage.json() = runCatching { Json.parseToJsonElement(content) }.getOrNull()

    // region Polls, as poll_data.ts

    /** Any one person adds at most this many options or tasks. */
    private const val MAX_IDX = 1000

    private class Option(val text: String, val votes: LinkedHashSet<Int> = LinkedHashSet())

    private fun poll(extra: JsonElement, owner: Int, me: Int, events: List<Pair<Int, JsonObject>>): Poll? {
        // poll_widget_extra_data_schema: an object with an optional question and options.
        val extraData = extra as? JsonObject ?: return null
        val question = extraData.optional("question") { it.string() } ?: return null
        val cannedOptions = extraData.optional("options") { (it as? JsonArray)?.map { option -> option.string() ?: return null } }
            ?: return null
        var currentQuestion = question.value.orEmpty()
        val options = LinkedHashMap<String, Option>()
        var myIdx = 1L

        fun newOption(sender: String, isMe: Boolean, idx: Double, text: String) {
            // The /poll command doesn't keep people from writing an option twice.
            if (options.values.any { it.text == text }) return
            if (idx < 0 || idx > MAX_IDX) return
            options["$sender,${jsNumber(idx)}"] = Option(text)
            if (isMe && idx == Math.floor(idx) && myIdx <= idx) myIdx = idx.toLong() + 1
        }

        cannedOptions.value.orEmpty().forEachIndexed { index, text -> newOption("canned", false, index.toDouble(), text) }
        for ((sender, event) in events) {
            // The web app parses each event strictly; one it can't stops the rest from counting.
            when (event["type"].string()) {
                "new_option" -> {
                    val idx = event["idx"].number() ?: break
                    val text = event["option"].string() ?: break
                    newOption(sender.toString(), sender == me, idx, text)
                }

                "question" -> {
                    val text = event["question"].string() ?: break
                    // Only the poll's author may change its question.
                    if (sender == owner) currentQuestion = text
                }

                "vote" -> {
                    val key = event["key"].string() ?: break
                    val vote = event["vote"].number() ?: break
                    val option = options[key] ?: continue
                    when (vote) {
                        1.0 -> option.votes += sender
                        -1.0 -> option.votes -= sender
                    }
                }

                else -> Unit // unknown, skipped
            }
        }
        return Poll(
            question = currentQuestion,
            options = options.map { (key, option) -> PollOption(key, option.text, option.votes.toList(), me in option.votes) },
            isYours = owner == me,
            nextIdx = myIdx,
        )
    }

    // endregion

    // region To-do lists, as todo_data.ts

    private class TaskState(val idx: Long, val name: String, val description: String, var isDone: Boolean)

    private fun todo(extra: JsonElement, owner: Int, me: Int, events: List<Pair<Int, JsonObject>>): TodoList? {
        // todo_widget_extra_data_schema: null, or an object with an optional title and tasks.
        val extraData = when (extra) {
            JsonNull -> JsonObject(emptyMap())
            is JsonObject -> extra
            else -> return null
        }
        val title = extraData.optional("task_list_title") { it.string() } ?: return null
        val cannedTasks = extraData.optional("tasks") { tasks ->
            (tasks as? JsonArray)?.map { task ->
                val obj = task as? JsonObject ?: return null
                (obj["task"].string() ?: return null) to (obj["desc"].string() ?: return null)
            }
        } ?: return null

        var currentTitle: String? = title.value?.takeIf { it.isNotEmpty() }
        val tasks = LinkedHashMap<String, TaskState>()
        var myIdx = 1L

        fun newTask(sender: String, isMe: Boolean, idx: Long, name: String, description: String, isDone: Boolean) {
            if (tasks.values.none { it.name == name }) tasks["$idx,$sender"] = TaskState(idx, name, description, isDone)
            // I may have added a task from another device.
            if (isMe && myIdx <= idx) myIdx = idx + 1
        }

        cannedTasks.value.orEmpty().forEachIndexed { index, (name, description) ->
            newTask("canned", false, index.toLong(), name, description, false)
        }
        for ((sender, event) in events) {
            // Here an event the web app can't parse is skipped, and the rest still count.
            when (event["type"].string()) {
                "new_task_list_title" -> {
                    val text = event["title"].string() ?: continue
                    // Only the list's author may change its title.
                    if (sender == owner) currentTitle = text
                }

                "new_task" -> {
                    val idx = event["key"].number()?.takeIf { it == Math.floor(it) && it >= 0 && it <= MAX_IDX } ?: continue
                    val name = event["task"].string() ?: continue
                    val description = event["desc"].string() ?: continue
                    val isDone = (event["completed"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: continue
                    newTask(sender.toString(), sender == me, idx.toLong(), name, description, isDone)
                }

                "strike" -> {
                    val key = event["key"].string() ?: continue
                    // Anyone may check or uncheck a task.
                    tasks[key]?.let { it.isDone = !it.isDone }
                }

                else -> Unit // anything else is skipped
            }
        }
        return TodoList(
            title = currentTitle,
            tasks = tasks.map { (key, task) -> Task(key, task.name, task.description, task.isDone) },
            isYours = owner == me,
            lastIdx = myIdx,
        )
    }

    // endregion

    // region Bots' buttons, as zform.ts

    private fun choices(extra: JsonElement): ChoiceForm? {
        // zform_widget_extra_data_schema; null shows an empty widget.
        if (extra == JsonNull) return ChoiceForm.EMPTY
        val form = extra as? JsonObject ?: return null
        if (form["type"].string() != "choices") return null
        val heading = form["heading"].string() ?: return null
        val choices = (form["choices"] as? JsonArray)?.map { element ->
            val choice = element as? JsonObject ?: return null
            choice["type"].string() ?: return null
            Choice(
                shortName = choice["short_name"].string() ?: return null,
                longName = choice["long_name"].string() ?: return null,
                reply = choice["reply"].string() ?: return null,
            )
        } ?: return null
        // A zform has no events: the web app ignores any.
        return ChoiceForm(heading, choices)
    }

    // endregion

    /** A field that may be left out, but must have the right type when it's there. Null if it hasn't. */
    private class Field<T>(val value: T?)

    private inline fun <T> JsonObject.optional(name: String, parse: (JsonElement) -> T?): Field<T>? {
        val element = this[name] ?: return Field(null)
        return Field(parse(element) ?: return null)
    }

    private fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun JsonElement?.number(): Double? = (this as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull

    /** As JavaScript writes a number in a string: 2, not 2.0. */
    private fun jsNumber(value: Double): String =
        if (value == Math.floor(value) && Math.abs(value) < 1e15) value.toLong().toString() else value.toString()
}
