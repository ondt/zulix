package dev.ondt.zulix

import android.Manifest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import dagger.hilt.android.EntryPointAccessors
import dev.ondt.zulix.core.api.ServerSettings
import dev.ondt.zulix.ui.home.HomeView
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Runs the app against a real Zulip development server
 * (https://zulip.readthedocs.io/en/latest/development/overview.html). It sends a message, so
 * never point it at a server people use. Skipped unless the runner gets zulipSite, zulipEmail
 * and zulipApiKey.
 */
@OptIn(DelicateCoilApi::class)
class RealServerTest {
    @get:Rule(order = 0)
    val notifications: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val site = InstrumentationRegistry.getArguments().getString("zulipSite")
    private val email = InstrumentationRegistry.getArguments().getString("zulipEmail")
    private val apiKey = InstrumentationRegistry.getArguments().getString("zulipApiKey")
    private val graph get() = EntryPointAccessors.fromApplication(
        InstrumentationRegistry.getInstrumentation().targetContext.applicationContext,
        TestGraph::class.java,
    )
    private var activity: ActivityScenario<ZulixActivity>? = null

    @Before fun setUp() {
        assumeNotNull(site, email, apiKey)
        SingletonImageLoader.reset()
        graph.homeTabs().choose(HomeView.defaultLayout)
        runBlocking {
            // Stored directly: a full login would also register with Google for push.
            graph.accounts().setAccount(graph.logins().verifyApiKey(ServerSettings("", 0, site!!, "Zulip Dev"), email!!, apiKey!!))
        }
        activity = ActivityScenario.launch(ZulixActivity::class.java)
    }

    @After fun tearDown() {
        activity?.close()
        if (site != null) runBlocking { graph.accounts().setAccount(null) }
    }

    private fun waitFor(matcher: SemanticsMatcher) = try {
        compose.waitUntil(120_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    } catch (e: Throwable) {
        val shown = compose.onAllNodes(isRoot()).printToString(maxDepth = 30).lines().filter { "Text = " in it }
        throw AssertionError("Never saw ${matcher.description}.\nOn screen: $shown", e)
    }
    private fun waitFor(text: String) = waitFor(hasText(text, substring = true))
    private fun tap(text: String) {
        waitFor(text)
        compose.onAllNodesWithText(text, substring = true).onFirst().performClick()
    }
    private fun back() = compose.onNodeWithContentDescription("Back").performClick()
    private fun shoot(name: String) {
        compose.waitForIdle()
        Thread.sleep(1500)
        Device.screenshot("real_$name")
    }

    @Test fun everyScreenOpens() {
        waitFor(hasContentDescription("New message"))
        shoot("inbox")
        tap("Recent")
        shoot("recent")
        tap("More")
        tap("Combined feed")
        waitFor("LAST printer")
        shoot("combined")
        back()
        tap("Mentions")
        shoot("mentions")
        back()
        tap("Starred messages")
        shoot("starred")
        back()
        tap("Channels")
        waitFor("social")
        shoot("channels")
        tap("social")
        waitFor(hasContentDescription("Channel feed"))
        shoot("topics")
        tap("LAST printer")
        waitFor(hasSetTextAction())
        shoot("topic")
    }

    @Test fun sentMessagesComeBackOnce() {
        waitFor(hasContentDescription("New message"))
        tap("Channels")
        tap("social")
        tap("first BOTS")
        waitFor(hasSetTextAction())
        val text = "Sent by the app at ${System.currentTimeMillis()}"
        compose.onNode(hasSetTextAction()).performTextInput("$text **bold** :tada:")
        compose.onNodeWithContentDescription("Send").performClick()
        waitFor("$text bold") // only the server turns the Markdown into this
        Thread.sleep(1500)
        compose.waitForIdle()
        check(compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size == 1)
        shoot("sent")
    }

    /** The server's own heartbeat comes after 45 to 55 seconds. */
    @Test fun staysConnectedThroughTheServersSilence() {
        waitFor(hasContentDescription("New message"))
        val end = System.nanoTime() + 1120_000_000_000
        while (System.nanoTime() < end) {
            compose.onNodeWithText("Reconnecting", substring = true).assertDoesNotExist()
            Thread.sleep(250)
        }
    }
}
