package dev.ondt.zulix

import android.Manifest
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import dagger.hilt.android.EntryPointAccessors
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.ui.home.HomeView
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Emoji reactions from tap to server and back, on a phone or emulator, against [DemoServer]. */
@OptIn(DelicateCoilApi::class)
class ReactionsTest {
    @get:Rule(order = 0)
    val notifications: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val graph = EntryPointAccessors.fromApplication(
        InstrumentationRegistry.getInstrumentation().targetContext.applicationContext,
        TestGraph::class.java,
    )
    private val server = DemoServer()
    private var activity: ActivityScenario<ZulixActivity>? = null
    private val found by lazy { server.idOf("Found it.") }
    private val yours by lazy { server.idOf("We never waited for the worker</p>") }

    @Before fun setUp() {
        SingletonImageLoader.reset()
        graph.homeTabs().choose(HomeView.defaultLayout)
        server.fill()
    }

    @After fun tearDown() {
        activity?.close()
        runBlocking { graph.accounts().setAccount(null) }
        server.close()
    }

    /** Stores the account directly: a full login would also register with Google for push. */
    private fun start() {
        runBlocking { graph.accounts().setAccount(Account(server.url, DemoServer.EMAIL, DemoServer.API_KEY, userId = 5)) }
        activity = ActivityScenario.launch(ZulixActivity::class.java)
    }

    private fun waitFor(matcher: SemanticsMatcher) = try {
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    } catch (e: ComposeTimeoutException) {
        val shown = compose.onAllNodes(isRoot()).printToString(maxDepth = 40).lines().filter { "Text = " in it || "Description = " in it }
        throw AssertionError("Never saw ${matcher.description}.\nOn screen: $shown\nServer saw: ${server.requests.map { it.first }}", e)
    }
    private fun waitForGone(matcher: SemanticsMatcher) = compose.waitUntil(TIMEOUT) { compose.onAllNodes(matcher).fetchSemanticsNodes().isEmpty() }
    private fun waitFor(text: String) = waitFor(hasText(text, substring = true))
    private fun tap(text: String) {
        waitFor(text)
        compose.onAllNodesWithText(text, substring = true).onFirst().performClick()
    }
    private fun tap(matcher: SemanticsMatcher) {
        waitFor(matcher)
        compose.onAllNodes(matcher).onFirst().performClick()
    }
    private fun hold(matcher: SemanticsMatcher) {
        waitFor(matcher)
        compose.onAllNodes(matcher).onFirst().performTouchInput { longClick() }
    }
    private fun shoot(name: String) {
        compose.waitForIdle()
        Thread.sleep(700)
        Device.screenshot("reactions_$name")
    }
    private fun openTopic() {
        start()
        tap("flaky CI")
        waitFor("Found it.")
    }
    private fun reactionRequests() = server.requests.filter { it.first.endsWith("/reactions") }
        .map { it.first.substringBefore(' ') to it.second["emoji_name"] }

    private fun fillReactions() {
        server.react(found, 9, "+1", "1f44d")
        server.react(found, 5, "+1", "1f44d")
        server.react(found, 10, "party_fox", "3", "realm_emoji")
        server.react(yours, 8, "heart", "2764")
        server.react(yours, 9, "heart", "2764")
        server.react(yours, 10, "heart", "2764")
        server.react(yours, 12, "octopus", "1f419")
    }

    @Test fun showsNamesForAFewAndCountsForMany() {
        fillReactions()
        openTopic()
        waitFor(hasContentDescription("+1, 2 reactions"))
        shoot("chips")
        waitFor(hasContentDescription("party_fox, 1 reaction"))
        waitFor(hasContentDescription("heart, 3 reactions"))
        assertEquals(1, compose.onAllNodes(hasStateDescription("Including yours")).fetchSemanticsNodes().size)
    }

    @Test fun tappingAReactionAddsAndRemovesYours() {
        fillReactions()
        openTopic()
        tap(hasContentDescription("octopus, 1 reaction"))
        waitFor(hasContentDescription("octopus, 2 reactions"))
        // Taken back before it's sent, the server would hear of neither.
        compose.waitUntil(TIMEOUT) { reactionRequests().size == 1 }
        tap(hasContentDescription("octopus, 2 reactions"))
        waitFor(hasContentDescription("octopus, 1 reaction"))
        compose.waitUntil(TIMEOUT) { reactionRequests().size == 2 }
        assertEquals(listOf("POST" to "octopus", "DELETE" to "octopus"), reactionRequests())
    }

    @Test fun theMessageMenuReacts() {
        openTopic()
        hold(hasText("Found it.", substring = true))
        waitFor("Quote")
        shoot("menu")
        tap(hasContentDescription("tada"))
        waitFor(hasContentDescription("tada, 1 reaction"))
        waitForGone(hasText("Quote"))
        hold(hasText("Found it.", substring = true))
        waitFor("Quote")
        compose.onNode(hasContentDescription("tada")).assertIsSelected()
    }

    @Test fun thePickerFindsAnyEmoji() {
        server.emojiListFails = true
        openTopic()
        hold(hasText("Found it.", substring = true))
        tap(hasContentDescription("More emoji"))
        waitFor("Try again")
        shoot("picker_failed")
        server.emojiListFails = false
        tap("Try again")
        tap(hasContentDescription("Custom"))
        waitFor(hasContentDescription("party_fox"))
        shoot("picker")
        tap(hasContentDescription("Find an emoji"))
        waitFor(hasSetTextAction() and hasAnyAncestor(isDialog()))
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextInput("slow")
        waitForGone(hasContentDescription("party_fox"))
        shoot("picker_search")
        // The name it's found by, not its own.
        tap(hasText("slow") and !hasSetTextAction())
        waitFor(hasContentDescription("snail, 1 reaction"))
        assertEquals(listOf("POST" to "snail"), reactionRequests())
    }

    @Test fun thePickerHasTheWebAppsSections() {
        openTopic()
        hold(hasText("Found it.", substring = true))
        tap(hasContentDescription("More emoji"))
        listOf("Frequently used", "Smileys & Emotion", "People & Body", "Animals & Nature", "Food & Drink", "Objects", "Custom")
            .forEach { waitFor(hasContentDescription(it) and hasAnyAncestor(isDialog())) }
        waitFor("Frequently used")
        shoot("picker_sections")
        tap(hasContentDescription("Custom"))
        waitFor(hasText("Custom"))
        waitFor(hasContentDescription("party_fox"))
        hold(hasContentDescription("party_fox"))
        waitFor(":party_fox:")
        shoot("picker_name")
        assertEquals(emptyList<Any>(), reactionRequests()) // holding only says its name
    }

    @Test fun holdingAReactionShowsWhoReacted() {
        fillReactions()
        openTopic()
        hold(hasContentDescription("heart, 3 reactions"))
        val inSheet = hasAnyAncestor(isDialog())
        listOf("Aaron Novák", "Žofie Malá").forEach { waitFor(hasText(it) and inSheet) }
        shoot("who")
        tap(hasContentDescription("octopus, 1 reaction") and inSheet)
        waitFor(hasText("Iago Verona") and inSheet)
        waitForGone(hasText("Aaron Novák") and inSheet)
        tap(hasContentDescription("All, 4 people") and inSheet)
        listOf("Aaron Novák", "Iago Verona").forEach { waitFor(hasText(it) and inSheet) }
        shoot("who_all")
    }

    @Test fun aRefusedReactionIsTakenBackWithTheReason() {
        server.reactionsFail = true
        openTopic()
        hold(hasText("Found it.", substring = true))
        tap(hasContentDescription("tada"))
        waitFor("Message is too old to react to.")
        shoot("refused")
        waitForGone(hasContentDescription("tada, 1 reaction"))
    }

    @Test fun reactionsToYouHaveTheirOwnView() {
        fillReactions()
        start()
        tap("More")
        tap("Reactions")
        waitFor(hasContentDescription("heart, 3 reactions"))
        shoot("view")
        assertEquals(0, compose.onAllNodesWithText("Found it.", substring = true).fetchSemanticsNodes().size)
    }

    @Test fun darkTheme() {
        server.colorScheme = 2
        fillReactions()
        openTopic()
        waitFor(hasContentDescription("+1, 2 reactions"))
        shoot("chips_dark")
        hold(hasText("Found it.", substring = true))
        waitFor("Quote")
        shoot("menu_dark")
    }

    private companion object {
        const val TIMEOUT = 90_000L
    }
}
