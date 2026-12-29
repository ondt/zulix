package dev.ondt.zulix.core

import dev.ondt.zulix.core.api.Credentials
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.api.zulipHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import io.ktor.http.parseUrlEncodedParameters
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** Just enough of a Zulip server for session tests: user 5 is you, 8 is Aaron, channel 7 is "design". */
class FakeServer(
    dispatcher: CoroutineDispatcher,
    timeSource: TimeSource = TimeSource.Monotonic,
    val credentials: Credentials = Credentials("https://chat.example.com", "me@example.com", "key"),
) {
    /** Where the server's own work runs, such as sending an answer slowly. */
    private val serverScope = CoroutineScope(dispatcher)

    val requests = mutableListOf<Pair<String, Map<String, String>>>()

    /** The Authorization header of each of the [requests]. */
    val logins = mutableListOf<String?>()
    val history = mutableListOf<String>()
    val failures = ArrayDeque<Pair<String, HttpResponseSpec>>()
    var queueNumber = 0
    var featureLevel = 517

    /** An event queue, kept like the server keeps it: until deleted or [dropQueue]. */
    class Queue(val id: String) {
        val events = ArrayList<Pair<Long, String>>()
        var nextId = 0L
        val wake = Channel<Unit>(Channel.CONFLATED)

        fun add(event: String) {
            events += nextId to event.replaceFirst("{", """{"id":$nextId,""")
            nextId++
            wake.trySend(Unit)
        }
    }

    val queues = LinkedHashMap<String, Queue>()

    /** Runs once the next queue is made, before the answer. */
    var onRegister: () -> Unit = {}

    /** Events pushed while there's no queue, for the next one. */
    private val backlog = mutableListOf<String>()

    /** As the server's garbage collection does after the queue's timeout. */
    fun dropQueue(id: String) = queues.remove(id)

    /** Entries of the answer to GET realm/presence. */
    var presences = ""

    /** More fields for the answer to POST register. Later ones win. */
    var moreState = ""
    var serverSeconds: () -> Long = { 0 }
    var unread = """{"pms":[],"streams":[],"huddles":[],"mentions":[]}"""

    class HttpResponseSpec(val status: Int, val body: String)

    /** While set, every request fails as when the server can't be reached. */
    var unreachable = false

    /** Requests to these paths fail, once each, as on a connection that was dropped. */
    val drops = ArrayDeque<String>()

    /** While set, answers to edits of messages wait for it. */
    var holdEdits: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    /** Runs before each answer to GET events, for example to keep it waiting. */
    var onEvents: suspend () -> Unit = {}

    val api = ZulipApi(
        zulipHttpClient(
            MockEngine.create {
                this.dispatcher = dispatcher
                addHandler { handle(it) }
            },
            "test",
        ),
        credentials,
        timeSource,
    )

    /**
     * How the next answers to POST register come, one each, when a test watches them arrive:
     * after [think], [padding] more bytes than usual in [chunks], one each [every], with a
     * Content-Length if [statesLength]. With [dropsAfter], the connection drops after that many chunks.
     */
    class SlowAnswer(
        val think: Duration = Duration.ZERO,
        val chunks: Int = 10,
        val every: Duration = 50.milliseconds,
        val padding: Int = 200_000,
        val statesLength: Boolean = true,
        val dropsAfter: Int? = null,
    )

    val slowRegisters = ArrayDeque<SlowAnswer>()

    /** Sends [event] to every queue, as the server does. */
    fun push(event: String) {
        if (queues.isEmpty()) backlog += event else queues.values.forEach { it.add(event) }
    }

    fun topicMessage(id: Long, topic: String = "lunch", flags: String = "", sender: Int = 8, text: String = "m$id") = """{"id":$id,"type":"stream","stream_id":7,"subject":"$topic","display_recipient":"design","sender_id":$sender,
           "sender_full_name":"Aaron","avatar_url":null,"content":"<p>$text</p>","timestamp":${1_700_000_000 + id},"flags":[$flags]}"""

    fun newMessage(id: Long, topic: String = "lunch", localId: String? = null, flags: String = "") = push(
        """{"type":"message","message":${topicMessage(id, topic)},"flags":[$flags]${localId?.let { ""","local_message_id":"$it"""" }.orEmpty()}}""",
    )

    fun directMessage(id: Long, from: Int = 8, text: String = "m$id") = """{"id":$id,"type":"private","display_recipient":[{"id":5},{"id":$from}],"sender_id":$from,"sender_full_name":"Aaron",
           "content":"<p>$text</p>","timestamp":${1_700_000_000 + id},"flags":["read"]}"""

    /**
     * Every message, by ID, when a test needs the server to page through them by anchor.
     * Otherwise any fetch of all messages gets [history] whole.
     */
    val all = java.util.TreeMap<Long, String>()

    /** While set, fetches of all messages wait for it. */
    var holdHistory: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    /** A message in channel 7 sent at [timestamp], for [all]. */
    fun sentAt(id: Long, timestamp: Long, topic: String = "lunch", sender: Int = 8, reactions: String = "") = """{"id":$id,"type":"stream","stream_id":7,"subject":"$topic","display_recipient":"design","sender_id":$sender,
           "sender_full_name":"Aaron","content":"<p>m$id</p>","timestamp":$timestamp,"flags":[],"reactions":[$reactions]}"""

    /**
     * The answer to the list of topics of a channel, newest first, by channel. Without one, it's
     * made from the messages the server has.
     */
    val topics = mutableMapOf<Int, List<Pair<String, Long>>>()

    /** Answers to fetching a feed, by a word of its narrow like "mentioned" or "reaction". Others get [history]. */
    val feeds = mutableMapOf<String, List<String>>()

    /** Whether answers from [feeds] say they reached the oldest message. */
    var feedsReachOldest = true

    /** While set, fetches of a feed wait for it. */
    var holdFeeds: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    var feedsInFlight = 0
    var mostFeedsInFlight = 0

    /**
     * Messages of topic lunch, when a test needs the server to page through a feed by anchor.
     * Otherwise a fetch of a feed gets [feeds] or [history] whole.
     */
    val pages = java.util.TreeMap<Long, String>()

    /** While set, fetches of [pages] at an ID wait for it. */
    var holdPages: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    /** How many requests wait for news now. */
    var listening = 0

    /** While set, sending a message waits for it. */
    var holdSends: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    /** Uploads don't finish until this completes. */
    var holdUploads: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    /** While set, fetches by ID wait for it. */
    var holdIds: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    /** What can be fetched by ID or from a direct conversation, beyond [history]. */
    val direct = mutableMapOf<Long, String>()

    /**
     * Channel messages you never received, sent while you weren't in the channel: as the
     * server does, it gives them only to a fetch whose narrow names their channel.
     */
    val unreceived = mutableMapOf<Long, String>()

    private fun channelOf(narrow: String?) = narrow?.let { Regex("\"operator\":\"channel\",\"operand\":(\\d+)").find(it)?.groupValues?.get(1) }
    private fun topicOf(narrow: String?) = narrow?.let { Regex("\"operator\":\"topic\",\"operand\":\"([^\"]*)\"").find(it)?.groupValues?.get(1) }

    /** What the server takes "newest" for: LARGER_THAN_MAX_MESSAGE_ID in narrow.py. */
    private val newestAnchor = 10_000_000_000_000_000L

    /**
     * The answer about [messages] by anchor. As post_process_limited_query in the server's narrow.py, it promises nothing about
     * what's after an anchor if that wasn't asked for. The server also gives the anchor's own message in addition to those before
     * it, and says that more may be there after a page that's just full.
     */
    private fun page(messages: java.util.TreeMap<Long, String>, params: Map<String, String>): String {
        val anchor = params.getValue("anchor").toLongOrNull()?.takeIf { it < newestAnchor } ?: newestAnchor
        val wantedAfter = params.getValue("num_after").toInt()
        val older = messages.headMap(anchor, params["include_anchor"] != "false").values.toList()
        val newer = messages.tailMap(anchor, false).values.toList()
        val before = older.takeLast(params.getValue("num_before").toInt())
        val after = newer.take(wantedAfter)
        val foundNewest = anchor == newestAnchor || (wantedAfter > 0 && after.size == newer.size)
        return """{"messages":[${(before + after).joinToString()}],"anchor":$anchor,
            "found_oldest":${before.size == older.size},"found_newest":$foundNewest}"""
    }

    internal suspend fun MockRequestHandleScope.handle(request: HttpRequestData): HttpResponseData {
        val path = "${request.method.value} ${request.url.encodedPath.removePrefix("/api/v1/")}"
        val params = request.url.parameters.entries().associate { it.key to it.value.first() } +
            String(request.body.toByteArray()).parseUrlEncodedParameters().entries().associate { it.key to it.value.first() }
        requests += path to params
        logins += request.headers[HttpHeaders.Authorization]
        if (unreachable || drops.remove(path)) throw java.io.IOException("Connection reset")
        if (path.startsWith("PATCH messages/")) holdEdits?.await()
        failures.firstOrNull { it.first == path }?.let { failure ->
            failures.remove(failure)
            return json(failure.second.body, HttpStatusCode.fromValue(failure.second.status))
        }
        return when (path) {
            "POST register" -> {
                val queue = Queue("q${++queueNumber}")
                queues[queue.id] = queue
                backlog.forEach(queue::add)
                backlog.clear()
                onRegister()
                val timeout = if (featureLevel < 481) {
                    ""
                } else {
                    ""","idle_queue_timeout_secs":${params["idle_queue_timeout"]?.toInt()?.coerceAtMost(7 * 24 * 3600) ?: 600}"""
                }
                val slow = slowRegisters.removeFirstOrNull()
                val padding = slow?.let { """"padding":"${"x".repeat(it.padding)}",""" }.orEmpty()
                val body = """{$padding"queue_id":"${queue.id}","last_event_id":-1,"zulip_feature_level":$featureLevel$timeout,
                "user_id":5,"realm_name":"Example","realm_users":[{"user_id":5,"full_name":"Me"},{"user_id":8,"full_name":"Aaron"}],
                "subscriptions":[{"stream_id":7,"name":"design","color":"#76ce90","folder_id":null}],"unread_msgs":$unread,
                "user_settings":{"color_scheme":2,"twenty_four_hour_time":null,"emojiset":"twitter","emojiset_choices":[
                {"key":"google","text":"Google"},{"key":"twitter","text":"Twitter"},{"key":"text","text":"Plain text"}]},"something_new":{},
                "server_emoji_data_url":"/static/emoji.json","realm_emoji":{
                "3":{"id":"3","name":"party","source_url":"/user_avatars/2/emoji/images/3.gif","still_url":"/x.png","deactivated":false,"author_id":5},
                "4":{"id":"4","name":"old","source_url":"/user_avatars/2/emoji/images/4.png","still_url":null,"deactivated":true,"author_id":5}}$moreState}"""
                if (slow == null) json(body) else slowly(body.toByteArray(), slow)
            }

            "GET server_settings" -> json(
                """{"zulip_version":"13.5","zulip_feature_level":$featureLevel,"realm_url":"https://chat.example.com"}""",
            )

            "GET events" -> {
                onEvents()
                val queue = queues[params["queue_id"]] ?: return badQueue()
                val last = params.getValue("last_event_id").toLong()
                queue.events.removeAll { it.first <= last }
                if (params["dont_block"] != "true") {
                    listening++
                    try {
                        while (queue.events.isEmpty()) queue.wake.receive()
                    } finally {
                        listening--
                    }
                }
                json("""{"events":[${queue.events.joinToString { it.second }}]}""")
            }

            "DELETE events" -> if (queues.remove(params["queue_id"]) == null) badQueue() else json("{}")

            "GET messages" if "message_ids" in params -> {
                check(params.keys.none { it == "anchor" || it.startsWith("num_") }) { "The server refuses this" }
                holdIds?.await()
                val ids = params.getValue("message_ids").trim('[', ']').split(',').map { it.toLong() }
                val channel = channelOf(params["narrow"])
                val narrow = params["narrow"].orEmpty()
                val found = ids.sorted().mapNotNull { direct[it] ?: unreceived[it]?.takeIf { channel != null } }
                    .filter { channel == null || "\"stream_id\":$channel," in it }
                    .filter { "\"reaction\"" !in narrow || ("\"sender_id\":5," in it && "\"reactions\":[{" in it) }
                    .filter { "\"starred\"" !in narrow || "\"starred\"" in it }
                json("""{"messages":[${found.joinToString()}]}""")
            }

            // The newest message of a topic.
            "GET messages" if topicOf(params["narrow"]) != null && params["anchor"] == "newest" && params["num_before"] == "1" -> {
                val channel = channelOf(params["narrow"])
                val topic = topicOf(params["narrow"])!!
                val newest = (direct + unreceived + all).entries
                    .filter { "\"stream_id\":$channel," in it.value && "\"subject\":\"${topic.lowercase()}\"" in it.value.lowercase() }
                    .maxByOrNull { it.key }?.value
                json("""{"messages":[${newest.orEmpty()}],"found_oldest":true,"found_newest":true}""")
            }

            // Those of a channel that reached you.
            "GET messages" if "\"operand\":\"dm\",\"negated\":true" in params["narrow"].orEmpty() -> {
                val channel = channelOf(params["narrow"])
                json(page(java.util.TreeMap(all.filterValues { "\"stream_id\":$channel," in it && "\"historical\"" !in it }), params))
            }

            "GET messages" if "\"dm\"" in params["narrow"].orEmpty() && "message_ids" !in params && direct.isNotEmpty() -> {
                val other = Regex("\\d+").findAll(params.getValue("narrow")).map { it.value }.first { it != "5" }
                val newest = direct.entries.filter { "\"sender_id\":$other," in it.value }.maxByOrNull { it.key }?.value
                json("""{"messages":[${newest.orEmpty()}],"found_oldest":true,"found_newest":true}""")
            }

            "GET messages" if "narrow" !in params && all.isNotEmpty() -> {
                holdHistory?.await()
                json(page(all, params))
            }

            "GET messages" if "narrow" !in params -> {
                holdHistory?.await()
                val newest = params["anchor"] == "newest" || params["num_after"] != "0"
                json("""{"messages":[${history.joinToString()}],"found_oldest":true,"found_newest":$newest}""")
            }

            "GET messages" if pages.isNotEmpty() && "narrow" in params -> {
                feedsInFlight++
                mostFeedsInFlight = maxOf(mostFeedsInFlight, feedsInFlight)
                try {
                    if (params["anchor"]?.toLongOrNull() != null) holdPages?.await()
                } finally {
                    feedsInFlight--
                }
                json(page(pages, params))
            }

            "GET messages" -> {
                val narrow = params["narrow"].orEmpty()
                feedsInFlight++
                mostFeedsInFlight = maxOf(mostFeedsInFlight, feedsInFlight)
                try {
                    holdFeeds?.await()
                } finally {
                    feedsInFlight--
                }
                val messages = feeds.entries.firstOrNull { "\"${it.key}\"" in narrow }?.value ?: history
                // As the server: nothing after the anchor asked for, nothing promised about it.
                val newest = params["anchor"] == "newest" || params["num_after"] != "0"
                json("""{"messages":[${messages.joinToString()}],"found_oldest":$feedsReachOldest,"found_newest":$newest}""")
            }

            "GET users/me/7/topics", "GET users/me/9/topics" -> {
                val channel = path.split('/')[2]
                val listed = topics[channel.toInt()] ?: (history + all.values + pages.values + unreceived.values + direct.values)
                    .filter { "\"stream_id\":$channel," in it }
                    .groupBy { Regex("\"subject\":\"([^\"]*)\"").find(it)!!.groupValues[1] }
                    .mapValues { (_, messages) -> messages.maxOf { Regex("\"id\":(\\d+)").find(it)!!.groupValues[1].toLong() } }
                    .entries.sortedByDescending { it.value }.map { it.key to it.value }
                json("""{"topics":[${listed.joinToString { """{"name":"${it.first}","max_id":${it.second}}""" }}]}""")
            }

            "GET /static/emoji.json" -> json(
                """{"code_to_names":{"1f44d":["+1","thumbs_up_sign"],"1f493":["heartbeat"],
                "1f49a":["green_heart"],"2764":["heart","love"]}}""",
            )

            "POST users/me/presence" -> json("""{"presences":{},"server_timestamp":${serverSeconds()}.5,"presence_last_update_id":7}""")

            "GET realm/presence" -> json("""{"presences":{$presences},"server_timestamp":${serverSeconds()}.5}""")

            "POST messages" -> {
                holdSends?.await()
                json("""{"id":500}""")
            }

            "POST tus/" -> respond("", HttpStatusCode.Created, headersOf(HttpHeaders.Location, "${credentials.realmUrl}/api/v1/tus/2/ab/plan.txt+1"))

            "PATCH tus/2/ab/plan.txt+1" -> {
                holdUploads?.await()
                json("""{"url":"/user_uploads/2/ab/plan.txt","filename":"plan.txt"}""")
            }

            "POST messages/flags/narrow" -> json(
                """{"processed_count":1,"updated_count":1,"first_processed_id":1,"last_processed_id":3,"found_oldest":true,"found_newest":true}""",
            )

            "POST messages/flags", "PATCH settings", "POST user_topics", "POST messages/10/reactions", "DELETE messages/10/reactions",
            "POST submessage",
            -> json("{}")

            else -> respondError(HttpStatusCode.NotFound)
        }
    }

    private suspend fun MockRequestHandleScope.slowly(bytes: ByteArray, slow: SlowAnswer): HttpResponseData {
        delay(slow.think)
        val channel = ByteChannel()
        serverScope.launch {
            for (i in 0 until slow.chunks) {
                if (i == slow.dropsAfter) return@launch channel.cancel(java.io.IOException("Connection reset"))
                channel.writeFully(bytes, bytes.size * i / slow.chunks, bytes.size * (i + 1) / slow.chunks)
                channel.flush()
                delay(slow.every)
            }
            channel.flushAndClose()
        }
        val headers = if (slow.statesLength) {
            headersOf(HttpHeaders.ContentType to listOf("application/json"), HttpHeaders.ContentLength to listOf("${bytes.size}"))
        } else {
            headersOf(HttpHeaders.ContentType, "application/json")
        }
        return respond(channel, HttpStatusCode.OK, headers)
    }

    private fun MockRequestHandleScope.badQueue() = json("""{"result":"error","msg":"Bad event queue ID","code":"BAD_EVENT_QUEUE_ID"}""", HttpStatusCode.BadRequest)

    private fun MockRequestHandleScope.json(body: String, status: HttpStatusCode = HttpStatusCode.OK) = respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
}

/** The app's one HTTP client, with these [servers] on the internet and no others. */
fun clientFor(dispatcher: CoroutineDispatcher, vararg servers: FakeServer): HttpClient = zulipHttpClient(
    MockEngine.create {
        this.dispatcher = dispatcher
        addHandler { request ->
            val server = servers.find { Url(it.credentials.realmUrl).host == request.url.host } ?: error("No server at ${request.url.host}")
            with(server) { handle(request) }
        }
    },
    "test",
)
