package dev.ondt.zulix.core

import dev.ondt.zulix.core.api.Credentials
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.api.zulipHttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.http.parseUrlEncodedParameters
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.Channel

/** Just enough of a Zulip server for session tests: user 5 is you, 8 is Aaron, channel 7 is "design". */
class FakeServer(dispatcher: CoroutineDispatcher) {
    val requests = mutableListOf<Pair<String, Map<String, String>>>()
    val history = mutableListOf<String>()
    val failures = ArrayDeque<Pair<String, HttpResponseSpec>>()
    private val events = Channel<String>(Channel.UNLIMITED)
    private var nextEventId = 0L
    var queueNumber = 0
    /** Entries of the answer to GET realm/presence. */
    var presences = ""
    /** More fields for the answer to POST register. Later ones win. */
    var moreState = ""
    var serverSeconds: () -> Long = { 0 }
    var unread = """{"pms":[],"streams":[],"huddles":[],"mentions":[]}"""

    class HttpResponseSpec(val status: Int, val body: String)

    val api = ZulipApi(
        zulipHttpClient(MockEngine.create { this.dispatcher = dispatcher; addHandler { handle(it) } }, "test"),
        Credentials("https://chat.example.com", "me@example.com", "key"))

    fun push(event: String) = events.trySend(event.replaceFirst("{", """{"id":${nextEventId++},"""))

    fun topicMessage(id: Long, topic: String = "lunch", flags: String = "", sender: Int = 8, text: String = "m$id") =
        """{"id":$id,"type":"stream","stream_id":7,"subject":"$topic","display_recipient":"design","sender_id":$sender,
           "sender_full_name":"Aaron","avatar_url":null,"content":"<p>$text</p>","timestamp":${1_700_000_000 + id},"flags":[$flags]}"""

    fun newMessage(id: Long, topic: String = "lunch", localId: String? = null, flags: String = "") =
        push("""{"type":"message","message":${topicMessage(id, topic)},"flags":[$flags]${localId?.let { ""","local_message_id":"$it"""" }.orEmpty()}}""")

    fun directMessage(id: Long, from: Int = 8, text: String = "m$id") =
        """{"id":$id,"type":"private","display_recipient":[{"id":5},{"id":$from}],"sender_id":$from,"sender_full_name":"Aaron",
           "content":"<p>$text</p>","timestamp":${1_700_000_000 + id},"flags":["read"]}"""

    /**
     * Every message, by ID, when a test needs the server to page through them by anchor.
     * Otherwise any fetch of all messages gets [history] whole.
     */
    val all = java.util.TreeMap<Long, String>()

    /** While set, fetches of all messages wait for it. */
    var holdHistory: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    /** A message in channel 7 sent at [timestamp], for [all]. */
    fun sentAt(id: Long, timestamp: Long, topic: String = "lunch", sender: Int = 8, reactions: String = "") =
        """{"id":$id,"type":"stream","stream_id":7,"subject":"$topic","display_recipient":"design","sender_id":$sender,
           "sender_full_name":"Aaron","content":"<p>m$id</p>","timestamp":$timestamp,"flags":[],"reactions":[$reactions]}"""

    /** What can be fetched by ID or from a direct conversation, beyond [history]. */
    val direct = mutableMapOf<Long, String>()

    private suspend fun MockRequestHandleScope.handle(request: HttpRequestData): HttpResponseData {
        val path = "${request.method.value} ${request.url.encodedPath.removePrefix("/api/v1/")}"
        val params = request.url.parameters.entries().associate { it.key to it.value.first() } +
            String(request.body.toByteArray()).parseUrlEncodedParameters().entries().associate { it.key to it.value.first() }
        requests += path to params
        failures.firstOrNull { it.first == path }?.let { failure ->
            failures.remove(failure)
            return json(failure.second.body, HttpStatusCode.fromValue(failure.second.status))
        }
        return when (path) {
            "POST register" -> json("""{"queue_id":"q${++queueNumber}","last_event_id":-1,"zulip_feature_level":517,
                "user_id":5,"realm_name":"Example","realm_users":[{"user_id":5,"full_name":"Me"},{"user_id":8,"full_name":"Aaron"}],
                "subscriptions":[{"stream_id":7,"name":"design","color":"#76ce90","folder_id":null}],"unread_msgs":$unread,
                "user_settings":{"color_scheme":2,"twenty_four_hour_time":null,"emojiset":"twitter","emojiset_choices":[
                {"key":"google","text":"Google"},{"key":"twitter","text":"Twitter"},{"key":"text","text":"Plain text"}]},"something_new":{},
                "server_emoji_data_url":"/static/emoji.json","realm_emoji":{
                "3":{"id":"3","name":"party","source_url":"/user_avatars/2/emoji/images/3.gif","still_url":"/x.png","deactivated":false,"author_id":5},
                "4":{"id":"4","name":"old","source_url":"/user_avatars/2/emoji/images/4.png","still_url":null,"deactivated":true,"author_id":5}}$moreState}""")
            "GET events" -> {
                val batch = mutableListOf<String>()
                if (params["dont_block"] != "true") batch += events.receive()
                while (true) batch += events.tryReceive().getOrNull() ?: break
                json("""{"events":[${batch.joinToString()}]}""")
            }
            "GET messages" if "message_ids" in params -> {
                check(params.keys.none { it == "anchor" || it.startsWith("num_") }) { "The server refuses this" }
                val ids = params.getValue("message_ids").trim('[', ']').split(',').map { it.toLong() }
                json("""{"messages":[${ids.sorted().mapNotNull(direct::get).joinToString()}]}""")
            }
            "GET messages" if "\"dm\"" in params["narrow"].orEmpty() && "message_ids" !in params && direct.isNotEmpty() -> {
                val other = Regex("\\d+").findAll(params.getValue("narrow")).map { it.value }.first { it != "5" }
                val newest = direct.entries.filter { "\"sender_id\":$other," in it.value }.maxByOrNull { it.key }?.value
                json("""{"messages":[${newest.orEmpty()}],"found_oldest":true,"found_newest":true}""")
            }
            "GET messages" if "narrow" !in params && all.isNotEmpty() -> {
                holdHistory?.await()
                val anchor = params.getValue("anchor").let { if (it == "newest") Long.MAX_VALUE else it.toLong() }
                val include = params["include_anchor"] != "false"
                val older = all.headMap(anchor, include).values.toList()
                val newer = all.tailMap(anchor, false).values.toList()
                val before = older.takeLast(params.getValue("num_before").toInt())
                val after = newer.take(params.getValue("num_after").toInt())
                json("""{"messages":[${(before + after).joinToString()}],"found_oldest":${before.size == older.size},
                    "found_newest":${after.size == newer.size}}""")
            }
            "GET messages" if "narrow" !in params -> {
                holdHistory?.await()
                json("""{"messages":[${history.joinToString()}],"found_oldest":true,"found_newest":true}""")
            }
            "GET messages" -> json("""{"messages":[${history.joinToString()}],"found_oldest":true,"found_newest":true}""")
            "GET /static/emoji.json" -> json("""{"code_to_names":{"1f44d":["+1","thumbs_up_sign"],"1f493":["heartbeat"],
                "1f49a":["green_heart"],"2764":["heart","love"]}}""")
            "GET realm/presence" -> json("""{"presences":{$presences},"server_timestamp":${serverSeconds()}.5}""")
            "POST messages" -> json("""{"id":500}""")
            "POST messages/flags", "PATCH settings", "POST users/me/presence", "POST messages/10/reactions", "DELETE messages/10/reactions" -> json("{}")
            else -> respondError(HttpStatusCode.NotFound)
        }
    }

    private fun MockRequestHandleScope.json(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
        respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
}
