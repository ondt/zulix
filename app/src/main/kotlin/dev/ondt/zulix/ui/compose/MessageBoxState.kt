package dev.ondt.zulix.ui.compose

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.components.TimeChoice

/** How a message box shows, apart from what's written in it. A view model holds it, so it stays as the screen turns. */
@Stable
class MessageBoxState {
    /** What's in the keyboard's place. */
    var panel by mutableStateOf<Panel?>(null)
        private set

    /** Whether the panel went away for the keyboard. */
    internal var isOpeningKeyboard = false
        private set

    var tab by mutableStateOf(ToolTab.ADD)

    /** Over the whole screen. */
    var isExpanded by mutableStateOf(false)

    /** The message as it will look, in place of its text. */
    var preview by mutableStateOf<ServerContent<MessageContent>?>(null)

    /** The field that finds an emoji has the keyboard. */
    internal var isFindingEmoji by mutableStateOf(false)

    /** Suggestions show for what's right before the cursor even though nothing of it is typed yet: see [findQuery]. */
    internal var asksToGoOn by mutableStateOf(false)

    /** The poll or to-do list being written, until it's in the text. */
    internal var form by mutableStateOf<WidgetForm?>(null)

    /** The time for the text being picked. */
    internal val time = TimeChoice()

    /** What was typed for that time and is replaced by it. Null when it's added where the cursor is. */
    internal var timeQuery by mutableStateOf<Query?>(null)

    /** Your snippets, while they're open. */
    internal var snippets by mutableStateOf<SnippetPicker?>(null)

    /** The GIFs to choose from, while they're open. */
    internal var gifs by mutableStateOf<GifPicker?>(null)

    /** The time to send the message at being chosen, or the server being asked for it. Until it has answered, nothing can be sent. */
    internal var schedule by mutableStateOf<ScheduleForm?>(null)

    /** Another text comes into the box. */
    internal fun leaveSchedule() {
        val form = schedule ?: return
        form.close()
        if (!form.isRunning) schedule = null
    }

    /** Something of the box is open besides the text. */
    internal val isInUse: Boolean
        get() = panel != null || isExpanded || preview != null || form != null || time.step != null || snippets != null ||
            gifs != null || schedule != null

    fun open(panel: Panel, tab: ToolTab = this.tab) {
        this.tab = tab
        this.panel = panel
    }

    fun close(toKeyboard: Boolean = false) {
        isOpeningKeyboard = toKeyboard
        panel = null
    }

    /** Back to the text in a small box. */
    fun shrink() {
        isExpanded = false
        preview = null
    }

    /** Back to a box with nothing open. */
    fun collapse() {
        close()
        shrink()
    }
}
