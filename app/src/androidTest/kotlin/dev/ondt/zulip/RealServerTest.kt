package dev.ondt.zulip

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
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.startup.InitializationProvider
import androidx.test.core.app.ActivityScenario
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import com.github.takahirom.roborazzi.captureRoboImage
import dagger.hilt.android.EntryPointAccessors
import dev.ondt.zulip.core.api.ServerSettings
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLog

/**
 * Runs the app against a real Zulip development server, see the README.
 * Skipped unless ZULIP_SITE, ZULIP_EMAIL and ZULIP_API_KEY are set.
 */
@OptIn(DelicateCoilApi::class)
@RunWith(RobolectricTestRunner::class)
class RealServerTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val site = System.getenv("ZULIP_SITE")
    private val email = System.getenv("ZULIP_EMAIL")
    private val apiKey = System.getenv("ZULIP_API_KEY")
    private val graph get() = EntryPointAccessors.fromApplication(RuntimeEnvironment.getApplication(), TestGraph::class.java)
    private var activity: ActivityScenario<MainActivity>? = null

    @Before fun setUp() {
        assumeNotNull(site, email, apiKey)
        FakeKeystore.install()
        Robolectric.setupContentProvider(InitializationProvider::class.java)
        ShadowLog.stream = System.out
        SingletonImageLoader.reset()
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        runBlocking {
            // Stored directly: a full login would also register with Google for push.
            graph.accounts().setAccount(graph.logins().verifyApiKey(ServerSettings("", 0, site, "Zulip Dev"), email, apiKey))
        }
        activity = ActivityScenario.launch(MainActivity::class.java)
    }

    @After fun tearDown() {
        activity?.close()
        if (site != null) runBlocking { graph.accounts().setAccount(null) }
    }

    private fun waitFor(matcher: SemanticsMatcher) = try {
        compose.waitUntil(30_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    } catch (e: Throwable) {
        val shown = compose.onAllNodes(isRoot()).printToString(maxDepth = 30).lines().filter { "Text = " in it }
        throw AssertionError("Never saw ${matcher.description}.\nOn screen: $shown", e)
    }
    private fun waitFor(text: String) = waitFor(hasText(text, substring = true))
    private fun tap(text: String) { waitFor(text); compose.onAllNodesWithText(text, substring = true).onFirst().performClick() }
    private fun shoot(name: String) = repeat(3) {
        Thread.sleep(700); compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/screens/real_$name.png")
    }

    @Test fun everyScreenOpens() {
        waitFor(hasContentDescription("New message")); shoot("inbox")
        tap("Recent"); shoot("recent")
        tap("More"); tap("Combined feed"); waitFor("LAST printer"); shoot("combined")
        tap("More"); tap("Mentions"); shoot("mentions")
        tap("More"); tap("Starred messages"); shoot("starred")
        tap("Channels"); waitFor("social"); shoot("channels")
        tap("social"); waitFor(hasContentDescription("Channel feed")); shoot("topics")
        tap("LAST printer"); waitFor(hasSetTextAction()); shoot("topic")
    }

    @Test fun sentMessagesComeBackOnce() {
        waitFor(hasContentDescription("New message"))
        tap("Channels"); tap("social"); tap("first BOTS"); waitFor(hasSetTextAction())
        val text = "Sent by the app at ${System.currentTimeMillis()}"
        compose.onNode(hasSetTextAction()).performTextInput("$text **bold** :tada:")
        compose.onNodeWithContentDescription("Send").performClick()
        waitFor("$text bold") // only the server turns the Markdown into this
        Thread.sleep(1500); compose.waitForIdle()
        check(compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size == 1)
        shoot("sent")
    }

    /** The server's own heartbeat comes after 45 to 55 seconds. */
    @Test fun staysConnectedThroughTheServersSilence() {
        waitFor(hasContentDescription("New message"))
        val end = System.nanoTime() + 130_000_000_000
        while (System.nanoTime() < end) {
            compose.onNodeWithText("Reconnecting", substring = true).assertDoesNotExist()
            Thread.sleep(250)
        }
    }
}
