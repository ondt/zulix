package dev.ondt.zulip

import android.Manifest
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsCompat.Type
import androidx.startup.InitializationProvider
import androidx.test.core.app.ActivityScenario
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import com.github.takahirom.roborazzi.captureRoboImage
import dagger.hilt.android.EntryPointAccessors
import dev.ondt.zulip.core.api.ServerSettings
import dev.ondt.zulip.data.Account
import dev.ondt.zulip.ui.home.HomeTabs
import dev.ondt.zulip.ui.home.HomeView
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLog

/** Runs the whole app, dependency injection included, against [DemoServer]. */
@OptIn(DelicateCoilApi::class)
@RunWith(RobolectricTestRunner::class)
class AppTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()
    private val accounts get() = EntryPointAccessors.fromApplication(app, TestGraph::class.java).accounts()
    private val server = DemoServer()
    private var activity: ActivityScenario<MainActivity>? = null

    @Before fun setUp() {
        FakeKeystore.install()
        // Android creates this before the app starts. Robolectric waits until someone asks.
        Robolectric.setupContentProvider(InitializationProvider::class.java)
        ShadowLog.stream = System.out
        SingletonImageLoader.reset() // it would still use the previous test's login
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        server.fill()
    }

    @After fun tearDown() {
        activity?.close()
        runBlocking { accounts.setAccount(null) }
        server.close()
    }

    /** Stores the account directly: a full login would also register with Google for push. */
    private fun start(loggedIn: Boolean = true) {
        runBlocking {
            accounts.setAccount(if (!loggedIn) null else
                Account(server.url, "Example Org", DemoServer.EMAIL, DemoServer.API_KEY, userId = 5))
        }
        activity = ActivityScenario.launch(MainActivity::class.java)
    }

    private fun waitFor(matcher: SemanticsMatcher) = try {
        compose.waitUntil(15_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    } catch (e: ComposeTimeoutException) {
        val shown = compose.onAllNodes(isRoot()).printToString(maxDepth = 30).lines().filter { "Text = " in it }
        throw AssertionError("Never saw ${matcher.description}.\nOn screen: $shown\nServer saw: ${server.requests.map { it.first }}", e)
    }
    private fun waitFor(text: String) = waitFor(hasText(text, substring = true))
    private fun tap(text: String) { waitFor(text); compose.onAllNodesWithText(text, substring = true).onFirst().performClick() }
    private fun shoot(name: String) {
        // Images fade in by the real clock, starting from when they're first drawn. So draw once, then wait.
        repeat(2) {
            Thread.sleep(400); compose.waitForIdle()
            compose.onRoot().captureRoboImage("build/screens/$name.png")
        }
    }

    /** Three-button navigation is 48dp at the bottom, or at the side when the phone is turned. */
    private fun showSystemBars(bottom: Dp = 0.dp, right: Dp = 0.dp, keyboard: Dp = 0.dp) = activity!!.onActivity {
        fun px(size: Dp) = with(compose.density) { size.roundToPx() }
        val insets = WindowInsetsCompat.Builder()
            .setInsets(Type.statusBars(), Insets.of(0, px(24.dp), 0, 0))
            .setInsets(Type.navigationBars(), Insets.of(0, 0, px(right), px(bottom)))
            .setInsets(Type.ime(), Insets.of(0, 0, 0, px(keyboard)))
            .setVisible(Type.ime(), keyboard > 0.dp)
            .build()
        ViewCompat.dispatchApplyWindowInsets(it.window.decorView, insets)
    }
    private fun bounds(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).onFirst().getUnclippedBoundsInRoot()
    private val screen get() = compose.onRoot().getUnclippedBoundsInRoot()

    @Test fun theTextBoxStaysAboveTheNavigationButtonsAndKeyboard() {
        start()
        tap("flaky CI"); waitFor("Found it.")
        showSystemBars(bottom = 48.dp); shoot("buttons_conversation")
        assertEquals(56f, (screen.bottom - bounds(hasSetTextAction()).bottom).value, 1f) // 8dp of its own padding
        // The keyboard's height includes the buttons under it.
        showSystemBars(bottom = 48.dp, keyboard = 300.dp); shoot("keyboard_conversation")
        assertEquals(308f, (screen.bottom - bounds(hasSetTextAction()).bottom).value, 1f)
    }

    @Test fun feedsWithoutATextBoxEndAboveTheNavigationButtons() {
        start()
        waitFor("flaky CI")
        showSystemBars(bottom = 48.dp)
        tap("Channels"); tap("engineering"); waitFor("Builds, bugs and code review")
        compose.onNodeWithContentDescription("Channel feed").performClick(); waitFor("Found it."); shoot("buttons_feed")
        val lowest = compose.onAllNodes(hasAnyAncestor(hasScrollAction())).let { nodes ->
            nodes.fetchSemanticsNodes().indices.maxOf { nodes[it].getUnclippedBoundsInRoot().bottom }
        }
        assertTrue("ends at $lowest of ${screen.bottom}", lowest <= screen.bottom - 48.dp)
    }

    @Test fun nothingSitsUnderNavigationButtonsAtTheSide() {
        start()
        waitFor("flaky CI")
        showSystemBars(right = 48.dp)
        tap("Channels"); tap("engineering"); waitFor("Builds, bugs and code review")
        assertTrue(bounds(hasScrollAction()).right <= screen.right - 48.dp)
        compose.onAllNodesWithText("flaky CI", substring = true).onFirst().performClick(); waitFor("Found it."); shoot("side_conversation")
        assertTrue(bounds(hasScrollAction()).right <= screen.right - 48.dp)
        assertTrue(bounds(hasContentDescription("Send")).right <= screen.right - 48.dp)
    }

    @Test fun theImageViewerHasOneTitleBar() {
        start()
        tap("app mockups"); waitFor("First pass")
        showSystemBars(bottom = 48.dp)
        waitFor(hasContentDescription("inbox.png")); compose.onNodeWithContentDescription("inbox.png").performClick()
        waitFor(hasContentDescription("Open in browser")); shoot("buttons_image")
        // The status bar and one row of buttons, with nothing added for the bottom of the screen.
        assertTrue(bounds(hasText("inbox.png")).bottom < 72.dp)
    }

    @Test fun theRecipientListReachesTheKeyboard() {
        start()
        waitFor("flaky CI")
        compose.onNodeWithContentDescription("New message").performClick(); waitFor("Search people and channels")
        showSystemBars(bottom = 48.dp, keyboard = 300.dp); shoot("keyboard_new_conversation")
        assertEquals(300f, (screen.bottom - bounds(hasScrollToIndexAction()).bottom).value, 1f)
    }

    @Test fun inboxShowsUnreadConversations() {
        start()
        waitFor("flaky CI")
        waitFor("general chat") // the empty topic, under its display name
        compose.onNodeWithText("production").assertDoesNotExist() // muted channel
        shoot("inbox")
    }

    @Test fun everyTabOpens() {
        start()
        waitFor("flaky CI")
        tap("Recent"); waitFor("Aaron Novák:"); shoot("recent")
        tap("Channels"); waitFor("deploys"); shoot("channels")
        tap("Direct"); waitFor("Aaron Novák, Cordelia Lear"); shoot("direct")
    }

    @Test fun readingMarksMessagesReadOnTheServer() {
        start()
        tap("flaky CI")
        waitFor("Found it.")
        shoot("conversation")
        compose.waitUntil(15_000) { server.requests.any { it.first == "POST messages/flags" } }
        val request = server.requests.first { it.first == "POST messages/flags" }.second
        assertEquals("add" to "read", request["op"] to request["flag"])
    }

    @Test fun liveMessagesAppearAndCanBeAnswered() {
        start()
        tap("flaky CI"); waitFor("Found it.")
        server.deliver(server.post(8, 2, "flaky CI", "<p>Merged, thanks all!</p>", 0, isUnread = true))
        waitFor("Merged, thanks all!")
        compose.onNode(hasSetTextAction()).performTextInput("Nice work & thank you")
        compose.onNodeWithContentDescription("Send").performClick()
        waitFor("Nice work & thank you")
        compose.waitUntil(15_000) { server.requests.any { it.first == "POST messages" } }
        val sent = server.requests.last { it.first == "POST messages" }.second
        assertEquals(listOf("channel", "2", "flaky CI", "Nice work & thank you"), listOf("type", "to", "topic", "content").map { sent[it] })
        shoot("sent")
    }

    /** Real servers stay silent for up to 55 seconds, and the HTTP client's default patience is 10. */
    @Test fun aQuietServerIsNotAnOutage() {
        start()
        waitFor("flaky CI")
        fun waiting() = server.requests.count { it.first == "GET events" && it.second["dont_block"] == "false" }
        compose.waitUntil(15_000) { waiting() == 1 }
        val end = System.nanoTime() + 14_000_000_000
        while (System.nanoTime() < end) {
            compose.onNodeWithText("Reconnecting", substring = true).assertDoesNotExist()
            Thread.sleep(100)
        }
        assertEquals(1, waiting())
    }

    @Test fun aRefusedMessageStaysWithTheReason() {
        server.sendFails = true
        start()
        tap("lunch"); waitFor("Pizza today?")
        compose.onNode(hasSetTextAction()).performTextInput("Yes please")
        compose.onNodeWithContentDescription("Send").performClick()
        waitFor("You do not have permission to post in this channel.")
        shoot("send_failed")
    }

    @Test fun mentionsAutocomplete() {
        start()
        tap("flaky CI"); waitFor("Found it.")
        compose.onNode(hasSetTextAction()).performTextInput("Thanks @zof")
        waitFor("Žofie Malá")
        shoot("autocomplete")
        compose.onAllNodesWithText("Žofie Malá").fetchSemanticsNodes().size.let { count ->
            compose.onAllNodesWithText("Žofie Malá")[count - 1].performClick()
        }
        waitFor(hasText("Thanks @**Žofie Malá** "))
    }

    @Test fun uploadedImagesLoadWithTheLogin() {
        start()
        tap("app mockups"); waitFor("First pass")
        compose.waitUntil(15_000) { server.imageAuthorizations.isNotEmpty() }
        assertTrue(server.imageAuthorizations.all { it != null && it.startsWith("Basic ") })
        shoot("image")
    }

    @Test fun messageActionsOpen() {
        start()
        tap("flaky CI"); waitFor("Found it.")
        compose.onAllNodesWithText("Found it.", substring = true).onFirst().performTouchInput { longClick() }
        waitFor("Quote and reply")
        Thread.sleep(300); compose.waitForIdle()
    }

    @Test fun channelTopicsAndFeeds() {
        start()
        waitFor("flaky CI")
        tap("Channels"); tap("engineering"); waitFor("Builds, bugs and code review"); shoot("topics")
        compose.onNodeWithContentDescription("Channel feed").performClick(); waitFor("Found it."); shoot("channel_feed")
    }

    @Test fun newConversationPicksPeopleAndChannels() {
        start()
        waitFor("flaky CI")
        compose.onNodeWithContentDescription("New message").performClick()
        waitFor("Search people and channels"); shoot("new_conversation")
        tap("Iago Verona"); tap("Start"); waitFor(hasContentDescription("Message Iago Verona"))
    }

    @Test fun darkTheme() {
        server.colorScheme = 2
        start()
        waitFor("flaky CI"); shoot("inbox_dark")
        tap("flaky CI"); waitFor("Found it."); shoot("conversation_dark")
    }

    @Test fun settingsShowTheAccount() {
        start()
        waitFor("flaky CI")
        tap("More"); tap("Settings"); waitFor(DemoServer.EMAIL); shoot("settings")
    }

    private fun press(description: String) = compose.onNodeWithContentDescription(description).performClick()
    /** From left to right. */
    private fun tabs() = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).fetchSemanticsNodes()
        .sortedBy { it.positionInRoot.x }.map { it.config[SemanticsProperties.Text].last().text }

    @Test fun viewsUnderMoreOpenAndGoBack() {
        start()
        waitFor("flaky CI")
        assertEquals(listOf("Inbox", "Recent", "Channels", "Direct", "More"), tabs())
        tap("More"); waitFor("Starred messages"); shoot("more")
        tap("Combined feed"); waitFor("Pizza today?"); showSystemBars(bottom = 48.dp); shoot("more_combined")
        activity!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitFor("Customize tabs")
        tap("Mentions"); press("Back"); waitFor("Customize tabs")
    }

    @Test fun tabsCanBeChosenAndReordered() {
        start()
        waitFor("flaky CI")
        tap("More"); tap("Customize tabs"); waitFor("Under More"); shoot("customize")
        compose.onNodeWithContentDescription("Add Mentions").assertIsNotEnabled() // four is the limit
        press("Remove Recent conversations"); press("Remove Direct messages")
        press("Add Mentions"); press("Add Combined feed")
        val handle = bounds(hasContentDescription("Drag to move Combined feed"))
        val first = bounds(hasContentDescription("Drag to move Inbox"))
        compose.onNodeWithContentDescription("Drag to move Combined feed").performTouchInput {
            down(center)
            repeat(20) { moveBy(Offset(0f, (first.top - handle.top).toPx() * 1.1f / 20)); advanceEventTime(20) }
            up()
        }
        compose.waitForIdle(); shoot("customized")
        press("Back"); waitFor("Starred messages")
        assertEquals(listOf("Combined", "Inbox", "Channels", "Mentions", "More"), tabs())
        compose.onNodeWithText("Direct messages").assertExists()
        tap("Combined"); waitFor("Pizza today?"); shoot("combined_tab")
        compose.onNodeWithContentDescription("Back").assertDoesNotExist() // it's a tab now

        activity!!.recreate()
        waitFor("Pizza today?")
        val saved = runBlocking { withTimeout(5_000) { EntryPointAccessors.fromApplication(app, TestGraph::class.java).homeTabs().saved() } }
        assertEquals("COMBINED_FEED,INBOX,CHANNELS,MENTIONS", saved)
    }

    @Test fun unknownOrBrokenTabSettingsFallBack() {
        assertEquals(HomeView.defaultTabs, HomeTabs.parse(null))
        assertEquals(HomeView.defaultTabs, HomeTabs.parse("NOPE"))
        assertEquals(listOf(HomeView.STARRED, HomeView.INBOX), HomeTabs.parse("STARRED,MORE,NOPE,INBOX,STARRED"))
        assertEquals(HomeView.CHANNELS, HomeView.start(listOf(HomeView.CHANNELS, HomeView.RECENT), "inbox"))
        assertEquals(HomeView.RECENT, HomeView.start(HomeView.defaultTabs, "recent"))
    }

    @Test fun startsAtLoginWhenLoggedOut() {
        start(loggedIn = false)
        waitFor("Log in to your Zulip server"); shoot("login")
        compose.onNode(hasSetTextAction()).performTextInput("http://insecure.example.com")
        tap("Continue"); waitFor("must use https")
    }

    /** Stops short of storing the account, which would also register with Google for push. */
    @Test fun anApiKeyIsCheckedWithTheServer() = runBlocking {
        val logins = EntryPointAccessors.fromApplication(app, TestGraph::class.java).logins()
        val settings = ServerSettings("13.5", 517, server.url, "Example Org")
        val account = logins.verifyApiKey(settings, DemoServer.EMAIL, DemoServer.API_KEY)
        assertEquals(5 to DemoServer.EMAIL, account.userId to account.email)
        val refused = runCatching { logins.verifyApiKey(settings, DemoServer.EMAIL, "wrong") }.exceptionOrNull()
        assertEquals("Invalid API key", refused?.message)
    }

    @Test fun aRevokedLoginReturnsToTheLoginScreen() {
        runBlocking { accounts.setAccount(Account(server.url, "Example Org", DemoServer.EMAIL, "x".repeat(32), 5)) }
        activity = ActivityScenario.launch(MainActivity::class.java)
        waitFor("Your server ended this login")
    }
}
