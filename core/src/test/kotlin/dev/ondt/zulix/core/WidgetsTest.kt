package dev.ondt.zulix.core

import dev.ondt.zulix.core.widget.Choice
import dev.ondt.zulix.core.widget.ChoiceForm
import dev.ondt.zulix.core.widget.LocalSubmessage
import dev.ondt.zulix.core.widget.Poll
import dev.ondt.zulix.core.widget.PollOption
import dev.ondt.zulix.core.widget.Submessage
import dev.ondt.zulix.core.widget.Task
import dev.ondt.zulix.core.widget.TodoList
import dev.ondt.zulix.core.widget.Widgets
import dev.ondt.zulix.core.widget.plainText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Submessages as the server sends them: the widget's own is written by the server's json.dumps,
 * with spaces; events are the web app's JSON.stringify, without. You are 5, Aaron 8, Cordelia 9.
 */
class WidgetsTest {
    private var nextId = 1L
    private fun sub(sender: Int, content: String) = Submessage(nextId++, sender, "widget", content)

    private val pollWidget = """{"widget_type": "poll", "extra_data": {"question": "What is your favorite color?", "options": ["Red", "Green", "Blue"]}}"""
    private fun vote(key: String, vote: Int = 1) = """{"type":"vote","key":"$key","vote":$vote}"""
    private fun option(idx: Int, text: String) = """{"type":"new_option","idx":$idx,"option":"$text"}"""

    private fun poll(sender: Int, vararg subs: Submessage, me: Int = 5) = Widgets.of(sender, subs.toList(), me) as Poll

    @Test fun theServersListParses() {
        val raw = """[{"msg_type":"widget","content":"{\"widget_type\": \"poll\", \"extra_data\": {\"question\": \"Lunch?\", \"options\": []}}",
            "message_id":10,"sender_id":8,"id":3},{"msg_type":"widget","content":"{\"type\":\"vote\",\"key\":\"8,1\",\"vote\":1}",
            "message_id":10,"sender_id":5,"id":4},{"msg_type":"widget","sender_id":5}]"""
        val list = Submessage.listOf(Json.parseToJsonElement(raw) as JsonArray)
        assertEquals(listOf(3L, 4L), list.map { it.id })
        assertEquals(Submessage(4, 5, "widget", """{"type":"vote","key":"8,1","vote":1}"""), list[1])
        assertEquals(list, Submessage.decode(raw))
        assertEquals(emptyList<Submessage>(), Submessage.decode(null))
    }

    @Test fun aPollCountsVotesAsTheWebAppDoes() {
        val poll = poll(
            8,
            sub(8, pollWidget),
            sub(5, vote("canned,0")),
            sub(9, vote("canned,0")),
            sub(8, vote("canned,2")),
            sub(9, option(1, "Yellow")),
            sub(5, vote("9,1")),
            sub(9, vote("canned,0", -1)),
            sub(9, vote("canned,0")), // after taking it back, she comes last
            sub(5, vote("canned,1", -1)), // never voted: nothing
            sub(8, vote("nope,1")), // no such option
            sub(8, vote("canned,1", 2)), // not a vote
        )
        assertEquals("What is your favorite color?", poll.question)
        assertEquals(
            listOf(
                PollOption("canned,0", "Red", listOf(5, 9), isYourVote = true),
                PollOption("canned,1", "Green", emptyList(), isYourVote = false),
                PollOption("canned,2", "Blue", listOf(8), isYourVote = false),
                PollOption("9,1", "Yellow", listOf(5), isYourVote = true),
            ),
            poll.options,
        )
        assertFalse(poll.isYours)
        assertFalse(poll.isWaitingForQuestion)
    }

    @Test fun onlyTheAuthorChangesTheQuestion() {
        val poll = poll(
            8,
            sub(8, pollWidget),
            sub(9, """{"type":"question","question":"Hijacked"}"""),
            sub(8, """{"type":"question","question":"Favorite fruit?"}"""),
        )
        assertEquals("Favorite fruit?", poll.question)
        assertNull(poll.questionEvent("Mine now"))
        val mine = poll(5, sub(5, pollWidget))
        assertEquals("""{"type":"question","question":"New?"}""", mine.questionEvent("  New?  ").toString())
        assertNull(mine.questionEvent("   ")) // keeps the old one
        assertNull(mine.questionEvent("What is your favorite color?")) // nothing changed
    }

    @Test fun aPollWithoutAQuestion() {
        val empty = """{"widget_type": "poll", "extra_data": {"question": "", "options": []}}"""
        assertTrue(poll(8, sub(8, empty)).isWaitingForQuestion)
        assertTrue(poll(5, sub(5, empty)).asksForQuestion)
        assertFalse(poll(5, sub(5, empty)).isWaitingForQuestion)
        // A bot's poll may leave both out.
        assertEquals("", poll(8, sub(8, """{"widget_type": "poll", "extra_data": {}}""")).question)
    }

    @Test fun duplicateOptionsAreLeftOut() {
        val poll = poll(
            8,
            sub(8, """{"widget_type": "poll", "extra_data": {"question": "Q", "options": ["A", "A", "B"]}}"""),
            sub(9, option(1, "B")),
            sub(9, option(2, "C")),
            sub(9, option(1001, "Too far")),
        )
        assertEquals(listOf("canned,0" to "A", "canned,2" to "B", "9,2" to "C"), poll.options.map { it.key to it.text })
        assertTrue(poll.hasOption("C"))
        assertNull(poll.newOptionEvent(" C "))
        assertNull(poll.newOptionEvent("  "))
    }

    @Test fun yourNewOptionsTakeTheNextIndex() {
        val fresh = poll(8, sub(8, pollWidget))
        assertEquals("""{"type":"new_option","idx":1,"option":"Pink"}""", fresh.newOptionEvent(" Pink ").toString())
        // Ones you added elsewhere count.
        val later = poll(8, sub(8, pollWidget), sub(5, option(1, "Pink")), sub(5, option(4, "Teal")), sub(9, option(7, "Gray")))
        assertEquals(5L, later.nextIdx)
        assertEquals(listOf("canned,0", "canned,1", "canned,2", "5,1", "5,4", "9,7"), later.options.map { it.key })
    }

    @Test fun votingAgainTakesItBack() {
        val poll = poll(8, sub(8, pollWidget), sub(5, vote("canned,1")))
        assertEquals("""{"type":"vote","key":"canned,1","vote":-1}""", poll.voteEvent("canned,1").toString())
        assertEquals("""{"type":"vote","key":"canned,0","vote":1}""", poll.voteEvent("canned,0").toString())
    }

    @Test fun aPollEventTheWebAppCantParseStopsTheRest() {
        val poll = poll(
            8,
            sub(8, pollWidget),
            sub(9, vote("canned,0")),
            sub(9, """{"type":"vote","key":"canned,1"}"""),
            sub(5, vote("canned,2")),
            sub(9, """{"type":"dance"}"""),
        )
        assertEquals(listOf(listOf(9), emptyList(), emptyList()), poll.options.map { it.voterIds })
    }

    @Test fun whatIsntAWidgetShowsAsText() {
        fun widget(vararg contents: Pair<Int, String>) = Widgets.of(8, contents.map { sub(it.first, it.second) }, 5)
        assertNull(Widgets.of(8, emptyList(), 5))
        assertNull(widget(8 to "not json"))
        assertNull(widget(8 to pollWidget, 9 to "{\"type\":"))
        assertNull(widget(8 to pollWidget, 9 to """{"vote":1}""")) // every event has a type
        assertNull(widget(8 to pollWidget, 9 to "[]"))
        assertNull(widget(9 to pollWidget)) // someone else's widget on Aaron's message
        assertNull(widget(8 to """{"widget_type": "tictactoe", "extra_data": null}"""))
        assertNull(widget(8 to """{"widget_type": "poll", "extra_data": null}"""))
        assertNull(widget(8 to """{"widget_type": "poll", "extra_data": {"question": 3}}"""))
        assertNull(widget(8 to """{"widget_type": "poll", "extra_data": {"options": ["A", 2]}}"""))
        assertNull(widget(8 to """{"widget_type": "todo", "extra_data": {"tasks": [{"task": "No description"}]}}"""))
        assertNull(widget(8 to """{"widget_type": "todo"}"""))
    }

    @Test fun submessagesCountInTheOrderTheServerMadeThem() {
        val subs = listOf(
            Submessage(7, 5, "widget", vote("canned,0", -1)),
            Submessage(3, 8, "widget", pollWidget),
            Submessage(5, 5, "widget", vote("canned,0")),
        )
        assertEquals(emptyList<Int>(), (Widgets.of(8, subs, 5) as Poll).options[0].voterIds)
    }

    private val todoWidget = """{"widget_type": "todo", "extra_data": {"task_list_title": "Launch", "tasks": [{"task": "Write docs", "desc": "user guide"}, {"task": "Ship", "desc": ""}]}}"""
    private fun task(key: Int, name: String, desc: String = "") = """{"type":"new_task","key":$key,"task":"$name","desc":"$desc","completed":false}"""
    private fun strike(key: String) = """{"type":"strike","key":"$key"}"""

    private fun todo(sender: Int, vararg subs: Submessage) = Widgets.of(sender, subs.toList(), 5) as TodoList

    @Test fun aTodoListAsTheWebAppKeepsIt() {
        val list = todo(
            8,
            sub(8, todoWidget),
            sub(9, task(2, "Test", "on phones")),
            sub(5, strike("0,canned")),
            sub(9, strike("2,9")),
            sub(8, strike("2,9")), // unchecked again
            sub(9, task(4, "Ship")), // a task by that name is there
            sub(9, strike("9,2")), // no such task
            sub(9, """{"type":"new_task_list_title","title":"Hijacked"}"""),
        )
        assertEquals("Launch", list.title)
        assertEquals(
            listOf(
                Task("0,canned", "Write docs", "user guide", isDone = true),
                Task("1,canned", "Ship", "", isDone = false),
                Task("2,9", "Test", "on phones", isDone = false),
            ),
            list.tasks,
        )
        assertFalse(list.isYours)
    }

    @Test fun aTodoListWithoutATitleOrTasks() {
        val list = todo(8, sub(8, """{"widget_type": "todo", "extra_data": {"task_list_title": "", "tasks": []}}"""))
        assertNull(list.title)
        assertEquals("Task list\n", list.plainText({ "" }) + "\n")
        assertNull(todo(8, sub(8, """{"widget_type": "todo", "extra_data": null}""")).title)
        // The author renames it.
        val renamed = todo(
            8,
            sub(8, """{"widget_type": "todo", "extra_data": null}"""),
            sub(8, """{"type":"new_task_list_title","title":"Chores"}"""),
        )
        assertEquals("Chores", renamed.title)
    }

    @Test fun aTaskTheWebAppCantParseIsSkipped() {
        val list = todo(
            8,
            sub(8, todoWidget),
            sub(9, """{"type":"new_task","key":3,"task":"No flag","desc":""}"""),
            sub(9, """{"type":"new_task","key":1001,"task":"Too far","desc":"","completed":false}"""),
            sub(9, """{"type":"new_task","key":1.5,"task":"Half","desc":"","completed":false}"""),
            sub(9, """{"type":"new_task","key":5,"task":"Done already","desc":"","completed":true}"""),
            sub(9, """{"type":"something_else"}"""),
        )
        assertEquals(listOf("0,canned", "1,canned", "5,9"), list.tasks.map { it.key })
        assertTrue(list.tasks.last().isDone)
    }

    @Test fun yourNewTasks() {
        val fresh = todo(8, sub(8, todoWidget))
        // The web app adds one to my_idx before it uses it, so your first task is 2.
        assertEquals(
            """{"type":"new_task","key":2,"task":"Celebrate","desc":"with cake","completed":false}""",
            fresh.newTaskEvent(" Celebrate ", " with cake ").toString(),
        )
        assertNull(fresh.newTaskEvent("Ship", ""))
        assertNull(fresh.newTaskEvent(" ", "x"))
        val later = todo(8, sub(8, todoWidget), sub(5, task(2, "Celebrate")), sub(9, task(9, "Other")))
        assertEquals("""{"type":"new_task","key":4,"task":"More","desc":"","completed":false}""", later.newTaskEvent("More", "").toString())
        assertEquals("""{"type":"strike","key":"2,5"}""", later.strikeEvent("2,5").toString())
        assertNull(later.titleEvent("Mine"))
        val mine = todo(5, sub(5, todoWidget))
        assertEquals("""{"type":"new_task_list_title","title":"Mine"}""", mine.titleEvent("Mine").toString())
        assertNull(mine.titleEvent("Launch"))
    }

    @Test fun yoursShowBeforeTheServerSendsThemBack() {
        val widget = sub(8, pollWidget)
        val local = listOf(
            LocalSubmessage(10, vote("canned,0"), after = widget.id, localId = 0),
            LocalSubmessage(10, option(1, "Pink"), after = widget.id, localId = 1),
        )
        val shown = Widgets.of(8, listOf(widget), 5, local) as Poll
        assertEquals(listOf(5), shown.options[0].voterIds)
        assertEquals("5,1", shown.options.last().key)
        // The server's copy replaces it, and isn't counted twice.
        val echo = sub(5, vote("canned,0"))
        assertEquals(listOf(local[1]), Widgets.notYetIn(listOf(widget, echo), local, 5))
        // An older one of the same content is not the copy.
        val toggles = listOf(
            LocalSubmessage(10, strike("0,canned"), after = 2, localId = 2),
            LocalSubmessage(10, strike("0,canned"), after = 2, localId = 3),
        )
        val subs = listOf(
            Submessage(1, 8, "widget", todoWidget),
            Submessage(2, 5, "widget", strike("0,canned")),
            Submessage(3, 5, "widget", strike("0,canned")),
        )
        assertEquals(listOf(toggles[1]), Widgets.notYetIn(subs, toggles, 5))
        assertTrue((Widgets.of(8, subs, 5, toggles) as TodoList).tasks[0].isDone)
    }

    @Test fun aPollShowsEditedWhenItsQuestionOrOptionsChange() {
        assertFalse(Widgets.isPollEdited(listOf(sub(8, pollWidget), sub(9, vote("canned,0")))))
        assertTrue(Widgets.isPollEdited(listOf(sub(8, pollWidget), sub(9, option(1, "Pink")))))
        assertTrue(Widgets.isPollEdited(listOf(sub(8, pollWidget), sub(8, """{"type":"question","question":"Q"}"""))))
        assertFalse(Widgets.isPollEdited(listOf(sub(8, todoWidget), sub(9, task(2, "x")))))
        assertFalse(Widgets.isPollEdited(emptyList()))
    }

    @Test fun asText() {
        val poll = poll(8, sub(8, pollWidget), sub(5, vote("canned,0")), sub(9, vote("canned,0")))
        val names = mapOf(5 to "Me", 9 to "Cordelia")
        assertEquals(
            "What is your favorite color?\n2 Red (Me, Cordelia)\n0 Green\n0 Blue",
            poll.plainText({ ids -> ids.joinToString(", ") { names.getValue(it) } }),
        )
        val list = todo(8, sub(8, todoWidget), sub(5, strike("1,canned")))
        assertEquals("Launch\n☐ Write docs: user guide\n☑ Ship", list.plainText({ "" }))
    }

    @Test fun theStoreAddsEachSubmessageOnce() {
        val raw = """[{"msg_type":"widget","content":"{}","message_id":10,"sender_id":8,"id":3}]"""
        val added = Submessage.appended(raw, 10, Submessage(4, 5, "widget", vote("8,1")))!!
        assertEquals(listOf(3L, 4L), Submessage.decode(added).map { it.id })
        assertTrue(""""message_id":10""" in added.substringAfter("\"id\":4"))
        assertNull(Submessage.appended(added, 10, Submessage(4, 5, "widget", vote("8,1"))))
        assertEquals(listOf(9L), Submessage.decode(Submessage.appended(null, 10, Submessage(9, 8, "widget", pollWidget))).map { it.id })
    }

    /** The trivia bot's form, from docs/subsystems/widgets.md, as the server keeps it. */
    private val trivia = """{"widget_type": "zform", "extra_data": {"type": "choices", "heading": "05: What color is a blueberry?",
        "choices": [{"type": "multiple_choice", "reply": "answer 05 A", "long_name": "red", "short_name": "A"},
        {"type": "multiple_choice", "reply": "answer 05 B", "long_name": "blue", "short_name": "B"}]}}"""

    @Test fun aBotsButtons() {
        val form = Widgets.of(8, listOf(sub(8, trivia), sub(9, """{"type":"anything"}""")), 5) as ChoiceForm
        assertEquals("05: What color is a blueberry?", form.heading)
        assertEquals(listOf(Choice("A", "red", "answer 05 A"), Choice("B", "blue", "answer 05 B")), form.choices)
        assertEquals("05: What color is a blueberry?\nA red\nB blue", form.plainText({ "" }))
        // No form at all shows nothing.
        assertEquals(ChoiceForm.EMPTY, Widgets.of(8, listOf(sub(8, """{"widget_type": "zform", "extra_data": null}""")), 5))
    }

    @Test fun whatIsntABotForm() {
        fun widget(content: String) = Widgets.of(8, listOf(sub(8, content)), 5)
        assertNull(widget("""{"widget_type": "zform"}"""))
        assertNull(widget("""{"widget_type": "zform", "extra_data": {"type": "quiz", "heading": "Q", "choices": []}}"""))
        assertNull(widget("""{"widget_type": "zform", "extra_data": {"type": "choices", "choices": []}}"""))
        // The server lets a choice leave out its type, but the web app doesn't draw that form.
        assertNull(
            widget(
                """{"widget_type": "zform", "extra_data": {"type": "choices", "heading": "Q",
            "choices": [{"reply": "r", "long_name": "l", "short_name": "s"}]}}""",
            ),
        )
    }

    @Test fun aChoiceRepliesAsTheWebAppDoes() {
        val choice = Choice("A", "red", "answer 05 A")
        assertEquals("@**Trivia Bot** answer 05 A", choice.replyContent(isChannel = true, "Trivia Bot", 30, nameIsShared = false))
        assertEquals("@**Trivia Bot|30** answer 05 A", choice.replyContent(isChannel = true, "Trivia Bot", 30, nameIsShared = true))
        assertEquals("@**all|30** answer 05 A", choice.replyContent(isChannel = true, "all", 30, nameIsShared = false))
        assertEquals("answer 05 A", choice.replyContent(isChannel = false, "Trivia Bot", 30, nameIsShared = false))
    }
}
