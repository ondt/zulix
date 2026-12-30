package dev.ondt.zulix.ui.feed

import android.content.ClipData
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canDelete
import dev.ondt.zulix.core.session.canEditContent
import dev.ondt.zulix.core.session.canMove
import dev.ondt.zulix.core.session.canReport
import dev.ondt.zulix.core.session.canToggleLinkPreviews
import dev.ondt.zulix.core.session.canViewEditHistory
import dev.ondt.zulix.core.session.canViewReadReceipts
import dev.ondt.zulix.core.session.canWriteIn
import dev.ondt.zulix.data.DebugOption
import dev.ondt.zulix.data.DebugSettings
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.linkClip
import dev.ondt.zulix.ui.compose.SendToForm
import dev.ondt.zulix.ui.compose.SendToSheet
import dev.ondt.zulix.ui.content.MessageLength
import dev.ondt.zulix.ui.history.editHistory
import dev.ondt.zulix.ui.history.editHistoryAction
import dev.ondt.zulix.ui.move.moveMessages
import dev.ondt.zulix.ui.toMessage
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

/**
 * Everything the menu of a message can do, in the menu's order, which is the web app's
 * (web/templates/popovers/message_actions_popover.hbs at 13.5). What the web app has elsewhere or
 * not at all (Reply here, Open conversation, Star, View reactions, Copy text, Share) has a place of its own.
 * [MessageActionsSheet] shows the ones chosen in Settings as tiles and the rest as a list, and Settings offers all but the debug one as
 * tiles, so an action is here only once it works.
 *
 * To add one:
 * 1. Add an entry at its place in the full order: reply, open_conversation, quote, forward; edit, move, delete, report;
 *    star; mark_unread, remind, link_previews, collapse; view_source, reactions, read_receipts, edit_history,
 *    copy_link; copy_text, share, select_text, select. Its [id] is what Settings saves, so it never changes.
 * 2. Port its condition from get_actions_popover_content_context (web/src/popover_menus_data.ts)
 *    as [isShown]. An action that shows as one of two (Star and Unstar) picks with [lookFor].
 * 3. Say what it does in [run], and in [hold] if a long press does something else, with what
 *    [MessageActionScope] offers. A form or a list is a sheet and goes through [MessageActionScope.show],
 *    a question is a dialog, through [MessageActionScope.askOver], or [MessageActionScope.ask] if it covers the whole screen.
 */
enum class MessageAction(
    val id: String,
    val group: Group,
    /** How Settings shows it, and the menu too unless [lookFor] says otherwise. */
    val look: Look,
    val lookFor: MessageActionTarget.() -> Look = { look },
    /** Drawn in red. It should ask before it does anything. */
    val isDestructive: Boolean = false,
    val isShown: MessageActionTarget.() -> Boolean = { true },
    val hold: Hold? = null,
    val run: suspend MessageActionScope.() -> Unit,
) {
    /** The web app has it as a click on the message. In a conversation, the text box goes there anyway. */
    REPLY(
        "reply",
        Group.REPLY,
        Look(R.string.action_reply, R.drawable.ic_symbol_reply, R.string.notification_reply),
        isShown = { !isInConversation && realm.canWriteIn(message.conversation) },
        run = { viewModel.writing.reply(message.conversation, message.id) },
    ),

    /** The web app has it as a click on the bar above the messages. */
    OPEN_CONVERSATION(
        "open_conversation",
        Group.REPLY,
        Look(R.string.action_open_conversation, R.drawable.ic_symbol_forum, R.string.action_open_conversation_short),
        isShown = { !isInConversation },
        run = { openConversation() },
    ),

    QUOTE(
        "quote",
        Group.REPLY,
        Look(R.string.action_quote, R.drawable.ic_symbol_format_quote, R.string.action_quote_short),
        hold = Hold(R.string.action_quote_part, isShown = { canSelectText }) {
            val message = message
            val text = text
            val realm = realm
            val writing = viewModel.writing
            show { dismiss ->
                SelectTextSheet(message, text, realm, { writing.quote(message, it) }, onForward = null, dismiss)
            }
        },
        run = { viewModel.writing.quote(message) },
    ),

    FORWARD(
        "forward",
        Group.REPLY,
        Look(R.string.action_forward, R.drawable.ic_symbol_chat_paste_go, R.string.action_forward_short),
        run = {
            val realm = realm
            val form = viewModel.writing.forward(message)
            val viewModel = viewModel
            show { ForwardSheet(form, viewModel, realm, it) }
        },
    ),

    EDIT(
        "edit",
        Group.CHANGE,
        Look(R.string.action_edit, R.drawable.ic_symbol_edit_square, R.string.action_edit_short),
        isShown = { realm.canEditContent(message, now) },
        run = {
            // The menu may have been open for a while. The web app allows 5 seconds, then shows the source.
            if (!realm.canEditContent(message, Instant.now(), grace = 5.seconds)) {
                VIEW_SOURCE.run(this)
            } else {
                viewModel.edit(message)
                if (viewModel.conversation != message.conversation) {
                    open(Screen.Feed(Narrow.InConversation(message.conversation), message.id))
                }
            }
        },
    ),

    MOVE(
        "move",
        Group.CHANGE,
        Look(R.string.action_move, R.drawable.ic_symbol_sync_alt, R.string.action_move_short),
        isShown = { realm.canMove(message, now) },
        run = { message.moveMessages(viewModel.narrow)?.let { open(it) } },
    ),

    DELETE(
        "delete",
        Group.CHANGE,
        Look(R.string.action_delete, R.drawable.ic_symbol_delete, R.string.delete),
        isDestructive = true,
        isShown = { realm.canDelete(message, now) },
        run = {
            val (message, viewModel) = message to viewModel
            val request = viewModel.dialogRequest(R.string.delete_message_failed)
            val pressed = pressed
            askOver { DeleteMessageDialog(message, request, viewModel, onDeleted = { pressed.isDone = true }, it) }
        },
    ),

    REPORT(
        "report",
        Group.CHANGE,
        Look(R.string.action_report, R.drawable.ic_symbol_flag, R.string.action_report_short),
        isShown = { realm.canReport },
        run = {
            val viewModel = viewModel
            val report = MessageReport(message, viewModel.dialogRequest(R.string.unseen_report))
            ask { ReportMessageDialog(report, viewModel, it) }
        },
    ),

    STAR(
        "star",
        Group.STAR,
        Look(R.string.action_star, R.drawable.ic_symbol_star),
        lookFor = { if (message.isStarred) Look(R.string.action_unstar, R.drawable.ic_symbol_star_selected, isOn = true) else STAR.look },
        run = { viewModel.setStarred(message, !message.isStarred) },
    ),

    MARK_UNREAD(
        "mark_unread",
        Group.LATER,
        Look(R.string.action_mark_unread, R.drawable.ic_symbol_mark_chat_unread, R.string.action_mark_unread_short),
        isShown = { message.canMarkUnread(realm) },
        run = { viewModel.markUnreadFrom(message) },
    ),

    REMIND(
        "remind",
        Group.LATER,
        Look(R.string.action_remind, R.drawable.ic_symbol_alarm, R.string.action_remind_short),
        run = {
            val viewModel = viewModel
            val form = ReminderForm(message, viewModel.dialogRequest(R.string.unseen_remind), viewModel.forms)
            val maxNoteLength = realm.messageRules.maxReminderNoteLength
            show { RemindSheet(form, maxNoteLength, viewModel, it) }
        },
    ),

    LINK_PREVIEWS(
        "link_previews",
        Group.LATER,
        Look(R.string.action_hide_previews, R.drawable.ic_symbol_visibility_off, R.string.action_hide_previews_short),
        lookFor = {
            if (message.hidesLinkPreviews) {
                Look(R.string.action_show_previews, R.drawable.ic_symbol_visibility, R.string.action_show_previews_short)
            } else {
                LINK_PREVIEWS.look
            }
        },
        isShown = { !isHidden && canToggleLinkPreviews(message) },
        run = {
            viewModel.setLinkPreviewsHidden(message, !message.hidesLinkPreviews)
        },
    ),

    /**
     * Like the web app's toggle_collapse (condense.ts), it shows a message that's cut short, whether
     * it's collapsed or only long. A collapsed one is then as long as it was before.
     */
    COLLAPSE(
        "collapse",
        Group.LATER,
        Look(R.string.action_collapse, R.drawable.ic_symbol_unfold_less, R.string.action_collapse_short),
        lookFor = {
            if (message.isCollapsed || isCutShort) {
                Look(R.string.action_expand, R.drawable.ic_symbol_unfold_more, R.string.action_expand_short)
            } else {
                COLLAPSE.look
            }
        },
        // The web app has no look for a collapsed /me message.
        isShown = { !message.isMeMessage && !isHidden },
        run = {
            when {
                message.isCollapsed -> viewModel.setCollapsed(message, false)
                length.isCutShort -> length.showAll()
                else -> viewModel.setCollapsed(message, true)
            }
        },
    ),

    VIEW_SOURCE(
        "view_source",
        Group.DETAILS,
        Look(R.string.action_view_source, R.drawable.ic_symbol_contract, R.string.action_view_source_short),
        isShown = { !realm.canEditContent(message, now) },
        run = {
            val source = viewModel.source(message)
            show { dismiss -> SourceSheet(source, ::copy, dismiss) }
        },
    ),

    /** The web app has it as the tooltip of a reaction. It shows with the pills, so not for a muted sender's hidden message. */
    REACTIONS(
        "reactions",
        Group.DETAILS,
        Look(R.string.action_reactions, R.drawable.ic_symbol_sentiment_satisfied, R.string.reactions),
        isShown = { !isHidden && message.reactions.isNotEmpty() },
        run = {
            val (messageId, viewModel) = message.id to viewModel
            // The last one may have gone since the menu opened. Then the menu only closes.
            if (viewModel.uiState.value?.reactedMessage(messageId) != null) {
                show { dismiss -> ReactorsSheet(messageId, held = null, viewModel, dismiss) }
            }
        },
    ),

    READ_RECEIPTS(
        "read_receipts",
        Group.DETAILS,
        Look(R.string.action_read_receipts, R.drawable.ic_symbol_done_all, R.string.read_receipts),
        isShown = { realm.canViewReadReceipts },
        run = {
            val readers = viewModel.readReceipts(message)
            show { dismiss -> ReadReceiptsSheet(message, realm, readers, dismiss) }
        },
    ),

    EDIT_HISTORY(
        "edit_history",
        Group.DETAILS,
        Look(R.string.action_edit_history, R.drawable.ic_symbol_history_toggle_off, R.string.action_edit_history_short),
        lookFor = { Look(editHistoryAction(message, realm), R.drawable.ic_symbol_history_toggle_off, R.string.action_edit_history_short) },
        isShown = { realm.canViewEditHistory(message) },
        run = { open(message.editHistory()) },
    ),

    COPY_LINK(
        "copy_link",
        Group.DETAILS,
        Look(R.string.action_copy_link, R.drawable.ic_symbol_link, R.string.action_copy_link_short),
        run = { copyLink(viewModel.link(message)) },
    ),

    COPY_TEXT(
        "copy_text",
        Group.TEXT,
        Look(R.string.action_copy, R.drawable.ic_symbol_content_copy),
        isShown = { !isHidden },
        run = { copy(text) },
    ),

    // Not in the web app. The link is for those who can open it.
    SHARE(
        "share",
        Group.TEXT,
        Look(R.string.action_share, R.drawable.ic_symbol_share, R.string.action_share_short),
        isShown = { !isHidden },
        run = { share(text + "\n\n" + viewModel.link(message)) },
    ),

    // Not in the web app, where you select with the mouse.
    SELECT_TEXT(
        "select_text",
        Group.TEXT,
        Look(R.string.action_select_text, R.drawable.ic_symbol_text_select_start),
        isShown = { canSelectText },
        run = {
            val message = message
            val text = text
            val realm = realm
            val writing = viewModel.writing
            val viewModel = viewModel
            var forwarded by mutableStateOf<SendToForm?>(null)
            show { dismiss ->
                SelectTextSheet(
                    message,
                    text,
                    realm,
                    { writing.quote(message, it) },
                    onForward = { forwarded = writing.forward(message, it) },
                    dismiss,
                ) { forwarded?.let { form -> ForwardSheet(form, viewModel, realm) { forwarded = null } } }
            }
        },
    ),

    // In place of the web app's selection with the mouse across messages.
    SELECT(
        "select",
        Group.TEXT,
        Look(R.string.action_select, R.drawable.ic_symbol_select_check_box, R.string.action_select_short),
        isShown = { !isHidden },
        run = { viewModel.selected.toggle(message) },
    ),

    MESSAGE_DETAILS(
        "message_details",
        Group.DEBUG,
        Look(R.string.action_message_details, R.drawable.ic_symbol_info),
        isShown = { DebugOption.MESSAGE_DETAILS in debugOptions },
        run = {
            val (message, viewModel) = message to viewModel
            show { dismiss -> MessageDetailsSheet(message, viewModel::saved, ::copy, dismiss) }
        },
    ),

    TEST_NOTIFICATION(
        "test_notification",
        Group.DEBUG,
        Look(R.string.action_test_notification, R.drawable.ic_symbol_bug_report),
        isShown = { DebugOption.TEST_NOTIFICATION in debugOptions },
        run = { viewModel.showTestNotification(message) },
    ),
    ;

    /** What belongs together in the list: see [inGroups]. */
    enum class Group {
        REPLY,
        CHANGE,
        STAR,
        LATER,
        DETAILS,
        TEXT,

        /** Each shows only with its [DebugOption] on, and is never a tile. */
        DEBUG,
    }

    /** [short] is for a tile, which has room for about two words. What [isOn], and would be turned off, has another color and shape there. */
    class Look(
        @param:StringRes val label: Int,
        @param:DrawableRes val icon: Int,
        @param:StringRes val short: Int = label,
        val isOn: Boolean = false,
    )

    /** What a long press does, by the name [label]. */
    class Hold(
        @param:StringRes val label: Int,
        val isShown: MessageActionTarget.() -> Boolean,
        val run: suspend MessageActionScope.() -> Unit,
    )

    companion object {
        /** What fits in one row on a phone 360 dp wide. */
        const val MAX_TILES = 4

        /** What Settings offers as tiles. */
        val choosable = entries.filter { it.group != Group.DEBUG }

        val defaultTiles = listOf(QUOTE, COPY_TEXT, STAR, MARK_UNREAD)
    }
}

/** Asks where a message goes with the channels and people as they are now, or as they [were] when the menu opened. */
@Composable
private fun ForwardSheet(form: SendToForm, viewModel: FeedViewModel, were: RealmState, onDismiss: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    SendToSheet(form, state?.realm ?: were, onDismiss = onDismiss)
}

/** What decides whether an action is shown, and as what. */
class MessageActionTarget(
    val message: Message,
    val realm: RealmState,
    /** For the time limits in the organization's rules, as in [dev.ondt.zulix.core.session.canDelete]. */
    val now: Instant,
    /** Whether it's a long message with the rest of it behind "Show more". */
    val isCutShort: Boolean,
    /** What's turned on in Settings, under Debug. */
    val debugOptions: DebugSettings,
    /** Whether it's from someone you muted, and not revealed. */
    val isHidden: Boolean = false,
    /** Whether the feed has nothing but its conversation. */
    val isInConversation: Boolean = true,
) {
    val canSelectText: Boolean get() = !isHidden && message.hasSelectableText

    val canReact: Boolean get() = realm.canReact(message, isHidden)
}

/**
 * The web app's should_display_add_reaction_option, but for its hover button, which a phone hasn't
 * got. A channel you can't see counts as archived. [isHidden]: whether it's from someone you muted, and not revealed.
 */
internal fun RealmState.canReact(message: Message, isHidden: Boolean): Boolean {
    val conversation = message.conversation
    return !message.isMeMessage && !isHidden &&
        (conversation !is Conversation.Topic || channel(conversation.channelId)?.isArchived == false)
}

/** What an action works with. It runs at once, while the menu closes or goes to what the action shows. */
class MessageActionScope(
    val message: Message,
    val realm: RealmState,
    /** The message as plain text. */
    val text: String,
    val viewModel: FeedViewModel,
    val pressed: PressedMessage,
    private val clipboard: Clipboard,
    /** Asks which app gets a text. */
    val share: (String) -> Unit,
    private val onOpen: (Screen) -> Unit,
    /** Something a search found is being opened. */
    private val onFoundOpened: () -> Unit,
    private val onAsk: (@Composable (dismiss: () -> Unit) -> Unit) -> Unit,
) {
    /** How much of it the feed shows. */
    val length: MessageLength get() = pressed.length

    suspend fun copyLink(link: String) =
        clipboard.setClipEntry(ClipEntry(linkClip(link, viewModel.realmUrl, realm.selfUserId, realm.emptyTopicName, realm::channel)))

    suspend fun copy(text: String) = clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, text)))

    /** Opens [screen], with the menu leaving meanwhile. */
    fun open(screen: Screen) {
        pressed.leave()
        onOpen(screen)
    }

    /** Opens the message in its conversation, at the same height on the screen, as a tap on its bar in the feed does. */
    fun openConversation() {
        onFoundOpened()
        open(message.conversation.toMessage(message.id, pressed.place()))
    }

    /**
     * Goes from the menu to a sheet, as a step, until it calls dismiss. Call it before anything the action waits for. The
     * sheet stays as the screen turns, so make its state outside [content] or save it, and don't let [content] use this
     * scope, which belongs to the screen as it was.
     */
    fun show(content: @Composable (dismiss: () -> Unit) -> Unit) = pressed.show(content)

    /**
     * Shows a dialog over the menu, which stays under it until [PressedMessage.isDone]. What holds for [show] holds for its
     * [content].
     */
    fun askOver(content: @Composable (dismiss: () -> Unit) -> Unit) {
        pressed.question = content
    }

    /** Shows a dialog over the feed, until it calls dismiss, while the menu closes. What holds for [show] holds for its [content]. */
    fun ask(content: @Composable (dismiss: () -> Unit) -> Unit) = onAsk(content)
}

/** The groups of rows these make in the menu. A row that would be alone joins the group before it, or the first one the next. */
internal fun List<MessageAction>.inGroups(): List<List<MessageAction>> = groupBy { it.group }.values.fold(emptyList()) { groups, group ->
    val last = groups.lastOrNull()
    if (last != null && (last.size == 1 || group.size == 1)) groups.dropLast(1) + listOf(last + group) else groups + listOf(group)
}
