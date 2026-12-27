package dev.ondt.zulix

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import java.time.Instant
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** A small real HTTP server that behaves like Zulip, with a made-up organization in it. */
class DemoServer : AutoCloseable {
    private val http = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = handle(request)

            /** The server waits for requests still being answered, so let the open event polls go. */
            override fun close() {
                events.add(CLOSED)
            }
        }
        start()
    }
    private val events = LinkedBlockingQueue<String>()
    private val eventIds = AtomicLong()
    private val messageIds = AtomicLong(1000)
    private val now = Instant.now().epochSecond

    val url = "http://localhost:${http.port}"
    val requests = CopyOnWriteArrayList<Pair<String, Map<String, String>>>()
    val imageAuthorizations = CopyOnWriteArrayList<String?>()
    private val messages = CopyOnWriteArrayList<Demo>()

    @Volatile var sendFails = false

    @Volatile var reactionsFail = false

    @Volatile var emojiListFails = false

    /** Reactions by message ID, each as the server's JSON. */
    private val reactions = ConcurrentHashMap<Long, List<String>>()
    var colorScheme = 3

    class Demo(
        val id: Long,
        val sender: Int,
        val channel: Int?,
        val topic: String,
        val people: List<Int>,
        val html: String,
        val time: Long,
        val isUnread: Boolean,
        val isMention: Boolean,
    )

    private val users = listOf(5 to "Matyáš Dobrovský", 8 to "Aaron Novák", 9 to "Cordelia Lear", 10 to "Žofie Malá", 11 to "Deploy Bot", 12 to "Iago Verona")
    private val channels = listOf(
        Triple(1, "design", "#76ce90"),
        Triple(2, "engineering", "#4f8de4"),
        Triple(3, "general", "#f4ae55"),
        Triple(4, "deploys", "#c2c2c2"),
        Triple(5, "founders", "#bd86e5"),
    )

    fun post(
        sender: Int,
        channel: Int?,
        topic: String,
        html: String,
        minutesAgo: Long,
        isUnread: Boolean = false,
        isMention: Boolean = false,
        people: List<Int> = emptyList(),
    ) = Demo(messageIds.incrementAndGet(), sender, channel, topic, people, html, now - minutesAgo * 60, isUnread, isMention)
        .also { messages += it }

    /** Delivers a message the way the server would: as an event on the open connection. */
    fun deliver(demo: Demo, localId: String? = null) = event(
        """{"type":"message","message":${demo.json()},"flags":${demo.flags()}${localId?.let { ""","local_message_id":"$it"""" }.orEmpty()}}""",
    )

    fun react(messageId: Long, userId: Int, name: String, code: String, type: String = "unicode_emoji") {
        reactions.merge(messageId, listOf(reaction(userId, name, code, type)), List<String>::plus)
    }

    private fun reaction(userId: Int, name: String, code: String, type: String) = """{"emoji_name":"$name","emoji_code":"$code","reaction_type":"$type","user_id":$userId}"""

    fun idOf(text: String) = messages.first { text in it.html }.id

    fun event(json: String) = events.add(json.replaceFirst("{", """{"id":${eventIds.getAndIncrement()},"""))

    fun fill() {
        post(9, 1, "a topic with a name long enough to be cut off", "<p>Hello!</p>", 1510)
        post(9, 1, "icon refresh", "<p>The new set is ready for review. I redrew everything on a 16&nbsp;px grid.</p>", 1500)
        post(8, 1, "icon refresh", "<p>Much better at small sizes. The bell still looks heavy to me.</p>", 1490)
        post(9, 2, "flaky CI", "<p>Is anyone looking at the timeout in the upload tests?</p>", 300)
        post(
            8,
            2,
            "flaky CI",
            """<p>Found it. We never waited for the worker:</p>
<div class="codehilite" data-code-language="Python"><pre><span></span><code><span class="k">async</span> <span class="k">def</span> <span class="nf">upload</span><span class="p">(</span><span class="n">path</span><span class="p">:</span> <span class="nb">str</span><span class="p">)</span> <span class="o">-&gt;</span> <span class="kc">None</span><span class="p">:</span>
    <span class="c1"># returned before the worker had finished</span>
    <span class="k">await</span> <span class="n">worker</span><span class="o">.</span><span class="n">done</span><span class="p">()</span>
</code></pre></div>""",
            290,
        )
        post(8, 2, "flaky CI", """<p>Same root cause as <a class="stream-topic" data-stream-id="2" href="/#narrow/channel/2-engineering/topic/uploads">#engineering &gt; uploads</a>.</p>""", 289)
        post(
            5,
            2,
            "flaky CI",
            """<p><span class="user-mention silent" data-user-id="8">Aaron Novák</span> <a href="/#narrow/channel/2-engineering/topic/flaky.20CI/near/1004">said</a>:</p>
<blockquote>
<p>We never waited for the worker</p>
</blockquote>
<p>Good catch! Two things before we merge:</p>
<ol>
<li>a regression test</li>
<li>the same fix in <code>download()</code></li>
</ol>""",
            240,
        )
        post(10, 2, "flaky CI", """<p><span class="user-mention" data-user-id="5">@Matyáš Dobrovský</span> tests are in, can you take a look? <span aria-label="folded hands" class="emoji emoji-1f64f" role="img" title="folded hands">:folded_hands:</span></p>""", 12, isUnread = true, isMention = true)
        post(
            10,
            2,
            "flaky CI",
            """<table>
<thead>
<tr><th>Suite</th><th style="text-align: right;">Before</th><th style="text-align: right;">After</th></tr>
</thead>
<tbody>
<tr><td>uploads</td><td style="text-align: right;">41 s</td><td style="text-align: right;">9 s</td></tr>
<tr><td>downloads</td><td style="text-align: right;">18 s</td><td style="text-align: right;">7 s</td></tr>
</tbody>
</table>""",
            11,
            isUnread = true,
        )
        post(12, 3, "lunch", "<p>Pizza today? <span class=\"emoji emoji-1f355\" title=\"pizza\">:pizza:</span></p>", 60, isUnread = true)
        post(9, 3, "", "<p>The office is closed on 24 December.</p>", 200, isUnread = true)
        post(
            9,
            1,
            "app mockups",
            """<p>First pass at the inbox.</p>
<div class="message_inline_image"><a href="/user_uploads/2/ab/inbox.png" title="inbox.png"><img data-original-dimensions="1200x800" data-original-content-type="image/png" src="/user_uploads/thumbnail/2/ab/inbox.png/840x560.webp"></a></div>""",
            45,
            isUnread = true,
        )
        post(11, 4, "production", "<p>Deployed <code>a41f09c</code> to production.</p>", 30, isUnread = true)
        post(8, null, "", "<p>Are you around for a quick call at <time datetime=\"2026-12-17T14:00:00Z\">2026-12-17T14:00:00Z</time>?</p>", 20, isUnread = true, people = listOf(5, 8))
        post(9, null, "", "<p>Slides are in the shared folder.</p>", 2000, people = listOf(5, 8, 9))
        sortByTime()
    }

    /** Real message IDs grow with time, and the app relies on it. */
    private fun sortByTime() {
        val inOrder = messages.sortedBy { it.time }
        val ids = inOrder.map { it.id }.sorted()
        messages.clear()
        messages += inOrder.zip(ids) { demo, id ->
            Demo(id, demo.sender, demo.channel, demo.topic, demo.people, demo.html, demo.time, demo.isUnread, demo.isMention)
        }
    }

    private fun handle(request: RecordedRequest): MockResponse {
        val path = request.url.encodedPath
        val authorization = request.headers["Authorization"]
        if (path.startsWith("/avatar/") || path.startsWith("/user_uploads/")) {
            if (path.startsWith("/user_uploads/")) imageAuthorizations += authorization
            return reply(picture(path), "image/png")
        }
        if (path == "/static/emoji.json") {
            return if (emojiListFails) {
                reply("{}".toByteArray(), status = 500)
            } else {
                reply(
                    """{"code_to_names":{"1f44d":["+1","thumbs_up"],"1f389":["tada"],
                "1f642":["slight_smile"],"2764":["heart","love"],"1f6e0":["working_on_it"],"1f419":["octopus"],"1f355":["pizza"],
                "1f40c":["snail","slow"],"1f468-200d-1f4bb":["man_technologist"]}}""".toByteArray(),
                )
            }
        }
        val params = parse(request.url.encodedQuery.orEmpty()) + parse(request.body?.utf8().orEmpty())
        val route = "${request.method} ${path.removePrefix("/api/v1/")}"
        requests += route to params
        val isLoggedIn = authorization == "Basic " + Base64.getEncoder().encodeToString("$EMAIL:$API_KEY".toByteArray())
        val body = when {
            route == "GET server_settings" ->
                """{"zulip_version":"13.5","zulip_feature_level":517,"realm_url":"$url","realm_name":"Example Org",
                "realm_icon":"/avatar/org","email_auth_enabled":true,"external_authentication_methods":[
                {"name":"google","display_name":"Google","display_icon":null,"login_url":"/accounts/login/social/google","signup_url":"/x"}]}"""

            !isLoggedIn -> return reply("""{"result":"error","msg":"Invalid API key","code":"UNAUTHORIZED"}""".toByteArray(), status = 401)

            route == "GET users/me" -> """{"user_id":5,"email":"user5@example.com","delivery_email":"$EMAIL"}"""

            route == "POST register" -> snapshot()

            route == "GET realm/presence" -> """{"presences":{},"server_timestamp":${Instant.now().epochSecond}.5}"""

            route == "POST users/me/presence" ->
                """{"presences":{},"server_timestamp":${Instant.now().epochSecond}.5,"presence_last_update_id":1}"""

            route == "GET events" -> {
                val batch = mutableListOf<String>()
                if (params["dont_block"] != "true") events.poll(20, TimeUnit.SECONDS)?.let(batch::add)
                events.drainTo(batch)
                if (batch.remove(CLOSED)) events.add(CLOSED) // for the next poll that waits
                """{"events":[${batch.joinToString()}]}"""
            }

            route == "GET messages" -> {
                val found = messages.filter { it.matches(params["narrow"]) }
                """{"messages":[${found.joinToString { it.json(withFlags = true) }}],"found_oldest":true,"found_newest":true}"""
            }

            route == "POST messages" && sendFails ->
                return reply("""{"result":"error","msg":"You do not have permission to post in this channel.","code":"BAD_REQUEST"}""".toByteArray(), status = 400)

            route == "POST messages" -> {
                val html = "<p>${params["content"]}</p>"
                val sent = post(5, params["to"]?.toIntOrNull(), params["topic"].orEmpty(), html, 0)
                deliver(sent, params["local_id"])
                """{"id":${sent.id}}"""
            }

            route.endsWith("/reactions") && reactionsFail ->
                return reply("""{"result":"error","msg":"Message is too old to react to.","code":"BAD_REQUEST"}""".toByteArray(), status = 400)

            route.endsWith("/reactions") -> {
                val id = route.split('/')[1].toLong()
                val reaction = reaction(5, params.getValue("emoji_name"), params.getValue("emoji_code"), params.getValue("reaction_type"))
                val isAdding = request.method == "POST"
                reactions.compute(id) { _, old -> if (isAdding) old.orEmpty() + reaction else old.orEmpty() - reaction }
                event("""{"type":"reaction","op":"${if (isAdding) "add" else "remove"}","message_id":$id,${reaction.drop(1)}""")
                "{}"
            }

            route.matches(Regex("GET users/me/\\d+/topics")) -> {
                val channel = route.split('/')[2].toInt()
                val topics = messages.filter { it.channel == channel }.groupBy { it.topic }.mapValues { (_, all) -> all.maxOf { it.id } }
                """{"topics":[${topics.entries.joinToString { """{"name":${JsonPrimitive(it.key)},"max_id":${it.value}}""" }}]}"""
            }

            else -> "{}"
        }
        return reply(body.toByteArray())
    }

    private fun Demo.matches(narrow: String?): Boolean = when {
        narrow == null || narrow == "[]" -> true

        "home" in narrow -> channel != 4 // the muted one

        "mentioned" in narrow -> isMention

        "starred" in narrow -> false

        "reaction" in narrow -> sender == 5 && !reactions[id].isNullOrEmpty()

        "\"search\"" in narrow -> Regex("\"operator\":\"search\",\"operand\":\"(.*?)\"").find(narrow)?.let { it.groupValues[1] in html } == true

        "\"dm\"" in narrow -> channel == null && people.filter { it != 5 } == Regex("\\d+").findAll(narrow).map { it.value.toInt() }.filter { it != 5 }.toList()

        else -> {
            val inChannel = Regex("\"channel\",\"operand\":(\\d+)").find(narrow)?.groupValues?.get(1)?.toInt() == channel
            val wanted = Regex("\"topic\",\"operand\":\"(.*?)\"").find(narrow)?.groupValues?.get(1)
            inChannel && (wanted == null || wanted == topic)
        }
    }

    private fun Demo.flags() = listOfNotNull("read".takeIf { !isUnread }, "mentioned".takeIf { isMention }).joinToString(",", "[", "]") { "\"$it\"" }

    private fun Demo.json(withFlags: Boolean = false): String {
        val recipient = if (channel != null) {
            JsonPrimitive(channels.first { it.first == channel }.second).toString()
        } else {
            people.joinToString(",", "[", "]") { """{"id":$it,"email":"u$it@example.com","full_name":"x"}""" }
        }
        return """{"id":$id,"type":"${if (channel != null) "stream" else "private"}","stream_id":$channel,"subject":${JsonPrimitive(topic)},
            "display_recipient":$recipient,"sender_id":$sender,"sender_full_name":"${users.first { it.first == sender }.second}",
            "avatar_url":"/avatar/$sender","content":${JsonPrimitive(html)},"reactions":${reactions[id].orEmpty()},"timestamp":$time${if (withFlags) ""","flags":${flags()}""" else ""}}"""
    }

    private fun snapshot(): String {
        val unread = messages.filter { it.isUnread }
        val topics = unread.filter { it.channel != null }.groupBy { it.channel to it.topic }.entries.joinToString { (key, all) ->
            """{"stream_id":${key.first},"topic":${JsonPrimitive(key.second)},"unread_message_ids":${all.map { it.id }}}"""
        }
        val direct = unread.filter { it.channel == null }.groupBy { it.people }.entries.joinToString { (people, all) ->
            """{"other_user_id":${people.first { it != 5 }},"unread_message_ids":${all.map { it.id }}}"""
        }
        val recent = messages.filter { it.channel == null }.groupBy { it.people }.entries.joinToString { (people, all) ->
            """{"user_ids":${people - 5},"max_message_id":${all.maxOf { it.id }}}"""
        }
        val you = """{"direct_members":[5],"direct_subgroups":[]}"""
        return """{"server_emoji_data_url":"/static/emoji.json","realm_emoji":{"3":{"id":"3","name":"party_fox","source_url":"/avatar/fox","deactivated":false}},
            "queue_id":"q","last_event_id":-1,"zulip_feature_level":517,"user_id":5,"realm_name":"Example Org",
            "realm_empty_topic_display_name":"general chat","max_message_length":10000,"max_topic_length":60,
            "realm_users":[${users.joinToString { """{"user_id":${it.first},"full_name":"${it.second}","avatar_url":"/avatar/${it.first}","is_bot":${it.first == 11}}""" }}],
            "subscriptions":[${channels.joinToString { (id, name, color) ->
            """{"stream_id":$id,"name":"$name","color":"$color",
                "description":"${if (id == 2) "Builds, bugs and code review" else ""}","invite_only":${id == 5},"is_muted":${id == 4},"pin_to_top":${id == 2},
                "folder_id":${if (id == 1) 1 else null},"is_recently_active":true,
                "can_send_message_group":$you,"can_create_topic_group":$you}"""
        }}],
            "channel_folders":[{"id":1,"name":"Product","order":0,"is_archived":false}],
            "unread_msgs":{"count":0,"pms":[$direct],"streams":[$topics],"huddles":[],"mentions":${unread.filter { it.isMention }.map { it.id }},"old_unreads_missing":false},
            "recent_private_conversations":[$recent],"user_topics":[{"stream_id":1,"topic_name":"app mockups","last_updated":1,"visibility_policy":3}],
            "user_settings":{"color_scheme":$colorScheme,"twenty_four_hour_time":true,"web_home_view":"inbox","web_mark_read_on_scroll_policy":1,
                "web_left_sidebar_show_channel_folders":true,"demote_inactive_streams":1}}"""
    }

    private fun picture(path: String): ByteArray {
        val isPhoto = "uploads" in path
        val image = Bitmap.createBitmap(if (isPhoto) 840 else 96, if (isPhoto) 560 else 96, Bitmap.Config.ARGB_8888)
        image.eraseColor(Color.HSVToColor(floatArrayOf((path.hashCode() and 0xFF) * 360f / 255, 0.45f, 0.8f)))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(190, 255, 255, 255) }
        Canvas(image).apply {
            if (isPhoto) {
                for (row in 0..4) drawRoundRect(60f, 50f + row * 98, 780f - row * 70, 110f + row * 98, 9f, 9f, paint)
            } else {
                drawCircle(48f, 36f, 18f, paint)
                drawOval(14f, 58f, 82f, 118f, paint)
            }
        }
        return ByteArrayOutputStream().also { image.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private fun parse(encoded: String) = encoded.split('&').filter { '=' in it }.associate {
        it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8")
    }

    private fun reply(body: ByteArray, type: String = "application/json", status: Int = 200) = MockResponse.Builder().code(status).setHeader("Content-Type", type).body(Buffer().write(body)).build()

    override fun close() = http.close()

    companion object {
        /** Not an event: it ends every [events] poll once the server closes. */
        private const val CLOSED = ""

        const val EMAIL = "matyas@example.com"
        val API_KEY = "k".repeat(32)
    }
}
