package dev.ondt.zulix.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * Records the code the release build runs, for the Baseline Profile (compiled ahead of time on
 * install) and the Startup Profile (laid out first in the dex files). It logs in to the throwaway
 * local Zulip server that `nix run .#baseline-profile` starts and passes in as instrumentation
 * arguments, never to a real one. The tests run in name order: the login, then the profiles.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class BaselineProfileGenerator {
    @get:Rule val rule = BaselineProfileRule()

    /** Starts from a clean app and logs in once; the app keeps the login for the tests after it. */
    @Test
    fun a_logIn() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        device.executeShellCommand("pm clear $PACKAGE")
        // Android 17 keeps apps off the local network, 10.0.2.2 included, without this permission.
        device.executeShellCommand("pm grant $PACKAGE android.permission.ACCESS_LOCAL_NETWORK")
        device.executeShellCommand("pm grant $PACKAGE android.permission.POST_NOTIFICATIONS")
        device.executeShellCommand("am start -W -n $PACKAGE/$PACKAGE.ZulixActivity")
        device.find(By.text("Server address")).click()
        device.editText(0).text = argument("zulixServer")
        device.find(By.text("Continue")).click()
        device.find(By.text("Password"))
        device.editText(0).text = argument("zulixEmail")
        device.editText(1).text = argument("zulixPassword")
        device.find(By.text("Log in")).click()
        device.find(INBOX_LOADED, LOGIN_TIMEOUT_MS)
    }

    /** A cold start into the Inbox, for both profiles. */
    @Test
    fun b_startup() = rule.collect(PACKAGE, includeInStartupProfile = true) {
        pressHome()
        startActivityAndWait()
        device.find(INBOX_LOADED)
    }

    /**
     * The main screens, scrolled: Inbox, a long topic, a channel's topics, the media viewer, sending, the
     * tabs. It reaches topics through the Channels tab, because reading them takes them out of the Inbox.
     */
    @Test
    fun c_journey() = rule.collect(PACKAGE, maxIterations = 8) {
        pressHome()
        startActivityAndWait()
        device.find(INBOX_LOADED)
        scrollList()

        // A long topic with code blocks and photos, read back into its history.
        tab("Channels")
        device.find(By.text("android")).click()
        device.find(By.text("baseline profiles")).click()
        device.find(TEXT_BOX)
        repeat(4) { scrollList(Direction.UP) }
        scrollList()
        backTo(CHANNEL_SWITCH)
        backTo(By.text("general"))

        // The topic with every kind of message: math, tables, quotes, spoilers, images, reactions.
        device.find(By.text("general")).click()
        // Its row's text goes on with "Followed", for the icon behind the name.
        device.find(By.textStartsWith("markdown showcase")).click()
        device.find(TEXT_BOX)
        repeat(6) {
            scrollList(Direction.UP)
            device.findObject(By.desc("left"))?.let { image ->
                image.click()
                device.find(By.desc("Open in browser"))
                device.pressBack()
                device.find(TEXT_BOX)
            }
        }
        // Writing and sending, to the local server.
        device.find(By.textStartsWith("Message #")).click()
        device.find(By.clazz(EDIT_TEXT)).text = "Profile run"
        device.find(By.desc("Send")).click()
        device.waitForIdle()
        backTo(CHANNEL_SWITCH)

        // A poll.
        device.find(By.text("lunch on friday")).click()
        device.find(TEXT_BOX)
        device.findObject(By.desc("Jump to the newest message"))?.click()
        device.wait(Until.hasObject(By.textStartsWith("Where do we go for lunch")), TIMEOUT_MS)
        backTo(CHANNEL_SWITCH)

        // A whole channel as one feed, switched to in place: back leaves the channel.
        device.find(CHANNEL_SWITCH).click()
        // Only the topics have this button.
        device.wait(Until.gone(By.desc("New topic")), TIMEOUT_MS)
        device.waitForIdle()
        repeat(2) { scrollList(Direction.UP) }
        backTo(By.text("random"))

        tab("Recent")
        scrollList()
        tab("Direct")
        device.find(By.textContains("Alice Nováková, Bob Dvořák")).click()
        device.find(TEXT_BOX)
        scrollList(Direction.UP)
        backTo(By.text("Direct"))
        tab("More")
        device.find(By.text("Combined feed")).click()
        device.wait(Until.gone(By.text("Settings")), TIMEOUT_MS)
        device.waitForIdle()
        scrollList(Direction.UP)
        backTo(By.text("Combined feed"))

        device.find(By.text("Search")).click()
        device.find(By.clazz(EDIT_TEXT)).text = "cache"
        device.pressEnter()
        device.waitForIdle()
        backTo(By.text("Combined feed"))
        tab("Inbox")
    }

    /** Flings the largest scrollable list on screen, towards older content for [Direction.UP]. */
    private fun MacrobenchmarkScope.scrollList(direction: Direction = Direction.DOWN) {
        val list = device.findObjects(By.scrollable(true))
            // The pager around a channel's topics and feed scrolls too, but sideways, and is taller than the list in it.
            .filterNot { outer ->
                outer.findObjects(By.scrollable(true)).any { it != outer && it.visibleBounds.height() > outer.visibleBounds.height() / 2 }
            }
            .maxByOrNull { it.visibleBounds.height() } ?: return
        list.setGestureMargin(device.displayWidth / 10)
        list.fling(direction)
        device.waitForIdle()
    }

    /** The bottom tab named [name]: the same words can head a section higher up. */
    private fun MacrobenchmarkScope.tab(name: String) {
        device.find(By.text(name))
        device.findObjects(By.text(name)).maxBy { it.visibleBounds.top }.click()
        device.waitForIdle()
    }

    /** Presses Back, up to 3 times, until [selector] is on screen: the first press may only hide the keyboard. */
    private fun MacrobenchmarkScope.backTo(selector: BySelector) {
        repeat(3) {
            device.pressBack()
            if (device.wait(Until.hasObject(selector), 2_000)) return
        }
        error("Not on screen after going back: $selector")
    }

    private fun UiDevice.find(selector: BySelector, timeout: Long = TIMEOUT_MS): UiObject2 =
        wait(Until.findObject(selector), timeout) ?: error("Not on screen: $selector")

    private fun UiDevice.editText(index: Int): UiObject2 {
        find(By.clazz(EDIT_TEXT))
        return findObjects(By.clazz(EDIT_TEXT)).sortedBy { it.visibleBounds.top }[index]
    }

    private fun argument(name: String): String = InstrumentationRegistry.getArguments().getString(name)
        ?: error("Missing instrumentation argument $name: run the generator with nix run .#baseline-profile")

    private companion object {
        const val PACKAGE = "dev.ondt.zulix"
        const val EDIT_TEXT = "android.widget.EditText"

        // A tab label: only there once logged in and past the loading screen.
        val INBOX_LOADED: BySelector = By.text("Recent")

        /** The button in a channel's top bar that switches between its topics and its feed. */
        val CHANNEL_SWITCH: BySelector = By.desc("View")

        /** In the text box, whether it's in use or not: a conversation is open. */
        val TEXT_BOX: BySelector = By.desc("Tools")
        const val TIMEOUT_MS = 10_000L
        const val LOGIN_TIMEOUT_MS = 60_000L
    }
}
