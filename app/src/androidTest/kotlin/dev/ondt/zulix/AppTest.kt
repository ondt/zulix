package dev.ondt.zulix

import android.Manifest
import android.graphics.Color
import android.os.Build
import android.view.KeyEvent
import android.view.inspector.WindowInspector
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.findViewTreeOnBackPressedDispatcherOwner
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat.Type
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import dagger.hilt.android.EntryPointAccessors
import dev.ondt.zulix.core.api.ServerSettings
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.ui.home.HomeTabs
import dev.ondt.zulix.ui.home.HomeView
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Runs the whole app on a phone or emulator, against [DemoServer]. */
@OptIn(DelicateCoilApi::class)
class AppTest {
    private companion object {
        /** Generous, because an emulator without hardware acceleration is very slow. */
        const val TIMEOUT = 90_000L
    }

    @get:Rule(order = 0)
    val notifications: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val graph = EntryPointAccessors.fromApplication(
        InstrumentationRegistry.getInstrumentation().targetContext.applicationContext,
        TestGraph::class.java,
    )
    private val accounts = graph.accounts()
    private val server = DemoServer()
    private var activity: ActivityScenario<ZulixActivity>? = null

    @Before fun setUp() {
        SingletonImageLoader.reset() // it would still use the previous test's login
        graph.homeTabs().choose(HomeView.defaultLayout)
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
            accounts.setAccount(
                if (!loggedIn) {
                    null
                } else {
                    Account(server.url, DemoServer.EMAIL, DemoServer.API_KEY, userId = 5)
                },
            )
        }
        activity = ActivityScenario.launch(ZulixActivity::class.java)
    }

    private fun waitFor(matcher: SemanticsMatcher) = try {
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    } catch (e: ComposeTimeoutException) {
        val shown = compose.onAllNodes(isRoot()).printToString(maxDepth = 30).lines().filter { "Text = " in it }
        throw AssertionError("Never saw ${matcher.description}.\nOn screen: $shown\nServer saw: ${server.requests.map { it.first }}", e)
    }
    private fun waitFor(text: String) = waitFor(hasText(text, substring = true))
    private fun tap(text: String) {
        waitFor(text)
        compose.onAllNodesWithText(text, substring = true).onFirst().performClick()
    }
    private fun shoot(name: String) {
        compose.waitForIdle()
        Thread.sleep(500) // images fade in
        Device.screenshot(name)
    }

    /** What Android says it covers: the status bar, the navigation buttons and the keyboard. */
    private fun covered(type: Int): Insets {
        var insets = Insets.NONE
        activity!!.onActivity { insets = ViewCompat.getRootWindowInsets(it.window.decorView)!!.getInsets(type) }
        return insets
    }
    private val Int.asDp get() = with(compose.density) { this@asDp.toDp() }
    private val navigationBar get() = covered(Type.navigationBars()).bottom.asDp
    private fun waitForKeyboard(): Dp {
        compose.waitUntil(TIMEOUT) { covered(Type.ime()).bottom > 0 }
        compose.waitForIdle()
        return covered(Type.ime()).bottom.asDp
    }

    /** Once the keyboard has slid in: until then the button moves, and a tap can miss it. */
    private fun send() {
        waitForKeyboard()
        var before: DpRect? = null
        compose.waitUntil(TIMEOUT) {
            Thread.sleep(100)
            val now = bounds(hasContentDescription("Send"))
            (now == before).also { before = now }
        }
        press("Send")
    }
    private fun bounds(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).onFirst().getUnclippedBoundsInRoot()
    private val screen get() = compose.onRoot().getUnclippedBoundsInRoot()

    @Test fun theTextBoxStaysAboveTheNavigationBarAndKeyboard() {
        start()
        tap("flaky CI")
        waitFor("Found it.")
        shoot("conversation")
        assertEquals(8f, (screen.bottom - navigationBar - bounds(hasSetTextAction()).bottom).value, 1f) // its own padding
        compose.onNode(hasSetTextAction()).performClick()
        val keyboard = waitForKeyboard()
        shoot("conversation_keyboard")
        assertEquals(8f, (screen.bottom - keyboard - bounds(hasSetTextAction()).bottom).value, 1f)
    }

    /** Not the two views of a channel, which scroll sideways. */
    private val isList = SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)

    @Test fun feedsEndAboveTheNavigationBar() {
        start()
        tap("Channels")
        tap("engineering")
        waitFor(hasContentDescription("View"))
        shoot("topics")
        compose.onNodeWithContentDescription("View").performClick()
        waitFor("Found it.")
        shoot("channel_feed")
        val lowest = compose.onAllNodes(hasAnyAncestor(isList)).let { nodes ->
            nodes.fetchSemanticsNodes().indices.maxOf { nodes[it].getUnclippedBoundsInRoot().bottom }
        }
        assertTrue("ends at $lowest of ${screen.bottom}", lowest <= screen.bottom - navigationBar)
    }

    /** Only buttons need this: the gesture bar is thin enough to scroll behind. */
    @Test fun feedsStopAboveNavigationButtons() {
        start()
        tap("Channels")
        tap("engineering")
        waitFor(hasContentDescription("View"))
        compose.onNodeWithContentDescription("View").performClick()
        waitFor("Found it.")
        assumeTrue(covered(Type.tappableElement()).bottom > 0)
        assertEquals((screen.bottom - navigationBar).value, bounds(isList).bottom.value, 1f)
    }

    @Test fun theRecipientListReachesTheKeyboard() {
        start()
        waitFor("flaky CI")
        compose.onNodeWithContentDescription("New message").performClick()
        waitFor("Find a person or channel")
        val keyboard = waitForKeyboard()
        shoot("new_conversation")
        assertEquals((screen.bottom - keyboard).value, bounds(hasScrollToIndexAction()).bottom.value, 1f)
    }

    @Test fun theImageViewerHasOneTitleBar() {
        start()
        tap("app mockups")
        waitFor(hasContentDescription("inbox.png"))
        compose.onNodeWithContentDescription("inbox.png").performClick()
        waitFor(hasContentDescription("Open in browser"))
        shoot("image_viewer")
        assertTrue(bounds(hasText("inbox.png")).bottom < covered(Type.statusBars()).top.asDp + 64.dp)
    }

    /**
     * How far the lowest light bar of [DemoServer]'s picture reaches right of the screen's middle,
     * in pixels as drawn: it grows with the zoom and goes along with the picture.
     */
    private fun barReach(): Int {
        compose.waitForIdle()
        val screen = compose.onAllNodes(isRoot()).onLast().captureToImage().asAndroidBitmap()
        fun isBar(x: Int, y: Int) = screen.getPixel(x, y).let { minOf(Color.red(it), Color.green(it), Color.blue(it)) } > 170
        val middle = screen.width / 2
        var bottom = screen.height - 1
        while (true) {
            while (bottom >= 0 && !isBar(middle, bottom)) bottom--
            check(bottom >= 0) { "No bar on screen" }
            var top = bottom
            while (top > 0 && isBar(middle, top - 1)) top--
            if (bottom - top >= 50) { // not an icon or text of the viewer's
                val y = (top + bottom) / 2
                return (middle until screen.width).first { !isBar(it, y) } - middle
            }
            bottom = top - 1
        }
    }

    /** Zoomed in, the picture moves as far as the finger, not that times the zoom. */
    @Test fun aZoomedImageMovesWithTheFinger() {
        start()
        tap("app mockups")
        waitFor(hasContentDescription("inbox.png"))
        compose.onNodeWithContentDescription("inbox.png").performClick()
        waitFor(hasContentDescription("Open in browser"))
        compose.waitForIdle()
        val picture = compose.onAllNodes(hasContentDescription("inbox.png")).onLast() // the viewer's, over the message's
        val fitted = barReach()
        picture.performTouchInput { doubleClick(center) }
        val zoomed = barReach()
        assertEquals(fitted * 2.5f, zoomed.toFloat(), 4f) // each is off by up to a pixel
        var slop = 0f
        picture.performTouchInput {
            slop = viewConfiguration.touchSlop
            down(center)
            repeat(20) {
                moveBy(Offset(-10f, 0f))
                advanceEventTime(20)
            }
            up()
        }
        val moved = zoomed - barReach()
        shoot("image_zoomed")
        assertTrue("moved $moved px for 200", moved.toFloat() in 200f - slop - 2f..202f)
    }

    @Test fun topicsLineUpWithTheirChannel() {
        start()
        waitFor("flaky CI")
        shoot("inbox")
        compose.onNodeWithText("production").assertDoesNotExist() // muted channel
        // The text itself: in the merged tree these would be whole rows, which all start at the edge.
        fun start(name: String) = compose.onAllNodesWithText(name, useUnmergedTree = true).onFirst().getUnclippedBoundsInRoot().left.value
        assertEquals(start("engineering"), start("Aaron Novák"), 0.5f)
        // Topics start at the margin, like their channel's icon.
        assertTrue(start("flaky CI") < start("engineering"))
    }

    @Test fun everyTabOpens() {
        start()
        waitFor("flaky CI")
        tap("Recent")
        waitFor(hasText("Find a conversation")) // Recent's top bar
        waitFor("flaky CI")
        shoot("recent")
        tap("Channels")
        waitFor("deploys")
        shoot("channels")
        tap("Direct")
        waitFor("Aaron Novák, Cordelia Lear")
        shoot("direct")
    }

    @Test fun readingMarksMessagesReadOnTheServer() {
        start()
        tap("flaky CI")
        waitFor("Found it.")
        shoot("conversation")
        compose.waitUntil(TIMEOUT) { server.requests.any { it.first == "POST messages/flags" } }
        val request = server.requests.first { it.first == "POST messages/flags" }.second
        assertEquals("add" to "read", request["op"] to request["flag"])
    }

    @Test fun liveMessagesAppearAndCanBeAnswered() {
        start()
        tap("flaky CI")
        waitFor("Found it.")
        server.deliver(server.post(8, 2, "flaky CI", "<p>Merged, thanks all!</p>", 0, isUnread = true))
        waitFor("Merged, thanks all!")
        compose.onNode(hasSetTextAction()).performTextInput("Nice work & thank you")
        send()
        waitFor("Nice work & thank you")
        compose.waitUntil(TIMEOUT) { server.requests.any { it.first == "POST messages" } }
        val sent = server.requests.last { it.first == "POST messages" }.second
        assertEquals(listOf("channel", "2", "flaky CI", "Nice work & thank you"), listOf("type", "to", "topic", "content").map { sent[it] })
        shoot("sent")
    }

    /** Real servers stay silent for up to 55 seconds, and the HTTP client's default patience is 10. */
    @Test fun aQuietServerIsNotAnOutage() {
        start()
        waitFor("flaky CI")
        fun waiting() = server.requests.count { it.first == "GET events" && it.second["dont_block"] == "false" }
        compose.waitUntil(TIMEOUT) { waiting() == 1 }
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
        tap("lunch")
        waitFor("Pizza today?")
        compose.onNode(hasSetTextAction()).performTextInput("Yes please")
        send()
        waitFor("You do not have permission to post in this channel.")
        shoot("send_failed")
    }

    @Test fun mentionsAutocomplete() {
        start()
        tap("flaky CI")
        waitFor("Found it.")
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
        tap("app mockups")
        waitFor("First pass")
        compose.waitUntil(TIMEOUT) { server.imageAuthorizations.isNotEmpty() }
        assertTrue(server.imageAuthorizations.all { it != null && it.startsWith("Basic ") })
        shoot("image")
    }

    @Test fun messageActionsOpen() {
        start()
        tap("flaky CI")
        waitFor("Found it.")
        compose.onAllNodesWithText("Found it.", substring = true).onFirst().performTouchInput { longClick() }
        waitFor("Quote")
        Thread.sleep(300)
        compose.waitForIdle()
    }

    @Test fun channelTopicsAndFeeds() {
        start()
        waitFor("flaky CI")
        tap("Channels")
        tap("engineering")
        waitFor(hasContentDescription("View"))
        shoot("topics")
        compose.onNodeWithContentDescription("View").performClick()
        waitFor("Found it.")
        shoot("channel_feed")
    }

    private fun systemBack(action: OnBackPressedDispatcher.() -> Unit) = activity!!.onActivity { it.onBackPressedDispatcher.action() }
    private fun backEvent(progress: Float, edge: Int = BackEventCompat.EDGE_LEFT) = BackEventCompat(0f, 500f, progress, edge)

    /** The topic stays in Recent once it's read, while the Inbox only has unread ones. */
    private fun startInRecent() {
        start()
        tap("Recent")
        waitFor(hasText("Find a conversation")) // Recent's top bar
    }

    /** Where the conversation's back arrow is, a little while into going back. */
    private fun arrowWhileGoingBack(goBack: () -> Unit): DpRect {
        tap("flaky CI")
        waitFor("Found it.")
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        goBack()
        compose.mainClock.advanceTimeBy(100)
        val bounds = bounds(hasContentDescription("Back"))
        compose.mainClock.autoAdvance = true
        waitFor("flaky CI")
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasContentDescription("Back")).fetchSemanticsNodes().isEmpty() }
        return bounds
    }

    /** A tap on Android's back looks exactly like the app's back arrow, and ends on the previous screen. */
    @Test fun aBackTapGoesBackLikeTheBackArrow() {
        startInRecent()
        val arrow = arrowWhileGoingBack { press("Back") }
        // Android 16 starts a back on the press of the button, may send progress, and ends it on the release.
        val android16 = arrowWhileGoingBack {
            systemBack { dispatchOnBackStarted(backEvent(0f, BackEventCompat.EDGE_NONE)) }
            compose.mainClock.advanceTimeByFrame()
            systemBack { dispatchOnBackProgressed(backEvent(0.5f, BackEventCompat.EDGE_NONE)) }
            compose.mainClock.advanceTimeByFrame()
            systemBack { dispatchOnBackProgressed(backEvent(1f, BackEventCompat.EDGE_NONE)) }
            compose.mainClock.advanceTimeByFrame()
            systemBack { onBackPressed() }
        }
        // Older versions only send the end.
        val older = arrowWhileGoingBack { systemBack { onBackPressed() } }
        assertEquals(arrow, android16)
        assertEquals(arrow, older)
        compose.onNodeWithText("flaky CI").assertExists()
    }

    /** Holding the back button down shows no preview, and let go without going back, nothing moved. */
    @Test fun aLongPressOfTheBackButtonShowsNoPreview() {
        start()
        tap("flaky CI")
        waitFor("Found it.")
        compose.waitForIdle()
        val arrow = hasContentDescription("Back")
        val before = bounds(arrow)
        compose.mainClock.autoAdvance = false
        systemBack { dispatchOnBackStarted(backEvent(0f, BackEventCompat.EDGE_NONE)) }
        compose.mainClock.advanceTimeByFrame()
        systemBack { dispatchOnBackProgressed(backEvent(0.5f, BackEventCompat.EDGE_NONE)) }
        compose.mainClock.advanceTimeByFrame()
        assertEquals(before, bounds(arrow))
        compose.onNodeWithText("Inbox").assertDoesNotExist() // the screen below isn't shown
        systemBack { dispatchOnBackCancelled() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(before, bounds(arrow))
        compose.onNodeWithText("Found it.", substring = true).assertExists()
    }

    /** A back gesture shrinks the screen with the finger; let go early, the screen stays. */
    @Test fun aCancelledBackGestureKeepsTheScreen() {
        start()
        tap("flaky CI")
        waitFor("Found it.")
        compose.waitForIdle()
        val arrow = hasContentDescription("Back")
        val before = bounds(arrow)
        compose.mainClock.autoAdvance = false
        systemBack { dispatchOnBackStarted(backEvent(0f)) }
        compose.mainClock.advanceTimeByFrame()
        systemBack { dispatchOnBackProgressed(backEvent(0.5f)) }
        compose.mainClock.advanceTimeByFrame()
        assertTrue("the screen should shrink with the finger", bounds(arrow) != before)
        systemBack { dispatchOnBackCancelled() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(before, bounds(arrow))
        compose.onNodeWithText("Found it.", substring = true).assertExists()
        compose.onNodeWithText("Inbox").assertDoesNotExist() // the tabs of the screen below are gone again
    }

    /** A back gesture that goes through ends on the previous screen. */
    @Test fun aBackGestureGoesBack() {
        startInRecent()
        tap("flaky CI")
        waitFor("Found it.")
        compose.waitForIdle()
        systemBack { dispatchOnBackStarted(backEvent(0f)) }
        systemBack { dispatchOnBackProgressed(backEvent(0.4f)) }
        systemBack { dispatchOnBackProgressed(backEvent(0.7f)) }
        systemBack { onBackPressed() }
        waitFor("flaky CI")
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasContentDescription("Back")).fetchSemanticsNodes().isEmpty() }
    }

    /** A back gesture that goes all the way, as [aBackGestureGoesBack] sends it. */
    private fun backGesture() {
        systemBack { dispatchOnBackStarted(backEvent(0f)) }
        systemBack { dispatchOnBackProgressed(backEvent(0.4f)) }
        systemBack { dispatchOnBackProgressed(backEvent(0.7f)) }
        systemBack { onBackPressed() }
    }

    /**
     * The New message button grows into the new conversation (a container transform) while the
     * home screen holds still below, and the way back, by the arrow, a tap on Android's back or a
     * gesture, ends on the home screen with the button.
     */
    @Test fun theNewConversationGrowsFromItsButtonAndGoesBack() {
        start()
        waitFor("flaky CI")
        val button = hasContentDescription("New message")
        val recipients = hasText("Find a person or channel", substring = true)
        fun open() {
            compose.waitForIdle()
            compose.mainClock.autoAdvance = false
            compose.onNode(button).performClick()
            compose.mainClock.advanceTimeBy(250) // half of the container transform
            compose.onNode(recipients).assertExists()
            compose.onNodeWithText("flaky CI").assertExists()
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
            compose.onNodeWithText("flaky CI").assertDoesNotExist() // the home screen is left once it's open
        }
        fun backOnHome() {
            waitFor(button)
            compose.waitUntil(TIMEOUT) { compose.onAllNodes(recipients).fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithText("flaky CI").assertExists()
        }
        open()
        press("Back")
        backOnHome()
        open()
        systemBack { onBackPressed() }
        backOnHome()
        open()
        backGesture()
        backOnHome()
        // And it opens again from there.
        open()
        press("Back")
        backOnHome()
    }

    /**
     * A preview in a message grows into the image viewer and shrinks back into it, by the arrow, a
     * tap on Android's back or a gesture, ending in the conversation.
     */
    @Test fun anImageGrowsFromItsPreviewAndGoesBack() {
        start()
        tap("app mockups")
        val preview = hasContentDescription("inbox.png")
        val viewer = hasContentDescription("Open in browser")
        fun open() {
            waitFor(preview)
            compose.waitForIdle()
            compose.mainClock.autoAdvance = false
            compose.onAllNodes(preview).onFirst().performClick()
            compose.mainClock.advanceTimeBy(250) // half of the container transform
            compose.onNode(viewer).assertExists()
            compose.onAllNodesWithText("First pass", substring = true).onFirst().assertExists() // the conversation holds still below
            compose.mainClock.autoAdvance = true
            waitFor(viewer)
            compose.waitForIdle()
        }
        fun backInConversation() {
            compose.waitUntil(TIMEOUT) { compose.onAllNodes(viewer).fetchSemanticsNodes().isEmpty() }
            waitFor(preview)
            waitFor("First pass")
        }
        open()
        press("Back")
        backInConversation()
        open()
        systemBack { onBackPressed() }
        backInConversation()
        open()
        backGesture()
        backInConversation()
    }

    /** Back from another tab goes to the first one; tapping a tab again keeps you on it. */
    @Test fun backFromATabGoesToTheFirstTab() {
        start()
        waitFor("flaky CI")
        fun tab(label: String) = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and hasText(label)
        compose.onNode(tab("Channels")).performClick()
        waitFor("deploys")
        compose.onNode(tab("Channels")).performClick() // again: it stays, back at the top
        compose.waitForIdle()
        compose.onNode(tab("Channels")).assertIsSelected()
        systemBack { onBackPressed() }
        waitFor("flaky CI")
        compose.waitForIdle()
        compose.onNode(tab("Inbox")).assertIsSelected()
    }

    /**
     * The back button of 3-button navigation, or a back key, as Android sends it: to the window
     * that has the focus, which is a sheet's own while one is open.
     */
    private fun backButton() = InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)

    /** Android's back on the window on top, such as a sheet's, the way [systemBack] sends it to the app's. */
    private fun topWindowBack(action: OnBackPressedDispatcher.() -> Unit) {
        assumeTrue("Finding the top window needs Android 10", Build.VERSION.SDK_INT >= 29)
        if (Build.VERSION.SDK_INT >= 29) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                WindowInspector.getGlobalWindowViews().asReversed()
                    .firstNotNullOf { it.findViewTreeOnBackPressedDispatcherOwner() }.onBackPressedDispatcher.action()
            }
        }
    }

    private fun waitForGone(matcher: SemanticsMatcher) = compose.waitUntil(TIMEOUT) { compose.onAllNodes(matcher).fetchSemanticsNodes().isEmpty() }
    private fun hold(matcher: SemanticsMatcher) {
        waitFor(matcher)
        compose.onAllNodes(matcher).onFirst().performTouchInput { longClick() }
    }
    private fun openConversation() {
        tap("flaky CI")
        waitFor("Found it.")
    }
    private fun inConversation() = compose.onAllNodes(hasContentDescription("Back")).fetchSemanticsNodes().isNotEmpty()
    private fun openMessageMenu() {
        hold(hasText("Found it.", substring = true))
        waitFor(hasText("Quote") and hasAnyAncestor(isDialog()))
        compose.waitForIdle()
    }

    /** Back leads from the emoji picker to the message menu, and closes that or the reaction list, and only then leaves the conversation. */
    @Test fun backClosesASheetBeforeTheScreen() {
        server.react(server.idOf("Found it."), 9, "heart", "2764")
        startInRecent()
        openConversation()

        openMessageMenu()
        backButton()
        waitForGone(isDialog())
        assertTrue("back should only close the menu", inConversation())

        hold(hasContentDescription("heart, 1 reaction"))
        waitFor(hasText("Cordelia Lear") and hasAnyAncestor(isDialog()))
        backButton()
        waitForGone(isDialog())
        assertTrue("back should only close the reaction list", inConversation())

        openMessageMenu()
        compose.onNodeWithContentDescription("More emoji").performClick()
        waitFor(hasContentDescription("Smileys & Emotion") and hasAnyAncestor(isDialog()))
        compose.waitForIdle()
        backButton()
        waitFor(hasText("Quote") and hasAnyAncestor(isDialog()))
        compose.waitForIdle()
        backButton()
        waitForGone(isDialog())
        assertTrue("back should only close the menu the emoji picker came from", inConversation())

        backButton()
        waitFor("flaky CI")
        waitForGone(hasContentDescription("Back"))
    }

    /**
     * Android 16 starts a back on the press of the button and may send progress for it: a sheet
     * shows no predictive back for it, closes on its end as on a tap outside, and stays as it was
     * when a long press is let go without going back.
     */
    @Test fun theBackButtonClosesASheetWithoutAPreview() {
        start()
        openConversation()
        openMessageMenu()
        val item = hasText("Quote") and hasAnyAncestor(isDialog())
        val before = bounds(item)
        fun press() {
            topWindowBack { dispatchOnBackStarted(backEvent(0f, BackEventCompat.EDGE_NONE)) }
            compose.mainClock.advanceTimeByFrame()
            topWindowBack { dispatchOnBackProgressed(backEvent(0.5f, BackEventCompat.EDGE_NONE)) }
            compose.mainClock.advanceTimeByFrame()
            compose.mainClock.advanceTimeByFrame()
            assertEquals(before, bounds(item))
        }

        compose.mainClock.autoAdvance = false
        press()
        topWindowBack { dispatchOnBackCancelled() } // a long press let go
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(before, bounds(item))

        compose.mainClock.autoAdvance = false
        press()
        topWindowBack { onBackPressed() }
        compose.mainClock.autoAdvance = true
        waitForGone(isDialog())
        assertTrue("back should only close the menu", inConversation())
    }

    /** A back gesture still drags a sheet with the finger: let go early it stays, and going through closes it. */
    @Test fun aBackGestureDragsASheet() {
        start()
        openConversation()
        openMessageMenu()
        val item = hasText("Quote") and hasAnyAncestor(isDialog())
        val before = bounds(item)
        compose.mainClock.autoAdvance = false
        topWindowBack { dispatchOnBackStarted(backEvent(0f)) }
        compose.mainClock.advanceTimeByFrame()
        topWindowBack { dispatchOnBackProgressed(backEvent(0.5f)) }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        assertTrue("the sheet should follow the finger", bounds(item) != before)
        topWindowBack { dispatchOnBackCancelled() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(before, bounds(item))

        topWindowBack { dispatchOnBackStarted(backEvent(0f)) }
        topWindowBack { dispatchOnBackProgressed(backEvent(0.4f)) }
        topWindowBack { dispatchOnBackProgressed(backEvent(0.7f)) }
        topWindowBack { onBackPressed() }
        waitForGone(isDialog())
        assertTrue("back should only close the menu", inConversation())
    }

    /** Back on a tab other than the first closes a topic's menu there, and only then goes to the first tab. */
    @Test fun backClosesATopicMenuBeforeTheTab() {
        start()
        waitFor("flaky CI")
        fun tab(label: String) = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and hasText(label)
        compose.onNode(tab("Recent")).performClick()
        waitFor(hasText("Find a conversation")) // Recent's top bar
        hold(hasText("flaky CI", substring = true))
        waitFor(isDialog())
        compose.waitForIdle()
        backButton()
        waitForGone(isDialog())
        compose.onNode(tab("Recent")).assertIsSelected()
        backButton()
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(tab("Inbox") and isSelected()).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun newConversationPicksPeopleAndChannels() {
        start()
        waitFor("flaky CI")
        compose.onNodeWithContentDescription("New message").performClick()
        waitFor("Find a person or channel")
        shoot("new_conversation")
        compose.onNode(hasSetTextAction()).performTextInput("iago") // the keyboard leaves no room for the whole list
        tap("Iago Verona")
        tap("Start")
        waitFor(hasContentDescription("Message Iago Verona"))
    }

    @Test fun darkTheme() {
        server.colorScheme = 2
        start()
        waitFor("flaky CI")
        shoot("inbox_dark")
        tap("flaky CI")
        waitFor("Found it.")
        shoot("conversation_dark")
    }

    @Test fun settingsShowTheAccount() {
        start()
        waitFor("flaky CI")
        tap("More")
        tap("Settings")
        waitFor(DemoServer.EMAIL)
        shoot("settings")
        fun open(page: String) {
            compose.onAllNodesWithText(page).onFirst().performClick()
        }
        fun back() = activity!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        open("Zulip account")
        waitFor("Emoji theme")
        shoot("settings_account")
        back()
        open("This app")
        waitFor("Automatically mark messages as read")
        shoot("settings_app")
        back()
        open("About Zulix")
        waitFor("Credits and licenses")
        shoot("settings_about")
        back()
        waitFor(DemoServer.EMAIL)
    }

    @Test fun mentionsLeaveMessagesUnreadByDefault() {
        start()
        waitFor("flaky CI")
        tap("More")
        tap("Mentions")
        waitFor("can you take a look?")
        Thread.sleep(3_000) // longer than reads wait to be sent
        assertTrue(server.requests.none { it.first.startsWith("POST messages/flags") })
    }

    private fun press(description: String) = compose.onNodeWithContentDescription(description).performClick()

    /** Their names from left to right. The number of unread messages comes after the name. */
    private fun tabs() = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).fetchSemanticsNodes()
        .sortedBy { it.positionInRoot.x }.map { it.config[SemanticsProperties.Text].first().text }

    private fun openCustomizeTabs() {
        tap("More")
        tap("Settings")
        tap("This app")
        waitFor("Customize tabs")
        compose.onNodeWithText("Customize tabs").performScrollTo().performClick()
        waitFor("Only under More")
    }

    /** From Customize tabs, through the pages of Settings that lead there. */
    private fun backToMore() {
        press("Back")
        waitFor("Automatically mark messages as read")
        press("Back")
        waitFor(DemoServer.EMAIL)
        press("Back")
        waitFor("Starred messages")
    }

    @Test fun viewsUnderMoreOpenAndGoBack() {
        start()
        waitFor("flaky CI")
        assertEquals(listOf("Inbox", "Recent", "Channels", "Direct", "More"), tabs())
        tap("More")
        waitFor("Starred messages")
        shoot("more")
        tap("Combined feed")
        waitFor("Pizza today?")
        shoot("more_combined")
        assertEquals(emptyList<String>(), tabs()) // a screen of its own, without the tabs
        activity!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitFor("Settings")
        tap("Mentions")
        press("Back")
        waitFor("Settings")
        tap("Inbox")
        waitFor("flaky CI")
        compose.onNodeWithContentDescription("Mentions").assertDoesNotExist() // only under More, not in the top bar
        assertEquals(listOf("Inbox", "Recent", "Channels", "Direct", "More"), tabs())
    }

    @Test fun tabsCanBeChosenAndReordered() {
        start()
        waitFor("flaky CI")
        openCustomizeTabs()
        shoot("customize")
        compose.onNodeWithContentDescription("Add Starred messages").assertIsNotEnabled() // four is the limit
        press("Remove Recent conversations")
        press("Remove Direct messages")
        press("Add Mentions")
        press("Add Combined feed")
        val handle = bounds(hasContentDescription("Move Combined feed"))
        val first = bounds(hasContentDescription("Move Inbox"))
        compose.onNodeWithContentDescription("Move Combined feed").performTouchInput {
            down(center)
            repeat(20) {
                moveBy(Offset(0f, (first.top - handle.top).toPx() * 1.1f / 20))
                advanceEventTime(20)
            }
            up()
        }
        compose.waitForIdle()
        shoot("customized")
        backToMore()
        assertEquals(listOf("Combined", "Inbox", "Channels", "Mentions", "More"), tabs())
        compose.onNodeWithText("Direct messages").assertExists()
        tap("Starred messages")
        compose.onNodeWithContentDescription("Back").assertExists()
        assertEquals(emptyList<String>(), tabs())
        press("Back")
        tap("Direct messages")
        compose.onNodeWithContentDescription("New message").assertExists() // the list a tab shows
        assertEquals(emptyList<String>(), tabs())
        press("Back")
        tap("Combined")
        waitFor("Pizza today?")
        shoot("combined_tab")
        compose.onNodeWithContentDescription("Back").assertDoesNotExist() // it's a tab now

        activity!!.recreate()
        waitFor("Pizza today?")
        val saved = runBlocking { withTimeout(5_000) { graph.homeTabs().saved() } }
        assertEquals("COMBINED_FEED,INBOX,CHANNELS,MENTIONS", saved)
    }

    /** More's first entry searches everything, a conversation's menu only there, as a removable chip. */
    @Test fun searchOpensFromMoreAndAConversation() {
        start()
        waitFor("flaky CI")
        tap("More")
        tap("Search")
        waitFor("Person") // a filter
        shoot("search")
        compose.onNode(hasSetTextAction()).performTextInput("Pizza")
        waitFor("Pizza today?")
        press("Back")
        waitFor("Settings")

        tap("Inbox")
        tap("flaky CI")
        waitFor("Found it.")
        press("More options")
        tap("Search in this topic")
        waitFor("Person") // a filter
        shoot("search_topic")
        compose.onNode(hasSetTextAction()).assertIsFocused()
        press("Clear") // the channel's and the topic's pills
        compose.onNodeWithContentDescription("Clear").assertDoesNotExist()
        press("Back")
        waitFor("Found it.")
    }

    @Test fun aFeedTabHasOnlyItsOwnActions() {
        start()
        waitFor("flaky CI")
        openCustomizeTabs()
        press("Remove Recent conversations")
        press("Add Combined feed")
        backToMore()
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and hasText("Combined")).performClick()
        waitFor("Pizza today?")
        shoot("combined_tab_actions")
        compose.onNodeWithContentDescription("Back").assertDoesNotExist()
        compose.onNodeWithContentDescription("Mentions").assertDoesNotExist()
        compose.onNodeWithContentDescription("More options").assertExists() // the feed's menu
        assertEquals(listOf("Inbox", "Channels", "Direct", "Combined", "More"), tabs())
    }

    @Test fun unknownOrBrokenTabSettingsFallBack() {
        assertEquals(HomeView.defaultLayout, HomeTabs.parse(null))
        assertEquals(HomeView.defaultLayout, HomeTabs.parse("NOPE"))
        assertEquals(listOf(HomeView.STARRED, HomeView.INBOX), HomeTabs.parse("STARRED,MORE,NOPE,INBOX,STARRED").tabs)
        assertEquals(HomeView.CHANNELS, HomeView.start(listOf(HomeView.CHANNELS, HomeView.RECENT), "inbox"))
        assertEquals(HomeView.RECENT, HomeView.start(HomeView.defaultTabs, "recent"))
    }

    @Test fun startsAtLoginWhenLoggedOut() {
        start(loggedIn = false)
        waitFor("Log in to your Zulip server")
        shoot("login")
        compose.onNode(hasSetTextAction()).performTextInput("http://insecure.example.com")
        tap("Continue")
        waitFor("must use https")
    }

    /** Stops short of storing the account, which would also register with Google for push. */
    @Test fun anApiKeyIsCheckedWithTheServer() = runBlocking {
        val logins = graph.logins()
        val settings = ServerSettings("13.5", 517, server.url, "Example Org")
        val account = logins.verifyApiKey(settings, DemoServer.EMAIL, DemoServer.API_KEY)
        assertEquals(5 to DemoServer.EMAIL, account.userId to account.email)
        val refused = runCatching { logins.verifyApiKey(settings, DemoServer.EMAIL, "wrong") }.exceptionOrNull()
        assertEquals("Invalid API key", refused?.message)
    }

    @Test fun aRevokedLoginReturnsToTheLoginScreen() {
        runBlocking { accounts.setAccount(Account(server.url, DemoServer.EMAIL, "x".repeat(32), 5)) }
        activity = ActivityScenario.launch(ZulixActivity::class.java)
        waitFor("Your server ended this login")
    }
}
