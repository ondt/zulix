package dev.ondt.zulix.ui.compose

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.ZeroCornerSize
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.EmojiSupportMatch
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastForEach
import androidx.compose.ui.util.fastForEachIndexed
import androidx.compose.ui.util.lerp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.compose.Format
import dev.ondt.zulix.core.compose.format
import dev.ondt.zulix.core.compose.hasListItem
import dev.ondt.zulix.core.compose.indent
import dev.ondt.zulix.core.compose.isCodeInline
import dev.ondt.zulix.core.compose.newLineInList
import dev.ondt.zulix.core.compose.timeMarkdown
import dev.ondt.zulix.core.compose.typedTime
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.AttachedFile
import dev.ondt.zulix.data.DebugOption
import dev.ondt.zulix.data.FileSource
import dev.ondt.zulix.data.LocalDebugOptions
import dev.ondt.zulix.ui.BuiltInParts
import dev.ondt.zulix.ui.InPartsWhileThere
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.BackBeforeKeyboard
import dev.ondt.zulix.ui.components.BackspaceInterceptor
import dev.ondt.zulix.ui.components.DateTimePicker
import dev.ondt.zulix.ui.components.LoadingSpinner
import dev.ondt.zulix.ui.components.LocalKeyboardTurn
import dev.ondt.zulix.ui.components.OnOffIconButton
import dev.ondt.zulix.ui.components.PartVisibility
import dev.ondt.zulix.ui.components.SteadyMotion
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.TooSoon
import dev.ondt.zulix.ui.components.backBeforeKeyboard
import dev.ondt.zulix.ui.components.beforeTap
import dev.ondt.zulix.ui.components.cursorBrush
import dev.ondt.zulix.ui.components.pillFieldColor
import dev.ondt.zulix.ui.components.rememberHeldName
import dev.ondt.zulix.ui.feed.EmojiChoices
import dev.ondt.zulix.ui.feed.EmojiPickerAbove
import dev.ondt.zulix.ui.feed.EmojiPickerSheet
import dev.ondt.zulix.ui.feed.cutPickerHeight
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

/** Where the tray's tiles can take you. */
enum class BoxPage { DRAFTS, SCHEDULED, HELP }

/** What a message box is used for, and what it needs for that. */
class MessageBoxUse(
    /** For TalkBack. */
    val label: String,
    val placeholder: AnnotatedString,
    /** Over the text of an expanded box: the conversation it goes to. */
    val title: @Composable () -> Unit,
    /** Whether that can be done with the text now. If not, the box says why from then on, or asks first. */
    val isReadyTo: (Purpose) -> Boolean,
    val onSend: () -> Unit,
    val isSendable: Boolean,
    /** Why Send doesn't work yet, for TalkBack. Null if it does. */
    val waitsFor: String? = null,
    val drafts: Int,
    /** The text can't be changed now. */
    val isReadOnly: Boolean = false,
    /** Changing a message you sent. Null while writing a new one. */
    val sendIcon: (@Composable () -> Unit)? = null,
    val onPreview: () -> Unit,
    val onOpen: (BoxPage) -> Unit,
    /** Asks when to send the text. Null where it can't be sent later. */
    val onSchedule: (() -> Unit)? = null,
    /** Asks where the text goes. Null for one that stays where it is. */
    val onSendTo: (() -> Unit)? = null,
    /** Keeps the text as a draft and starts a new message. Null where there's none to keep. */
    val onStartNew: (() -> Unit)?,
    /** Schedules the text for a time that's known. Null where it can't be sent later. */
    val onScheduleFor: ((Instant) -> Unit)? = null,
) {
    /** What the box's button does. */
    val purpose get() = if (sendIcon == null) Purpose.SEND else Purpose.SAVE
}

/**
 * The box to write a message in: a pill with the text, and in the keyboard's place a tray of tools or
 * emoji. It can also take the whole screen. The text field stays the same one in every size and behind the preview,
 * so that what's selected, the keyboard and what can be undone stay too.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun MessageBox(
    message: MessageText,
    use: MessageBoxUse,
    state: MessageBoxState,
    account: AccountKey,
    settings: ComposeSettings,
    tools: Map<ToolTab, List<Tool>>,
    entersSend: Boolean,
    realm: RealmState,
    suggestions: SuggestionData,
    checks: MessageChecks,
    emoji: EmojiChoices,
    focus: FocusRequester,
    onAddFiles: (List<FileSource>) -> Unit,
    onFindGif: () -> Unit,
    newForm: (Widget) -> WidgetForm,
    onCall: (isVoice: Boolean) -> Unit,
    /** You, rather than the app, changed the text, which is or is about to be blank or not. */
    onWritten: (isBlank: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    /** Above the pill. */
    header: @Composable () -> Unit = {},
) {
    val text = message.field
    val room = rememberKeyboardRoom(state, settings)
    val keyboard = LocalSoftwareKeyboardController.current
    val keyboardTurn = LocalKeyboardTurn.current
    val window = LocalWindowInfo.current
    val density = LocalDensity.current
    val isShort = isShortWindow()
    val navigationBar = with(LocalDensity.current) { room.navigationBar().toDp() }
    val expansion = state.expansion
    // What the box is laid out for, which is still the old one at the start of the way.
    val isExpanded = expansion.hasPage
    val left = realm.charactersLeft(message.markdown)
    val isSendable = use.isSendable && left >= 0
    val isPreviewing = state.preview != null
    val turn = rememberPreviewTurn(state.preview)
    val roomAbove = remember { RoomAbove() }
    val leastPicker = with(density) { LeastPicker.roundToPx() }

    fun hasRoomForPicker() = roomAbove.height - room.fullHeight() >= leastPicker
    val suggesting = rememberSuggesting(message, state, realm, suggestions) { hasRoomForPicker().also { if (it) emoji.renew() } }
    val canSuggest = !use.isReadOnly && !isPreviewing && state.finding == null
    val typedEmoji = suggesting.inPicker.takeIf { canSuggest }
    val addsSpace = DebugOption.SPACE_AFTER_EMOJI in LocalDebugOptions.current
    var lines by remember { mutableIntStateOf(1) }
    var asksForLink by remember { mutableStateOf(false) }
    var showsEmojiSheet by remember { mutableStateOf(false) }
    // What was typed for the emoji from that sheet.
    var sheetQuery by remember { mutableStateOf<Query?>(null) }
    // The focus comes back to the text without opening the keyboard.
    var staysClosed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var openMenuOf by remember { mutableStateOf<Char?>(null) }
    // Typing goes on beside the menu, and may delete its file.
    LaunchedEffect(message.marked) { if (message.marked != openMenuOf) openMenuOf = null }
    var renamed by remember { mutableStateOf<AttachedFile?>(null) }
    val waitsFor = whyNotSendable(message) ?: use.waitsFor
    val emojiNames = remember(suggestions, realm.customEmoji, suggestions.hasEmoji) { suggestions.emojiNames(realm) }
    LaunchedEffect(message, emojiNames) { message.knowEmoji(emojiNames) }
    LaunchedEffect(message, suggestions) {
        snapshotFlow { ':' in text.text }.first { it }
        suggestions.loadEmoji()
    }

    /** With something else than the keyboard, which [WritingHelp] hears. */
    fun written() = onWritten(text.text.isBlank())

    fun openKeyboard() {
        staysClosed = false
        focus.requestFocus()
        keyboard?.show()
    }

    /** The message is as it was, with the keyboard as it is, or without it where something else [takesItsPlace]. */
    fun stopFinding(takesItsPlace: Boolean = false) {
        // What's typed for it stays, as it's in the message.
        if (typedEmoji != null) suggesting.close()
        val finding = state.finding ?: return
        finding.restoreSelection()
        // At once, as the next key is for the message. That opens the keyboard again if it's on its way out.
        if (room.hasKeyboard && !takesItsPlace) focus.requestFocus() else staysClosed = true
        state.finding = null
    }

    /** The tray takes the keyboard's place. That stays until the tray is there. */
    fun openTray(tab: ToolTab = state.tab) {
        state.openTray(tab)
        scope.launch {
            snapshotFlow { !state.hasTray || (room.hasTray && room.tray.isShown) }.first { it }
            if (state.hasTray) keyboard?.hide()
        }
    }

    fun toggleTray() {
        stopFinding(takesItsPlace = true)
        if (state.hasTray) {
            state.closeTray(toKeyboard = true)
            openKeyboard()
        } else {
            openTray()
        }
    }

    fun findEmoji() {
        if (state.finding != null || typedEmoji != null) return stopFinding()
        val query = suggesting.emojiQuery()
        if (query != null && hasRoomForPicker()) {
            if (suggesting.moveToPicker()) return emoji.renew()
            // It opens for the colon in a moment.
            if (query.text.isEmpty() && suggestions.hasEmoji) return
        }
        if (query != null) suggesting.close()
        emoji.renew()
        // Where the keyboard leaves no room, it's the sheet that reactions have.
        if (!hasRoomForPicker()) {
            sheetQuery = query
            showsEmojiSheet = true
            return
        }
        state.closeTray(toKeyboard = true)
        state.finding = EmojiFinding(message)
    }

    fun pickEmoji(it: Emoji) {
        if (typedEmoji != null) {
            val query = suggesting.emojiQuery() ?: return
            message.insertEmoji(it, addsSpace, query.start, query.end)
            return written()
        }
        val selection = state.finding?.selection ?: return
        message.insertEmoji(it, addsSpace, selection.min, selection.max)
        written()
        stopFinding()
    }

    fun enterEmoji() {
        val finding = state.finding ?: return
        val typed = finding.field.text.toString()
        if (typed.isNotBlank()) emoji.sections.value?.find(typed)?.getOrNull(finding.mark.index)?.let(::pickEmoji)
    }

    fun send() {
        if (!isSendable || !realm.isComplete(message)) return
        if (!use.isReadyTo(use.purpose)) return
        stopFinding()
        use.onSend()
    }

    // The keyboard comes back after choosing files or the preview only if it or the tray was there.
    var returnsToKeyboard by rememberSaveable { mutableStateOf(false) }
    val pickers = rememberFilePickers(message) { files ->
        onAddFiles(files)
        if (returnsToKeyboard) openKeyboard()
    }

    fun pick(open: () -> Unit) {
        returnsToKeyboard = room.hasKeyboard || state.hasTray
        state.closeTray()
        open()
    }

    fun openForm(widget: Widget) {
        if (state.form?.widget != widget) state.form = newForm(widget)
    }

    fun pickTime(query: Query?) {
        state.timeQuery = query
        state.time.start()
    }

    fun pickSuggestion(query: Query, it: Suggestion) {
        val widget = ((it as? Suggestion.Do)?.command)?.widget
        if (it == Suggestion.Time) {
            pickTime(query)
        } else if (widget != null && use.sendIcon == null && text.text.substring(query.end).isBlank()) {
            openForm(widget)
        } else {
            if (it is Suggestion.AnEmoji) {
                message.insertEmoji(it.emoji, addsSpace, query.start, query.end)
            } else {
                text.complete(query, it)
            }
            written()
            checks.onPicked(message, it)
            state.asksToGoOn = it is Suggestion.InChannel
        }
    }

    /** Whether Enter has something else to do here than what it does in a message. */
    fun hasUseForEnter() = canSuggest && (suggesting.marked() != null || suggesting.isAtLanguage)

    /** Takes the marked suggestion, or goes on to the code after its language. Returns whether there was either. */
    fun useEnter(): Boolean {
        if (!hasUseForEnter()) return false
        val marked = suggesting.marked()
        if (marked == null) text.goToCode() else pickSuggestion(marked.first, marked.second)
        message.pickedNow()
        return true
    }

    val canUpload = realm.uploadLimit > 0
    val hasGifs = realm.gifs.source != null
    val calls = realm.calls.provider
    val shownTools = remember(tools, canUpload, pickers.camera != null, hasGifs, calls) {
        tools.mapValues { (_, all) ->
            all.filter {
                when (it) {
                    Tool.CAMERA -> canUpload && pickers.camera != null
                    Tool.GIF -> hasGifs
                    Tool.VIDEO_CALL -> calls != null
                    Tool.VOICE_CALL -> calls?.hasVoice == true
                    else -> canUpload || !it.isFile
                }
            }
        }
    }

    fun use(tool: Tool) {
        // The tray is still on its way out as an edit is being saved.
        if (use.isReadOnly) return
        stopFinding(takesItsPlace = tool == Tool.PREVIEW)
        if (tool.format != null) {
            val before = text.writing
            val after = before.format(tool.format)
            text.write(after)
            written()
            val isNew = after.text.length > before.text.length + INLINE_CODE
            // For its language.
            val asksForLanguage = tool.format == Format.CODE && after.start == after.end && isNew
            if (asksForLanguage) state.asksToGoOn = true
            // A new block without its text, or without the spoiler's header, needs the keyboard next.
            val isBlock = tool.format == Format.QUOTE || tool.format == Format.MATH
            val waitsForText = asksForLanguage || (isNew && (tool.format == Format.SPOILER || (isBlock && before.start == before.end)))
            if (waitsForText && state.hasTray) {
                state.closeTray(toKeyboard = true)
                openKeyboard()
            }
            return
        }
        when (tool) {
            Tool.PHOTOS -> pick(pickers.photos)

            Tool.CAMERA -> pickers.camera?.let(::pick)

            Tool.FILES -> pick(pickers.files)

            Tool.LINK -> asksForLink = true

            Tool.TIME -> pickTime(null)

            Tool.SNIPPETS -> {
                state.closeTray()
                keyboard?.hide()
                state.snippets = SnippetPicker()
            }

            Tool.GIF -> {
                state.closeTray()
                keyboard?.hide()
                onFindGif()
            }

            Tool.VIDEO_CALL, Tool.VOICE_CALL -> {
                state.closeTray(toKeyboard = true)
                openKeyboard()
                onCall(tool == Tool.VOICE_CALL)
            }

            Tool.POLL -> openForm(Widget.POLL)

            Tool.TODO_LIST -> openForm(Widget.TODO_LIST)

            Tool.INDENT -> text.write(text.writing.indent(out = false))

            Tool.OUTDENT -> text.write(text.writing.indent(out = true))

            Tool.PREVIEW -> {
                returnsToKeyboard = room.hasKeyboard || state.hasTray
                state.closeTray()
                keyboard?.hide()
                use.onPreview()
            }

            Tool.NEW_MESSAGE -> {
                state.closeTray(toKeyboard = true)
                use.onStartNew?.invoke()
            }

            Tool.SCHEDULE -> if (isSendable) {
                state.closeTray()
                keyboard?.hide()
                if (realm.isComplete(message) && use.isReadyTo(Purpose.SCHEDULE)) use.onSchedule?.invoke()
            }

            Tool.SEND_TO -> {
                state.closeTray()
                keyboard?.hide()
                use.onSendTo?.invoke()
            }

            Tool.DRAFTS -> {
                state.closeTray()
                use.onOpen(BoxPage.DRAFTS)
            }

            Tool.SCHEDULED -> {
                state.closeTray()
                keyboard?.hide()
                use.onOpen(BoxPage.SCHEDULED)
            }

            Tool.ENTER_SENDS -> settings.setEnterSends(if (entersSend) EnterSends.OFF else EnterSends.ON)

            Tool.HELP -> {
                state.closeTray()
                keyboard?.hide()
                use.onOpen(BoxPage.HELP)
            }

            // Those with a format.
            else -> Unit
        }
    }

    BackHandler(state.isExpanded) { state.isExpanded = false }
    BackHandler(state.hasTray) { state.closeTray() }
    if (state.finding != null) BackBeforeKeyboard(::stopFinding)
    // A quote, for example. It must not come unseen.
    LaunchedEffect(message) { snapshotFlow { message.blocks }.drop(1).collect { if (state.finding != null) stopFinding() } }
    if (canSuggest) CloseBeforeKeyboard(suggesting)
    LaunchedEffect(staysClosed, state.finding == null) { if (staysClosed && state.finding == null) focus.requestFocus() }
    LaunchedEffect(room.hasKeyboard) { if (room.hasKeyboard) staysClosed = false }
    // Turned or left, the screen has the message again.
    DisposableEffect(state) { onDispose { state.finding = null } }
    // Nor do suggestions open again before anything is typed there.
    DisposableEffect(message) { onDispose { message.isTouched = false } }

    fun endPreview(toKeyboard: Boolean = returnsToKeyboard) {
        state.preview = null
        if (toKeyboard) openKeyboard()
    }
    BackHandler(isPreviewing) { endPreview() }
    if (isPreviewing) {
        // The text can still be written in until the preview is there, and with a keyboard that has keys also then.
        LaunchedEffect(text) {
            snapshotFlow { text.text.toString() }.drop(1).first()
            state.preview = null
        }
    }

    val opened = remember { Animatable(0f) }
    var last by remember { mutableStateOf<EmojiPicking?>(null) }
    val picking = state.finding ?: typedEmoji
    val finding = picking ?: last
    var pickerParts by remember { mutableStateOf(BuiltInParts()) }
    val motion = SteadyMotion.defaultSpatialSpec<Float>()
    LaunchedEffect(picking) {
        if (picking != null) {
            last = picking
            pickerParts.buildAndShow()
            opened.animateTo(1f, motion)
        } else {
            opened.animateTo(0f, motion)
            last = null
            pickerParts = BuiltInParts()
        }
    }
    val isFinding = picking != null
    // A second tap wasn't for what's going away, nor for what's behind it.
    val whileThere = if (isFinding) Modifier else Modifier.untouchable()

    val hasRow =
        rememberHasSelection(text) && room.hasKeyboard && !use.isReadOnly && !state.hasTray && !isExpanded
    val hasSendSmall =
        use.sendIcon != null || text.text.isNotBlank() || room.hasKeyboard || state.hasTray || isPreviewing ||
            Tool.CAMERA !in shownTools.getValue(ToolTab.ADD)
    val showsSend = hasSendSmall || isExpanded
    val typed = MaterialTheme.typography.bodyLarge.copy(
        color = MaterialTheme.colorScheme.onSurface,
        // A line is as high as the pill of a file in it.
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None, LineHeightStyle.Mode.PerLine),
        // EmojiCompat ignores the font that gives emoji their room.
        platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None),
    )
    val fill = if (left < 0) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        pillFieldColor(room.hasKeyboard || state.hasTray || isFinding || isPreviewing)
    }
    val pageFill = if (left < 0) fill else pillFieldColor(isActive = true)

    // Without the focus the field doesn't scroll to its cursor. A new state is at the end from its first frame.
    val scroll = rememberSaveable(message, message.blocks, saver = ScrollState.Saver) {
        ScrollState(if (message.blocks > 0) Int.MAX_VALUE else 0)
    }
    KeepScroll(scroll, expansion)
    val pillPlace = remember { PartPlace() }
    val barPlace = remember { PartPlace() }
    val statusBars = WindowInsets.statusBars
    val canExpand = !state.isExpanded && !use.isReadOnly && !isPreviewing
    val expandLabel = stringResource(R.string.compose_expand)

    val part = { opened.value.coerceIn(0f, 1f) }
    val surface = MaterialTheme.colorScheme.surface
    val colors = ZulixTheme.colors
    val heading = MaterialTheme.typography.titleSmall
    // As a sheet's.
    val corner = MaterialTheme.shapes.extraLarge.topStart

    BoxLayout(
        isExpanded = isExpanded,
        expansion = expansion,
        fadesSend = !hasSendSmall,
        isShort = isShort,
        turn = turn,
        lineHeight = { typed.lineHeight.toDp() },
        roomHeight = room::height,
        fullRoomHeight = room::fullHeight,
        navigationBar = room::navigationBar,
        statusBar = { statusBars.getTop(this) },
        opened = part,
        pickerHeight = { width, least, most -> cutPickerHeight(emoji.sections.value, width, least, most, heading) },
        corner = corner,
        above = roomAbove,
        // The page has a background of its own, as only a part of it may show.
        modifier = modifier.drawBehind { if (!isExpanded) drawRect(surface) }.dragsBox(
            expansion,
            startsAt = {
                when {
                    canExpand && it in pillPlace.bounds && !scroll.canScrollForward -> BoxDrag.UP
                    state.isExpanded && it in barPlace.bounds -> BoxDrag.DOWN
                    else -> null
                }
            },
        ),
        header = header,
        topBar = {
            if (isExpanded && isShort) {
                // The bars it's over have taken it from the insets.
                Spacer(Modifier.padding(WindowInsets.statusBars.asPaddingValues()))
            } else if (isExpanded) {
                Box(Modifier.onPlaced { barPlace.bounds = it.boundsInParent() }) {
                    ExpandedTopBar(
                        use.title,
                        onCollapse = { state.isExpanded = false },
                        isPreviewing,
                        onPreview = { if (isPreviewing) endPreview() else use(Tool.PREVIEW) }.takeIf {
                            text.text.isNotBlank() && !use.isReadOnly
                        },
                    )
                }
            }
        },
        suggestions = {
            InPartsWhileThere(suggesting.shown.takeIf { canSuggest && suggesting.inPicker == null }) { now ->
                SuggestionList(now, realm, suggestions, isAboveField = !isExpanded, onPick = { pickSuggestion(now.query, it) })
            }
        },
        corners = { Box(Modifier.background(colors.messageBackground)) },
        panel = {
            val page = MaterialTheme.colorScheme.surface
            Box(
                Modifier.drawBehind {
                    val radius = CornerRadius(minOf(corner.toPx(size, this), roomAbove.shown.toFloat()))
                    val shape = RoundRect(size.toRect(), topLeft = radius, topRight = radius)
                    drawPath(Path().apply { addRoundRect(shape) }, lerp(page, colors.pickerPanel, part() * expansion.shown))
                },
            )
        },
        pill = {
            Box(
                Modifier.onPlaced { pillPlace.bounds = it.boundsInParent() }.drawBehind {
                    // By the time the layout changes, it's as the page has it.
                    val onWay = if (isExpanded) 1f else 1f - expansion.shown
                    val atRest = lerp(fill, pageFill, onWay)
                    val color = if (left < 0) fill else lerp(atRest, colors.onPickerPanel, part())
                    val top = (size.height - PillHeight.toPx()) * onWay
                    drawRoundRect(color, Offset(0f, top), size.copy(height = size.height - top), CornerRadius(PillHeight.toPx() / 2))
                },
            )
        },
        field = {
            val primary = MaterialTheme.colorScheme.primary
            val findingColor = MaterialTheme.colorScheme.onPrimaryContainer
            val selectionColor = LocalTextSelectionColors.current.backgroundColor
            var layout by remember { mutableStateOf<(() -> TextLayoutResult?)?>(null) }
            var width by remember { mutableIntStateOf(0) }
            val sizes = rememberPillSizes(typed, width)
            val context = LocalContext.current
            val emojiInText = remember(context) { EmojiInText(context) }
            val latestSizes by rememberUpdatedState(sizes)
            val takesEnter by rememberUpdatedState {
                // The text can't change again while it's being changed.
                hasUseForEnter().also { if (it) scope.launch { useEnter() } }
            }
            val onTyped by rememberUpdatedState(onWritten)
            val latestAddsSpace by rememberUpdatedState(addsSpace)
            val help = remember(message) { WritingHelp(message, { onTyped(it) }, { latestAddsSpace }) { takesEnter() } }
            val realmNow by rememberUpdatedState(realm)
            val addFiles by rememberUpdatedState(onAddFiles)
            val receiver = remember(message, help) { PasteReceiver(message, help, { realmNow }, scope) { addFiles(it) } }
            val fileCount = message.shownFiles.size
            val files = if (fileCount == 0) null else pluralStringResource(R.plurals.files_in_text, fileCount, fileCount)
            val clipboard = LocalClipboard.current
            val pictures = message.shownEmoji.map { it.emoji.name }.distinct()
            val pictureNames = if (pictures.isEmpty()) null else stringResource(R.string.emoji_in_text, pictures.joinToString())
            val inText = listOfNotNull(files, pictureNames).joinToString().ifEmpty { null }
            val padding = if (isExpanded) {
                PaddingValues(horizontal = 20.dp, vertical = 8.dp)
            } else {
                PaddingValues(vertical = TextPadding)
            }
            val menuKeys = remember(message) {
                BackspaceInterceptor(
                    onBackspace = {
                        val isForFile = openMenuOf != null && message.marked == openMenuOf
                        if (isForFile) {
                            message.backspace()
                            onTyped(message.field.text.isBlank())
                        }
                        isForFile
                    },
                    takesKeys = true,
                )
            }
            ShowAddedFiles(message, { layout?.invoke() }, scroll)
            Box(propagateMinConstraints = true) {
                val selectionColors = LocalTextSelectionColors.current
                // The handles are windows of their own, which don't fade with the text.
                val movingColors = remember(selectionColors) { TextSelectionColors(Color.Transparent, selectionColors.backgroundColor) }
                CompositionLocalProvider(
                    LocalClipboard provides remember(clipboard, message) { MessageClipboard(clipboard, message) },
                    LocalTextSelectionColors provides if (expansion.isMoving) movingColors else selectionColors,
                ) {
                    InterceptPlatformTextInput(menuKeys) {
                        BasicTextField(
                            text,
                            Modifier.focusRequester(focus)
                                // Something else wants to write in the message, such as an answer. What's typed must not go there unseen.
                                .onFocusChanged { if (it.isFocused) state.finding = null }
                                .contentReceiver(receiver)
                                .beforeTap { message.marked = null }
                                .backBeforeKeyboard(suggesting::close) { canSuggest && suggesting.shown != null }
                                .onPreviewKeyEvent { event ->
                                    val isEnter = event.key == Key.Enter || event.key == Key.NumPadEnter
                                    (isEnter && message.isEnterForPick(event.nativeKeyEvent.downTime)) ||
                                        (canSuggest && suggesting.takeKey(event, isAboveField = !isExpanded, ::useEnter)) ||
                                        text.takeKey(event, entersSend, ::use, ::send) { use.isReadOnly }
                                }
                                .semantics {
                                    contentDescription = use.label
                                    if (inText != null) stateDescription = inText
                                    // The button for it only comes with more lines.
                                    if (canExpand) {
                                        customActions = listOf(
                                            CustomAccessibilityAction(expandLabel) {
                                                state.isExpanded = true
                                                true
                                            },
                                        )
                                    }
                                },
                            readOnly = use.isReadOnly,
                            inputTransformation = help,
                            textStyle = typed,
                            keyboardOptions = KeyboardOptions(
                                KeyboardCapitalization.Sentences,
                                imeAction = if (entersSend) ImeAction.Send else ImeAction.Default,
                                showKeyboardOnFocus = !staysClosed,
                            ),
                            onKeyboardAction = { default ->
                                if (!entersSend) {
                                    default()
                                } else if (!message.isEnterForPick() && !useEnter()) {
                                    send()
                                }
                            },
                            lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = if (isExpanded) Int.MAX_VALUE else MAX_LINES),
                            onTextLayout = { result ->
                                layout = result
                                result()?.let {
                                    lines = it.lineCount
                                    width = it.layoutInput.constraints.maxWidth
                                }
                            },
                            cursorBrush = cursorBrush(message.marked == null, if (left < 0) MaterialTheme.colorScheme.error else primary),
                            outputTransformation = remember(message, primary, findingColor, selectionColor, emojiInText) {
                                WrittenLook(message, primary, findingColor, selectionColor, emojiInText, { latestSizes }) { state.finding }
                            },
                            scrollState = scroll,
                            decorator = { field ->
                                Box(Modifier.padding(padding).markFinding(state.finding, { layout?.invoke() }, scroll)) {
                                    EmojiPictures(
                                        message,
                                        emojiInText,
                                        state.finding,
                                        sizes,
                                        { layout?.invoke() },
                                        scroll,
                                        realm,
                                        Modifier.matchParentSize(),
                                    )
                                    // A text only as wide as it needs would keep the cursor at its end over its last emoji.
                                    Box(Modifier.fillMaxWidth(), propagateMinConstraints = true) { field() }
                                    FilePills(
                                        message,
                                        sizes,
                                        { layout?.invoke() },
                                        scroll,
                                        isEnabled = !use.isReadOnly,
                                        openMenuOf,
                                        {
                                            // As a tap in the text does. The next backspace is for the file.
                                            stopFinding()
                                            message.select(it)
                                            openMenuOf = it
                                        },
                                        Modifier.matchParentSize(),
                                    ) { character, file ->
                                        FileMenu(
                                            message,
                                            character,
                                            file,
                                            onDescribe = { renamed = file },
                                            onRetry = {
                                                message.marked = null
                                                message.retry(listOf(file), realm.uploadLimit)
                                            },
                                        ) { openMenuOf = null }
                                    }
                                    if (text.text.isEmpty() && state.finding?.field?.text.isNullOrEmpty()) {
                                        Text(
                                            if (isFinding) AnnotatedString(stringResource(R.string.emoji_find)) else use.placeholder,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            style = typed,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            },
                        )
                    }
                }
                state.finding?.let { finding ->
                    EmojiFindField(
                        finding,
                        message,
                        emoji,
                        { layout?.invoke() },
                        scroll,
                        typed,
                        isAboveField = !isExpanded,
                        // Not ::send and the like: references to a local function are equal whatever it captured, so old ones would stay.
                        onEnter = { enterEmoji() },
                        onSend = { send() },
                        onBack = { stopFinding() },
                        Modifier.matchParentSize().padding(padding),
                    )
                }
            }
        },
        start = {
            OnOffIconButton(
                if (state.hasTray) R.drawable.ic_symbol_keyboard else R.drawable.ic_symbol_add,
                stringResource(if (state.hasTray) R.string.compose_keyboard else R.string.compose_tools),
                state.hasTray,
                { toggleTray() },
                enabled = !use.isReadOnly,
                isInBox = true,
            )
            if (isExpanded) {
                AppIconButton(
                    R.drawable.ic_symbol_match_case,
                    stringResource(R.string.compose_formatting),
                    {
                        stopFinding(takesItsPlace = true)
                        openTray(ToolTab.FORMAT)
                    },
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    enabled = !use.isReadOnly,
                )
            }
        },
        end = {
            OnOffIconButton(
                R.drawable.ic_symbol_sentiment_satisfied,
                stringResource(if (isFinding) R.string.compose_emoji_close else R.string.compose_emoji),
                isFinding,
                { findEmoji() },
                enabled = !use.isReadOnly,
                isInBox = true,
            )
            if (isExpanded && !isShort && canUpload) PictureButton(R.drawable.ic_symbol_image, R.string.tool_photos) { use(Tool.PHOTOS) }
        },
        arrows = {
            if (isShort || (!isExpanded && lines >= LINES_TO_EXPAND)) {
                AppIconButton(
                    if (isExpanded) R.drawable.ic_symbol_close_fullscreen else R.drawable.ic_symbol_open_in_full,
                    stringResource(if (isExpanded) R.string.compose_collapse else R.string.compose_expand),
                    { state.isExpanded = !state.isExpanded },
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        send = {
            if (showsSend) {
                WithSendMenu(
                    use,
                    realm.scheduledMessages.size,
                    settings.lastScheduled(account),
                    // Not ::use: references to a local function are equal whatever it captured, so an old one would stay in use.
                    { use(it) },
                    toolState = { toolState(it, text, use, realm, isSendable, entersSend) },
                    entersSend,
                ) { menu ->
                    // Held, it has a menu only for a new message.
                    val name = stringResource(R.string.save).takeIf { use.purpose == Purpose.SAVE }
                    SendButton(::send, isSendable, use.sendIcon, waitsFor, name, menu)
                }
            } else {
                PictureButton(R.drawable.ic_symbol_photo_camera, R.string.tool_camera) { use(Tool.CAMERA) }
            }
        },
        below = {
            if (left <= SHOWN_FROM) LengthNote(left)
            PartVisibility(hasRow) {
                FormatRow(tools.getValue(ToolTab.FORMAT), text, { use(it) }) {
                    stopFinding(takesItsPlace = true)
                    openTray(ToolTab.FORMAT)
                }
            }
        },
        tray = {
            if (room.hasTray) {
                BuiltInParts(room.tray) {
                    Tray(
                        shownTools,
                        state.tab,
                        onTab = { state.tab = it },
                        onOrder = settings::setOrder,
                        onUse = { use(it) },
                        toolState = { toolState(it, text, use, realm, isSendable, entersSend) },
                        Modifier.padding(bottom = navigationBar),
                    ) { BackspaceButton(message, isEnabled = !use.isReadOnly) { written() } }
                }
            }
        },
        picker = {
            if (finding != null) {
                Box(whileThere.semantics { isTraversalGroup = true }) {
                    BuiltInParts(pickerParts) {
                        EmojiPickerAbove(realm, emoji, finding, isAboveField = !isExpanded, fadesBelow = { !roomAbove.isCut }) {
                            pickEmoji(it)
                        }
                    }
                }
            }
        },
        preview = { turn.preview?.takeIf { turn.hasPreview }?.let { PreviewText(it, isExpanded) } },
        backToText = {
            if (turn.hasButton) {
                Row(Modifier.height(ButtonSize), verticalAlignment = Alignment.CenterVertically) {
                    TextAction(stringResource(R.string.action_edit_short), { endPreview(toKeyboard = true) })
                    if (state.preview?.isAnswered == false) LoadingSpinner()
                }
            }
        },
    )

    if (asksForLink) {
        LinkForm(text) {
            asksForLink = false
            if (!state.hasTray) openKeyboard()
        }
    }
    renamed?.let { file ->
        FileNameForm(
            file,
            {
                message.marked = null
                message.uploads.rename(file, it)
            },
        ) { renamed = null }
    }
    state.form?.let { form ->
        WidgetFormSheet(
            form,
            onAdd = {
                text.setTextAndPlaceCursorAtEnd(it)
                state.closeTray(toKeyboard = true)
                scope.launch {
                    keyboardTurn.await(window)
                    openKeyboard()
                }
            },
        ) { state.form = null }
    }
    // As the web app, starts at this hour, or at the time that's there already.
    DateTimePicker(
        state.time,
        {
            val typed = state.timeQuery?.let { typedTime(text.text.substring(it.start, it.end), ZoneId.systemDefault()) }
            typed ?: ZonedDateTime.now().truncatedTo(ChronoUnit.HOURS)
        },
        TooSoon.ALLOWED,
        stringResource(R.string.link_add),
    ) { text.insertTime(timeMarkdown(it), state.timeQuery) }
    if (showsEmojiSheet) {
        EmojiPickerSheet(realm, emptySet(), emoji, {
            val query = sheetQuery
            if (query == null) message.insertEmoji(it, addsSpace) else message.insertEmoji(it, addsSpace, query.start, query.end)
            written()
        }, { showsEmojiSheet = false })
    }
}

/** The backquotes around code in a line. More was added for a block. */
private const val INLINE_CODE = 2

/** Whether a tool can be used now, and what its tile says about it. */
class ToolState(val isEnabled: Boolean = true, val label: String? = null)

@Composable
private fun toolState(
    tool: Tool,
    text: TextFieldState,
    use: MessageBoxUse,
    realm: RealmState,
    isSendable: Boolean,
    entersSend: Boolean,
): ToolState {
    val isWritten = text.text.isNotBlank()
    val isEditing = use.sendIcon != null
    return when (tool) {
        // They are a message of their own.
        Tool.POLL, Tool.TODO_LIST -> ToolState(!isWritten && !isEditing)

        Tool.INDENT, Tool.OUTDENT -> ToolState(text.writing.hasListItem)

        Tool.CODE -> ToolState(label = codeLabel(text))

        Tool.PREVIEW -> ToolState(isWritten)

        Tool.SCHEDULE -> ToolState(use.onSchedule != null && isSendable)

        Tool.SEND_TO -> ToolState(use.onSendTo != null)

        Tool.NEW_MESSAGE -> ToolState(use.onStartNew != null)

        Tool.DRAFTS -> ToolState(use.drafts > 0, if (use.drafts > 0) stringResource(R.string.tool_drafts, use.drafts) else null)

        Tool.SCHEDULED -> realm.scheduledMessages.size.let {
            ToolState(it > 0, if (it > 0) stringResource(R.string.tool_scheduled_count, it) else null)
        }

        Tool.ENTER_SENDS -> ToolState(
            label = stringResource(if (entersSend) R.string.tool_enter_sends_on else R.string.tool_enter_sends_off),
        )

        else -> ToolState()
    }
}

/** Says which of the two the button makes, or takes away, with what's selected now. */
@Composable
private fun codeLabel(text: TextFieldState): String {
    val isInline by remember(text) { derivedStateOf { text.writing.isCodeInline } }
    return stringResource(if (isInline) R.string.tool_code_inline else R.string.tool_code_block)
}

/** With a keyboard that has keys, the web app's: Enter by the setting, and formatting (compose_ui.ts handle_keydown). */
private fun TextFieldState.takeKey(
    event: KeyEvent,
    entersSend: Boolean,
    use: (Tool) -> Unit,
    send: () -> Unit,
    isReadOnly: () -> Boolean,
): Boolean {
    if (isReadOnly()) return false
    val isCommand = event.isCtrlPressed || event.isMetaPressed
    val hasModifier = isCommand || event.isAltPressed || event.isShiftPressed
    if (event.key == Key.Enter || event.key == Key.NumPadEnter) {
        val sends = if (entersSend) !hasModifier else isCommand || event.isAltPressed
        if (!sends && !(entersSend && (isCommand || event.isAltPressed))) return false
        if (event.type == KeyEventType.KeyDown) {
            if (sends) send() else writing.let { write(it.newLineInList() ?: it.replaceSelected("\n")) }
        }
        return true
    }
    if (!isCommand || event.isAltPressed) return false
    val tool = when (event.key) {
        Key.B -> Tool.BOLD.takeIf { !event.isShiftPressed }
        Key.I -> Tool.ITALIC.takeIf { !event.isShiftPressed }
        Key.L -> Tool.LINK.takeIf { event.isShiftPressed }
        Key.C -> Tool.CODE.takeIf { event.isShiftPressed }
        Key.LeftBracket -> Tool.OUTDENT
        Key.RightBracket -> Tool.INDENT
        else -> null
    } ?: return false
    if (event.type == KeyEventType.KeyDown) use(tool)
    return true
}

/** Whether text is selected, once that has settled: the box would move under a finger that's still selecting. */
@Composable
private fun rememberHasSelection(text: TextFieldState): Boolean {
    var has by remember(text) { mutableStateOf(false) }
    val selection = text.selection
    LaunchedEffect(text, selection) {
        delay(if (selection.collapsed) 100.milliseconds else 300.milliseconds)
        has = !selection.collapsed
    }
    return has
}

@Composable
private fun PictureButton(@DrawableRes icon: Int, label: Int, onClick: () -> Unit) =
    AppIconButton(icon, stringResource(label), onClick, tint = MaterialTheme.colorScheme.onSurfaceVariant)

/** Filled as [dev.ondt.zulix.ui.components.MainButton] is. */
@Composable
internal fun SendButton(
    onClick: () -> Unit,
    isEnabled: Boolean,
    icon: (@Composable () -> Unit)? = null,
    /** Why it doesn't send yet. It looks disabled then, but says so when it's pressed. */
    waitsFor: String? = null,
    /** What it says when it's held, unless that opens a menu. */
    label: String? = null,
    modifier: Modifier = Modifier,
) {
    val name = rememberHeldName()
    FilledIconButton(
        onClick,
        IconButtonDefaults.shapes(),
        (if (label == null) modifier else modifier.then(name.hold())).then(
            if (waitsFor == null) Modifier else Modifier.semantics { stateDescription = waitsFor },
        ),
        enabled = isEnabled,
        colors = IconButtonDefaults.filledIconButtonColors().let {
            if (waitsFor == null) it else it.copy(containerColor = it.disabledContainerColor, contentColor = it.disabledContentColor)
        },
    ) {
        if (icon == null) AppIcon(R.drawable.ic_symbol_send_filled, contentDescription = stringResource(R.string.send)) else icon()
        if (label != null) name.Tooltip(label)
    }
}

/** How many characters fit yet, or how many are too many. TalkBack says it at a few numbers only. */
@Composable
private fun LengthNote(left: Int) {
    val text = if (left < 0) {
        pluralStringResource(R.plurals.message_too_long, -left, -left)
    } else {
        pluralStringResource(R.plurals.characters_left, left, left)
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 8.dp), Alignment.CenterEnd) {
        Text(
            text,
            if (left in SAID_AT) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
            color = if (left < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** From here on the length shows, as in the web app (compose_validate.ts check_overflow_text). */
private const val SHOWN_FROM = 900
private val SAID_AT = setOf(900, 100, 10, 0, -1)

/** The tools to format what's selected, the first ones of the tray. */
@Composable
private fun FormatRow(tools: List<Tool>, text: TextFieldState, onUse: (Tool) -> Unit, onMore: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
    Arrangement.SpaceBetween,
) {
    for (tool in tools.take(TOOLS_IN_ROW)) {
        val label = if (tool == Tool.CODE) codeLabel(text) else stringResource(tool.label)
        AppIconButton(tool.icon, label, { onUse(tool) }, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    AppIconButton(
        R.drawable.ic_symbol_more_vert,
        stringResource(R.string.compose_formatting),
        onMore,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private const val TOOLS_IN_ROW = 6

private const val MAX_LINES = 8
private const val LINES_TO_EXPAND = 3

/** Of the pill with one line. Its ends are half circles, and stay as round with more. */
private val PillHeight = 56.dp
private val PillMargin = 8.dp
private val PillInset = 4.dp
private val TextPadding = 16.dp
private val ButtonSize = 48.dp
private val SuggestionHeight = 230.dp

/** The most the preview takes in a small box, which then scrolls. */
private val PreviewHeight = 320.dp

/** How high the emoji picker is with the keyboard open, if it can: what the conversation keeps comes first, then its least height. */
private val MostPicker = 264.dp
private val LeastPicker = 160.dp
private val ConversationKeeps = 96.dp

/** What the box has to know before the emoji picker opens. In pixels. */
private class RoomAbove {
    /** How much there is above a pill of one line and what's above that, down from the top bar, and without a keyboard. */
    var height = 0

    /** The pill's height as the picker opened. */
    var pill = 0

    /** The height that the picker got then, and keeps while it's open. 0 without one. */
    var picker = 0

    /** Whether it was for the whole page. */
    var isExpanded = false

    /** Whether that height cuts a row of emoji in its middle. */
    var isCut by mutableStateOf(true)

    /** How much of the picker shows. */
    var shown by mutableIntStateOf(0)
}

/** Where a part is in the box, for reading outside of composition. */
private class PartPlace {
    var bounds = Rect.Zero
}

/** Until the box is at either end, keeps the scroll offset the text has in the small box and the one on the page, and restores it whenever the layout changes. */
@Composable
private fun KeepScroll(scroll: ScrollState, expansion: BoxExpansion) {
    val kept = remember(scroll) { mutableMapOf<Boolean, Int>() }
    val hasPage = expansion.hasPage
    // Before the text is measured with its other width.
    DisposableEffect(scroll, hasPage) { onDispose { kept[hasPage] = scroll.value } }
    LaunchedEffect(scroll, hasPage) { kept[hasPage]?.let { scroll.scrollTo(it) } }
    if (!expansion.isMoving) LaunchedEffect(scroll) { kept.clear() }
}

/** Shows only what's in the [height] from [top] down, with the upper corners as round as [corner] where there's that much. */
private fun GraphicsLayerScope.cutTo(top: Float, height: Float, corner: CornerSize = ZeroCornerSize) {
    clip = true
    shape = object : Shape {
        override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
            val radius = CornerRadius(minOf(corner.toPx(size, density), height))
            return Outline.Rounded(RoundRect(Rect(0f, top, size.width, top + height), topLeft = radius, topRight = radius))
        }
    }
}

/** The parts of the box, and where they go when it's a pill and when it takes the whole screen. */
@Composable
private fun BoxLayout(
    isExpanded: Boolean,
    /** Between the pill and the whole screen. Only the placement follows it. */
    expansion: BoxExpansion,
    /** Whether the button at the end is another one on the page. */
    fadesSend: Boolean,
    isShort: Boolean,
    turn: PreviewTurn,
    lineHeight: Density.() -> Dp,
    roomHeight: () -> Int,
    /** The same once the keyboard is open. */
    fullRoomHeight: () -> Int,
    /** What of it is the navigation bar. */
    navigationBar: () -> Int,
    statusBar: Density.() -> Int,
    /** How far the emoji picker is open, from 0 to 1. */
    opened: () -> Float,
    /** The height for the picker between a least and a most one, by the width, or null if none is better than the most. */
    pickerHeight: Density.(width: Int, least: Int, most: Int) -> Int?,
    corner: CornerSize,
    above: RoomAbove,
    modifier: Modifier,
    topBar: @Composable () -> Unit,
    header: @Composable () -> Unit,
    suggestions: @Composable () -> Unit,
    /** What shows of the conversation beside the round corners of the [panel]. */
    corners: @Composable () -> Unit,
    /** Behind the picker and everything below it. */
    panel: @Composable () -> Unit,
    pill: @Composable () -> Unit,
    start: @Composable () -> Unit,
    field: @Composable () -> Unit,
    end: @Composable () -> Unit,
    arrows: @Composable () -> Unit,
    send: @Composable () -> Unit,
    below: @Composable () -> Unit,
    tray: @Composable () -> Unit,
    /** Above the pill. */
    picker: @Composable () -> Unit,
    preview: @Composable () -> Unit,
    /** In place of the buttons, while the preview shows. */
    backToText: @Composable () -> Unit,
) = Layout(
    listOf(
        topBar, { Column { header() } }, suggestions, pill, start, field, end, arrows, send, { Column { below() } }, tray,
        picker, preview, backToText, corners, panel,
    ),
    modifier,
) {
        (
            topBars, headers, lists, pills, starts, fields, ends, arrowButtons, sends, belows, trays, pickers, previews, backs,
            cornerParts, panels,
        ),
        constraints,
    ->
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    val wide = Constraints(minWidth = width, maxWidth = width)
    fun List<Measurable>.measureAll(constraints: Constraints) = map { it.measure(constraints) }
    fun List<Placeable>.sumHeight() = sumOf { it.height }

    val margin = PillMargin.roundToPx()
    val inset = PillInset.roundToPx()
    val button = ButtonSize.roundToPx()
    val least = PillHeight.roundToPx()
    val mostRoom = (height - least - margin * 2).coerceAtLeast(0)
    val room = roomHeight().coerceAtMost(mostRoom)
    val full = fullRoomHeight()
    val statusBar = statusBar()

    val bar = topBars.measureAll(wide)
    val head = headers.measureAll(wide)
    val foot = belows.measureAll(wide)
    // It comes up whole, as the keyboard does, instead of growing with its room.
    val trayNow = trays.measureAll(Constraints.fixed(width, full.coerceIn(room, mostRoom)))
    val any = Constraints()
    val startButtons = starts.measureAll(any)
    val endButtons = ends.measureAll(any)
    val arrowButton = arrowButtons.measureAll(any)
    val sendButton = sends.measureAll(any)
    val back = backs.measureAll(any)

    // A row of its own for the arrows only where the pill is high enough. A short window shows them beside the others.
    val inRow = startButtons + endButtons + if (isShort) arrowButton else emptyList()
    val pillWidth = width - margin * 2
    val open = opened()
    above.height = height - bar.sumHeight() - head.sumHeight() - least - margin * 2
    val around = bar.sumHeight() + head.sumHeight() + foot.sumHeight() + room + margin * 2
    val leastPicker = LeastPicker.roundToPx()

    /** Beside a pill of [pill]. Its top stays where it is while the keyboard moves, and while what's typed in the pill needs more lines. */
    fun measurePicker(pill: Int): List<Placeable> {
        if (pickers.isEmpty()) {
            above.pill = pill
            above.picker = 0
            return emptyList()
        }
        if (above.isExpanded != isExpanded) {
            if (above.picker > 0) above.pill = pill
            above.picker = 0
            above.isExpanded = isExpanded
        }
        val between = height - bar.sumHeight() - foot.sumHeight() - above.pill - margin * 2 - full
        val most = between - head.sumHeight()
        if (above.picker == 0) {
            val room = (between - ConversationKeeps.roundToPx()).coerceIn(leastPicker, MostPicker.roundToPx()).coerceAtMost(most)
            val cut = pickerHeight(width, leastPicker, room)
            above.isCut = cut != null
            above.picker = maxOf(cut ?: room, 1)
        }
        val picker = minOf(above.picker, most) + above.pill - pill
        return pickers.measureAll(Constraints.fixed(width, (maxOf(picker, leastPicker) + full - room).coerceIn(0, height)))
    }
    val fieldWidth = if (isExpanded) width else (pillWidth - inset * 2 - (inRow.size + 1) * button).coerceAtLeast(0)
    val fieldNow: Placeable?
    val previewNow: List<Placeable>
    // Of the pill with the text.
    val textHeight: Int
    val pillHeight: Int
    val pickerNow: List<Placeable>
    val pickerShown: Int
    val list: List<Placeable>
    val listRoom: Int
    val listMax = SuggestionHeight.roundToPx()
    if (isExpanded) {
        textHeight = least
        pillHeight = least
        pickerNow = measurePicker(pillHeight)
        pickerShown = (pickerNow.sumHeight() * open).roundToInt()
        val rest = (height - around - pickerShown - pillHeight).coerceAtLeast(0)
        val most = minOf(listMax, rest / 2)
        list = lists.measureAll(Constraints(maxWidth = pillWidth, maxHeight = most))
        // Below the text, its best row is at the top, and keeps its place there however many there are.
        listRoom = if (list.sumHeight() == 0) 0 else most + margin
        val page = Constraints.fixed(width, (rest - listRoom).coerceAtLeast(0))
        fieldNow = fields.firstOrNull()?.measure(page)
        previewNow = previews.measureAll(page)
    } else {
        // Large text leaves the messages half of what's above the keyboard. A short window has no such half.
        val most = (height - around - if (pickers.isEmpty()) 0 else (leastPicker * open).roundToInt())
            .let { if (isShort) it else minOf(it, (height - room) / 2) }.coerceAtLeast(least)
        fieldNow = fields.firstOrNull()?.measure(Constraints(minWidth = fieldWidth, maxWidth = fieldWidth, maxHeight = most))
        textHeight = maxOf(least, fieldNow?.height ?: 0)
        previewNow = previews.measureAll(wide.copy(pillWidth, pillWidth, maxHeight = minOf(PreviewHeight.roundToPx(), most - least)))
        pillHeight = if (previewNow.isEmpty()) {
            textHeight
        } else {
            lerp(textHeight.toFloat(), (previewNow.sumHeight() + least).toFloat(), turn.growth).roundToInt().coerceIn(least, most)
        }
        pickerNow = measurePicker(pillHeight)
        pickerShown = (pickerNow.sumHeight() * open).roundToInt()
        val rest = (height - around - pickerShown - pillHeight - margin).coerceAtLeast(0)
        list = lists.measureAll(Constraints(maxWidth = pillWidth, maxHeight = minOf(listMax, rest)))
        listRoom = if (list.sumHeight() == 0) 0 else list.sumHeight() + margin
    }
    val pillNow = pills.measureAll(Constraints.fixed(pillWidth, pillHeight))
    above.shown = pickerShown
    val panelHeight = room + foot.sumHeight() + margin * 2 + pillHeight + pickerShown
    val panelNow = panels.measureAll(Constraints.fixed(width, panelHeight))
    // Under a line of its own, such as the one of an edit, it's on the page.
    val cornerHeight = if (isExpanded || head.sumHeight() > 0) 0 else minOf(corner.toPx(Size.Zero, this).roundToInt(), pickerShown)
    val cornersNow = cornerParts.measureAll(Constraints.fixed(width, cornerHeight))
    val total = if (isExpanded) height else (around + pickerShown + pillHeight + listRoom).coerceAtMost(height)

    layout(width, total) {
        val shown = expansion.shown
        // How far the page's upper edge is below its place.
        val drop = if (isExpanded) ((1f - expansion.part) * expansion.rise).roundToInt() else 0
        // The pill gets as low as the page's.
        val shrink = if (isExpanded) 0 else ((pillHeight - least) * (1f - shown)).roundToInt()
        var y = total - room
        val roomTop = y
        if (pickerShown > 0) {
            cornersNow.fastForEach { it.placeWithLayer(0, total - panelHeight) { alpha = shown } }
            panelNow.fastForEach { it.place(0, total - panelHeight) }
        }
        // Never behind the navigation bar's buttons.
        val trayShown = (room - navigationBar()).coerceAtLeast(0).toFloat()
        trayNow.fastForEach { it.placeWithLayer(0, roomTop) { cutTo(0f, trayShown) } }
        y -= foot.sumHeight()
        foot.fastForEach { it.place(0, y) }
        y -= margin + pillHeight
        val pillTop = y
        if (pickerShown > 0) {
            // It comes up from behind the pill.
            pickerNow.fastForEach {
                it.placeWithLayer(0, pillTop - margin - pickerShown) {
                    alpha = shown
                    cutTo(0f, pickerShown.toFloat(), corner)
                }
            }
        }
        pillNow.fastForEach { it.place(margin, pillTop) }
        // On the last line's middle.
        val lineCenter = if (isExpanded) pillHeight / 2 else (TextPadding + lineHeight() / 2).roundToPx()
        val buttonTop = pillTop + pillHeight - lineCenter - button / 2
        var x = margin + inset

        // What's gone can't be pressed.
        fun Placeable.placeWritten(x: Int, y: Int, part: Float = 1f) {
            if (part <= 0f) return
            placeRelativeWithLayer(x, y) { alpha = part }
        }

        /** The text, or its preview, without what's above [top]. What only fades on the way of the box keeps its place, and with it the focus. */
        fun Placeable.placeText(x: Int, y: Int, part: Float, top: Int, bottom: Int = y + height) {
            if (part <= 0f) return
            placeWithLayer(x, y) {
                alpha = part * shown
                clip = shown < 1f
                shape = Between(top - y, bottom - y)
            }
        }

        fun Placeable.placeControl(x: Int, y: Int, staysOnWay: Boolean = false) =
            placeWritten(x, y, if (staysOnWay) turn.controls else turn.controls * shown)
        back.fastForEach { it.placeRelativeWithLayer(x, buttonTop) { alpha = turn.back } }
        startButtons.fastForEachIndexed { index, it ->
            it.placeControl(x, buttonTop, staysOnWay = index == 0)
            x += button
        }
        if (isExpanded) {
            (endButtons + if (isShort) arrowButton else emptyList()).fastForEach {
                it.placeControl(x, buttonTop)
                x += button
            }
        }
        x = width - margin - inset - button
        sendButton.fastForEach { it.placeWritten(x, buttonTop, if (fadesSend) shown else 1f) }
        if (!isExpanded) {
            if (!isShort) {
                arrowButton.fastForEach {
                    it.placeControl(x, pillTop + maxOf(shrink, pillHeight - textHeight) + lineCenter - button / 2)
                }
            }
            (endButtons + if (isShort) arrowButton else emptyList()).asReversed().fastForEach {
                x -= button
                it.placeControl(x, buttonTop)
            }
            // It stays on the pill's lower end as that grows for the preview.
            val fieldTop = pillTop + pillHeight - (textHeight + (fieldNow?.height ?: 0)) / 2
            fieldNow?.let {
                val start = margin + inset + button * startButtons.size
                val x = if (layoutDirection == LayoutDirection.Rtl) width - start - it.width else start
                it.placeText(x, fieldTop, turn.text, top = pillTop + shrink)
            }
            previewNow.fastForEach {
                val previewTop = pillTop + pillHeight - least - it.height
                it.placeWithLayer(margin, previewTop) {
                    alpha = turn.shown * shown
                    clip = true
                    shape = Between(pillTop + shrink - previewTop)
                }
            }
        }
        y -= pickerShown + listRoom
        list.fastForEach { it.placeWritten(margin, y, shown) }
        val textBottom = y
        y -= head.sumHeight()
        if (isExpanded) {
            // Its bar goes below the status bar only as it gets there.
            y = drop - minOf(drop, statusBar)
            bar.fastForEach {
                it.placeWritten(0, y, shown)
                y += it.height
            }
        } else {
            y -= margin
        }
        head.fastForEach { it.placeWritten(0, y, shown) }
        if (isExpanded) {
            val textTop = y + head.sumHeight()
            // As high as on the whole screen all the time, it goes on behind the pill.
            fieldNow?.placeText(0, textTop, turn.text, textTop, textBottom)
            previewNow.fastForEach { it.placeText(0, textTop, turn.shown, textTop, textBottom) }
        }
    }
}

private operator fun <T> List<T>.component6() = this[5]
private operator fun <T> List<T>.component7() = this[6]
private operator fun <T> List<T>.component8() = this[7]
private operator fun <T> List<T>.component9() = this[8]
private operator fun <T> List<T>.component10() = this[9]
private operator fun <T> List<T>.component11() = this[10]
private operator fun <T> List<T>.component12() = this[11]
private operator fun <T> List<T>.component13() = this[12]
private operator fun <T> List<T>.component14() = this[13]
private operator fun <T> List<T>.component15() = this[14]
private operator fun <T> List<T>.component16() = this[15]
