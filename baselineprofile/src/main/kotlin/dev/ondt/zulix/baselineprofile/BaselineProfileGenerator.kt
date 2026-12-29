package dev.ondt.zulix.baselineprofile

import android.graphics.Rect
import android.os.SystemClock
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.util.regex.Pattern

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
        device.tap(By.text("Server address"))
        device.editText(0).text = argument("zulixServer")
        device.tap(By.text("Continue"))
        device.find(By.text("Password"))
        device.editText(0).text = argument("zulixEmail")
        device.editText(1).text = argument("zulixPassword")
        device.tap(By.text("Log in"))
        // A new account is led to Welcome Bot's messages once, with the tabs behind them.
        if (device.find(By.text(Pattern.compile("Recent|Message Welcome Bot")), LOGIN_TIMEOUT_MS).text != "Recent") device.pressBack()
        device.find(INBOX_LOADED)
    }

    /** A cold start into the Inbox, for both profiles. */
    @Test
    fun b_startup() = rule.collect(PACKAGE, includeInStartupProfile = true) {
        pressHome()
        startActivityAndWait()
        device.find(INBOX_LOADED)
    }

    /**
     * What people use most: the tabs, scrolled, a channel's topics and feed, conversations, a message's menu and the
     * reaction picker, the message box with its suggestions, tray and emoji, sending, the media viewer, search and
     * Settings. It reaches topics through the Channels tab, because reading them takes them out of the Inbox.
     * Whatever isn't found ends the run with an error.
     */
    @Test
    fun c_journey() = rule.collect(PACKAGE, maxIterations = 8) {
        pressHome()
        startActivityAndWait()
        device.find(INBOX_LOADED)
        scrollList()
        scrollList(Direction.UP)

        // A long topic with code blocks and photos, read back into its history.
        tab("Channels")
        scrollList()
        tapRow(By.text("android"))
        device.find(TOPICS)
        tapRow(By.text("baseline profiles"))
        device.find(TEXT_BOX)
        device.waitForIdle()
        repeat(4) { scrollList(Direction.UP) }
        scrollList()
        backTo(TOPICS)
        backTo(CHANNELS_TAB)

        // A channel's topics, scrolled, with a topic's sheet and the screen for a new one.
        tapRow(By.text("general"))
        device.find(TOPICS)
        scrollList()
        scrollList(Direction.UP)
        holdRow(By.text("lunch on friday"))
        device.find(SHEET)
        device.waitForIdle()
        closeSheet()
        device.tap(TOPICS)
        device.find(By.clazz(EDIT_TEXT))
        device.waitForIdle()
        backTo(TOPICS)

        // The topic with every kind of message: math, tables, quotes, spoilers, images, reactions.
        tapRow(By.text("markdown showcase"))
        device.find(TEXT_BOX)
        jumpToNewest(By.textStartsWith("bold, italic"))
        messageMenu(By.textStartsWith("bold, italic"))
        mediaViewer(By.desc("right"))
        repeat(3) { scrollList(Direction.UP) }
        backTo(TOPICS)

        // A poll, and the message box.
        tapRow(By.text("lunch on friday"))
        device.find(TEXT_BOX)
        jumpToNewest(By.text(Pattern.compile("Where do we go for lunch.*|Profile run")))
        writeMessage()
        backTo(TOPICS)

        // The channel as one feed, switched to in place: back leaves the channel.
        device.tap(By.desc("View"))
        device.waitUntilGone(TOPICS)
        device.find(By.desc("Write a message"))
        device.waitForIdle()
        readFeed()
        backTo(CHANNELS_TAB)

        tab("Recent")
        scrollList()
        device.tap(By.desc("View"))
        device.find(By.text("Sort by"))
        device.waitForIdle()
        closeSheet()
        tab("Direct")
        scrollList()
        tapRow(By.textContains("Alice Nováková, Bob Dvořák"))
        device.find(TEXT_BOX)
        readFeed()
        backTo(By.desc("New message"))
        device.tap(By.desc("New message"))
        device.type(By.clazz(EDIT_TEXT), "car")
        device.find(By.text("Carol Svoboda"))
        device.waitForIdle()
        backTo(By.desc("New message"))

        tab("More")
        tapRow(By.text("Combined feed"))
        device.find(By.desc("Write a message"))
        device.waitForIdle()
        readFeed()
        // Its text box says where a message goes, which can be changed.
        device.tap(By.desc("Write a message"))
        device.tap(TEXT_BOX)
        device.tap(By.text("More"))
        device.tap(By.text("Send to…"))
        device.find(By.text("Send to"))
        device.waitForIdle()
        closeSheet()
        backTo(INBOX_LOADED)

        // Whole messages with a word, and before that the suggestions while typing it.
        tapRow(By.text("Search"))
        device.tap(By.clazz(EDIT_TEXT))
        device.type(By.clazz(EDIT_TEXT), "cache")
        device.waitForIdle()
        device.pressEnter()
        device.find(By.clazz(TEXT_VIEW).textContains(" cache"))
        device.waitForIdle()
        scrollList(Direction.UP)
        backTo(INBOX_LOADED)

        tapRow(By.text("Settings"))
        device.find(By.text("Zulip account"))
        device.waitForIdle()
        tapRow(By.text("This app"))
        device.waitUntilGone(By.text("Zulip account"))
        device.waitForIdle()
        scrollList()
        backTo(By.text("Settings"))
        backTo(INBOX_LOADED)
        tab("Inbox")
    }

    /** Scrolls a feed both ways: it opens at its first unread message, which can be its oldest, or else at its newest. */
    private fun MacrobenchmarkScope.readFeed() {
        repeat(2) { scrollList() }
        repeat(2) { scrollList(Direction.UP) }
    }

    /** The menu of the message found by [text], and a reaction chosen by typing in the picker with all emoji. */
    private fun MacrobenchmarkScope.messageMenu(text: BySelector) {
        device.hold(text)
        device.find(By.text("Copy text"))
        device.waitForIdle()
        device.tap(By.desc("More emoji"))
        device.find(By.text("Filter emoji"))
        device.waitForIdle()
        scrollList()
        device.type(By.clazz(EDIT_TEXT).hasDescendant(By.text("Filter emoji")), "rocket")
        device.tap(By.text("rocket").clazz(TEXT_VIEW))
        device.waitUntilGone(SHEET)
        device.waitForIdle()
    }

    /** The image named [image] in the media viewer: other media by a swipe and by the filmstrip, and a zoom. */
    private fun MacrobenchmarkScope.mediaViewer(image: BySelector) {
        device.tap(image)
        device.find(FILMSTRIP)
        device.waitForIdle()
        val (x, y) = device.displayWidth / 2 to device.displayHeight / 2
        device.swipe(x / 2, y, x * 3 / 2, y, 10)
        device.waitForIdle()
        device.find(FILMSTRIP).swipe(Direction.RIGHT, 0.5f)
        device.waitForIdle()
        repeat(2) {
            repeat(2) { device.click(x, y) }
            device.waitForIdle()
        }
        backTo(TEXT_BOX)
        device.waitForIdle()
    }

    /** Suggestions, the tray and the emoji panel of the message box, then a message sent to the local server. */
    private fun MacrobenchmarkScope.writeMessage() {
        device.tap(By.textStartsWith("Message #"))
        // A poll has a text field too.
        val box = By.clazz(EDIT_TEXT).focused(true)
        for ((typed, suggested) in listOf("@andr" to "android-team", "#rand" to "random", ":rocke" to "rocket")) {
            device.type(box, typed)
            device.tap(By.clazz(TEXT_VIEW).text(suggested))
            device.waitForIdle()
        }
        device.type(box, "Profile run")
        device.tap(TEXT_BOX)
        device.find(By.text("Photos"))
        device.tap(By.text("Format"))
        device.find(By.text("Bold"))
        device.waitForIdle()
        device.tap(By.desc("Add emoji"))
        device.find(By.desc("Find an emoji"))
        device.waitForIdle()
        device.tap(By.desc("Close emoji"))
        device.tap(By.desc("Send"))
        device.find(By.clazz(TEXT_VIEW).text("Profile run"))
        device.waitForIdle()
    }

    /** Flings the largest scrollable list on screen, towards older content for [Direction.UP]. */
    private fun MacrobenchmarkScope.scrollList(direction: Direction = Direction.DOWN) {
        onceSteady {
            val list = list()
            list.setGestureMargin(device.displayWidth / 10)
            list.fling(direction)
        }
        device.waitForIdle()
    }

    private fun MacrobenchmarkScope.list(): UiObject2 {
        device.find(By.scrollable(true))
        return device.findObjects(By.scrollable(true))
            // The pager around a channel's topics and feed scrolls too, but sideways, and is taller than the list in it.
            .filterNot { outer ->
                outer.findObjects(By.scrollable(true)).any { it != outer && it.visibleBounds.height() > outer.visibleBounds.height() / 2 }
            }
            .maxBy { it.visibleBounds.height() }
    }

    /** Brings a row of the largest list on screen into sight. The list is searched from its top if it isn't. */
    private fun MacrobenchmarkScope.showRow(selector: BySelector) {
        if (device.wait(Until.hasObject(selector), 3_000)) return
        scrollList(Direction.UP)
        repeat(8) {
            if (device.hasObject(selector)) return
            onceSteady {
                val list = list()
                list.setGestureMargin(device.displayWidth / 5)
                list.scroll(Direction.DOWN, 0.5f)
            }
            device.waitForIdle()
        }
        device.find(selector)
    }

    private fun MacrobenchmarkScope.tapRow(selector: BySelector) {
        showRow(selector)
        device.tap(selector)
    }

    private fun MacrobenchmarkScope.holdRow(selector: BySelector) {
        showRow(selector)
        device.hold(selector)
    }

    /**
     * To the end of a topic, where [newest] is. It opens at its first unread message, which can be its oldest. The button
     * that goes to the next one goes to the newest when held.
     */
    private fun MacrobenchmarkScope.jumpToNewest(newest: BySelector) {
        repeat(5) {
            device.waitForIdle()
            if (device.wait(Until.hasObject(newest), 1_000)) return device.waitUntilStill(newest)
            when {
                device.hasObject(NEXT_UNREAD) -> device.hold(NEXT_UNREAD)
                device.hasObject(NEWEST) -> device.tap(NEWEST)
                else -> scrollList()
            }
        }
        device.waitUntilStill(newest)
    }

    /** The bottom tab named [name]: the same words can head a section higher up. */
    private fun MacrobenchmarkScope.tab(name: String) {
        device.find(By.text(name))
        onceSteady { device.findObjects(By.text(name)).maxBy { it.visibleBounds.top }.click() }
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

    /** Presses Back, up to 3 times, until no sheet is left. What's behind a sheet can be found while it's still open. */
    private fun MacrobenchmarkScope.closeSheet() {
        repeat(3) {
            device.pressBack()
            if (device.wait(Until.gone(SHEET), 2_000)) return device.waitForIdle()
        }
        error("The sheet is still open")
    }

    /** While a list still scrolls, a finger only stops it. */
    private fun UiDevice.waitUntilStill(selector: BySelector) {
        var last: Rect? = null
        repeat(40) {
            var now: Rect? = null
            onceSteady { now = find(selector).visibleBounds }
            if (now == last) return
            last = now
            SystemClock.sleep(250)
        }
        error("Still moving: $selector")
    }

    private fun UiDevice.waitUntilGone(selector: BySelector) {
        check(wait(Until.gone(selector), TIMEOUT_MS)) { "Still on screen: $selector" }
    }

    private fun UiDevice.tap(selector: BySelector) = onceSteady { find(selector).click() }

    private fun UiDevice.hold(selector: BySelector) = onceSteady { find(selector).longClick() }

    private fun UiDevice.type(selector: BySelector, text: String) = onceSteady { find(selector).text = text }

    /** Something found can be drawn anew before it's used, for example when messages arrive. Then [use] runs again, 5 times at most. */
    private fun onceSteady(use: () -> Unit) {
        repeat(4) {
            try {
                return use()
            } catch (_: StaleObjectException) {
                SystemClock.sleep(200)
            }
        }
        use()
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
        const val TEXT_VIEW = "android.widget.TextView"

        // A tab label: only there once logged in and past the loading screen, and only on the tabs.
        val INBOX_LOADED: BySelector = By.text("Recent")

        /** Only the Channels tab has this button. */
        val CHANNELS_TAB: BySelector = By.desc("Browse channels")

        /** Only a channel's list of topics has this button. */
        val TOPICS: BySelector = By.desc("New topic")

        /** In the text box, whether it's in use or not: a conversation is open. */
        val TEXT_BOX: BySelector = By.desc("Tools")
        val SHEET: BySelector = By.desc("Drag handle")
        val FILMSTRIP: BySelector = By.desc("Thumbnails")
        val NEXT_UNREAD: BySelector = By.desc(Pattern.compile("\\d+ unread messages? below, go to .*"))
        val NEWEST: BySelector = By.desc("Jump to the newest message")
        const val TIMEOUT_MS = 10_000L
        const val LOGIN_TIMEOUT_MS = 60_000L
    }
}
