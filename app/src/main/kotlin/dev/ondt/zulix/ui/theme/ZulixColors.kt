package dev.ondt.zulix.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Colors with a meaning Material has no name for. Values are the web app's, from app_variables.css. */
@Immutable
data class ZulixColors(
    val isDark: Boolean,
    val background: Color,
    val navigation: Color,
    val messageBackground: Color,
    val directMessageBackground: Color,
    val directMessageHeader: Color,
    val row: Color,
    val text: Color,
    val textStrong: Color,
    val textMuted: Color,
    /** List and section headers (Inbox, Channels, Settings and the like): neutral, the muted text color. */
    val sectionHeading: Color,
    val icon: Color,
    val divider: Color,
    /** The web app's grey unread counter. */
    val countBadge: Color,
    val countBadgeText: Color,
    /** Muted conversations: just the number, in a quieter color. */
    val quietBadgeText: Color,
    /**
     * The round counts on the tabs: the web app's counter grey, hsl(240 10% 50%), drawn solid, and
     * bluer on dark.
     */
    val tabBadge: Color,
    /** Digits on [tabBadge]. */
    val tabBadgeText: Color,
    val composeArea: Color,

    /** What floats over messages and lists: the notice that they may be out of date. */
    val floating: Color,
    /** Its outline. A shadow doesn't show on the dark theme, so there it's lighter than all it covers, with a line around it. */
    val floatingBorder: Color,
    val composeField: Color,
    val composeBorder: Color,
    /**
     * The web app's send and confirm buttons. Every filled action here: send and
     * filled buttons.
     */
    val sendButton: Color,
    /** Digits, text and icons on [sendButton]. */
    val onSendButton: Color,
    /**
     * Material's primaryContainer, Zulip's violet as a fill: the floating new message and new topic
     * buttons, and the chosen one in a group of connected buttons.
     */
    val fab: Color,
    /** Icons and labels on [fab]. */
    val onFab: Color,
    /**
     * Material's secondaryContainer as the redesigned screens and the navigation bar have it, a
     * step quieter than [fab]: the selected tab's pill, a filter that's on and selected chips.
     * The other screens still have [inputPill] there.
     */
    val selected: Color,
    /** Icons and labels on [selected]. */
    val onSelected: Color,
    /** Material's surfaceContainerHigh: a pill-shaped field on the screen's background. */
    val searchField: Color,
    /** [searchField] while it has the focus or text. */
    val searchFieldActive: Color,
    /**
     * The bar above each conversation's messages in a feed. On dark it's Material's surfaceContainerHigh,
     * as [searchField]. On light that's too heavy among white messages, so it's a much lighter one.
     */
    val topicBar: Color,
    /** The thin line on the top edge of a [topicBar], which only the dark one needs. */
    val topicBarLine: Color,
    /** Behind a feed's messages, so between them and the next [topicBar]. */
    val feedBackground: Color,
    /** The top bar over messages. On light it's the [topicBar]'s, so the bar stuck below it is a part of it. */
    val feedTopBar: Color,
    /** The rows of a group on the screen's background (Groups.kt), a step lighter than it. */
    val card: Color,
    /** A [card] with something new in it, among others without: a step lighter still on dark. */
    val unreadCard: Color,
    /** Behind a sheet with controls. */
    val sheet: Color,
    /** The buttons of a connected group on [sheet] that aren't chosen. */
    val sheetButton: Color,
    /** The web app's text-only brand buttons; Material's primary, so text buttons, progress and toggles. */
    val brandText: Color,
    /** Icons in menus, as in the web app's popover menus. */
    val menuIcon: Color,
    /** The chevron on the jump to newest button. */
    val scrollButtonIcon: Color,
    /** The border and label of a focused text field: neutral, as in the web app. */
    val inputFocus: Color,
    /** Material's secondaryContainer on the screens that aren't redesigned yet, such as their selected chips. */
    val inputPill: Color,
    /**
     * A filled field on a sheet, like the emoji picker's filter: neutral, a step darker than the
     * light sheet and lighter than the dark one, as other apps' search fields on sheets.
     */
    val sheetField: Color,
    /** Dialogs. */
    val modal: Color,
    /** Dropdown menus. */
    val popover: Color,
    /** Behind error banners. */
    val errorBackground: Color,
    /** Links in messages (--color-markdown-link); their underline is this at 30%. */
    val link: Color,
    /** A link's text while it's pressed (--color-markdown-link-active). */
    val linkActive: Color,
    /** Behind an alert word in a message (--color-background-alert-word). */
    val alertWord: Color,
    /** An alert word's text (--color-text-alert-word): the text's own color on light, black on dark. */
    val alertWordText: Color,
    /**
     * An alert word inside a link (--color-markdown-link-alert-word), and at 30% the underline
     * of a link with one (--color-markdown-link-highlight-decoration).
     */
    val linkAlertWord: Color,
    /** What an edit put in, in a message's history (--color-message-edit-history-text-inserted and -background-inserted). */
    val insertedText: Color,
    val inserted: Color,
    /** What an edit took out (--color-message-edit-history-text-deleted and -background-deleted). */
    val deletedText: Color,
    val deleted: Color,
    /** A link in either (message_edit_history.css). */
    val changedLink: Color,
    /** Inline code in a message that mentions you (--color-markdown-code-background-mentions). */
    val codeInMention: Color,
    /** Inline code (--color-markdown-code-background and -code-text). */
    val code: Color,
    val codeText: Color,
    val codeBlock: Color,
    val quoteBar: Color,
    val tableHeader: Color,
    val tableBorder: Color,
    val timeChip: Color,
    /** The 1px ring around a time (--color-box-shadow-rendered-markdown-time). */
    val timeRing: Color,
    val directMentionBackground: Color,
    val groupMentionBackground: Color,
    val directMentionChip: Color,
    val groupMentionChip: Color,
    val directMentionText: Color,
    /** A mention of someone else (--color-text-other-mention, unset in light so the message text). */
    val otherMentionText: Color,
    val groupMentionText: Color,
    val star: Color,
    val error: Color,
    val reactionBackground: Color,
    val reactionBackgroundYours: Color,
    val reactionBorder: Color,
    val reactionBorderYours: Color,
    val reactionText: Color,
    /**
     * The group icon of a direct conversation in the Direct tab: the web app's
     * --color-left-sidebar-dm-partners-icon, which left_sidebar.css gives the group icon
     * in the left sidebar's direct message list. Recent and the Inbox use faded text.
     */
    val dmPartnersIcon: Color,
    /** The bot icon by a bot's name: the web app's --color-icon-bot (components.css). */
    val botIcon: Color,
    val presenceActive: Color,
    val presenceIdle: Color,
    val presenceOffline: Color,
    val presenceDeactivated: Color,
) {
    /**
     * Every shade of a channel's color comes from one scale, the web app's recipient
     * bar (stream_color.ts): the theme's base, black or #F9F9F9, mixed in CIELAB toward
     * a channel color kept readable. 0 is the base and 1 the full color.
     */
    private fun channelShade(toward: Color, amount: ChannelShade): Color = if (isDark) {
        lerpLab(Color.Black, toward, amount.dark)
    } else {
        lerpLab(Color(0xFFF9F9F9), toward, amount.light)
    }

    /** The tint behind a symbol in [icon], as a recipient bar is behind its channel's icon. */
    fun iconShade(icon: Color): Color = channelShade(icon, ChannelShade.BAR)

    /** The tint behind a channel's messages headers. */
    fun recipientBar(channelColor: String): Color = channelShade(readable(channelColor), ChannelShade.BAR)

    /**
     * A channel's own color, adjusted to stay visible on either theme: the web app's
     * privacy icon color, the readable color on dark and 12 points darker in HSL on light.
     */
    fun channelIcon(channelColor: String): Color = readable(channelColor).let { if (isDark) it else darkenedHsl(it, 0.12f) }

    /**
     * An Inbox count, the same on the channel's bar and on its topic rows: a step past
     * the bar on the bar's scale, toward the channel's icon color ([ChannelShade.COUNT]).
     * On the dark theme the digits are white at 90%; on the light theme they're the
     * channel's icon color, darkened until readable.
     */
    fun inboxBadge(channelColor: String): BadgeColors = channelBadges.getOrPut(channelColor to isDark) {
        val icon = channelIcon(channelColor)
        val fill = channelShade(icon, ChannelShade.COUNT)
        val preferred = if (isDark) Color.White.copy(alpha = 0.9f).compositeOver(fill) else darkenedUntilReadable(icon, fill)
        BadgeColors(fill, if (contrast(preferred, fill) >= 4.5f) preferred else digitsOn(fill))
    }

    /**
     * The @ next to a count when it holds a mention, as in the web app: the row's text
     * at 50% (--opacity-unread-mention-info), or 30% when every mention it stands for
     * is in a muted conversation (--opacity-left-sidebar-muted-mentions).
     */
    fun mentionMarker(onlyMuted: Boolean = false): Color = text.copy(alpha = if (onlyMuted) 0.3f else 0.5f)

    /**
     * A topic's or channel's follow, unmute or mute icon in the Inbox, Recent and the Channels
     * list: the web app's --color-message-header-icon-interactive, black or white, at 45%, the
     * lowest that keeps 3:1 on both themes (inbox.css, recent_view.css).
     */
    val visibilityMarker get() = (if (isDark) Color.White else Color.Black).copy(alpha = 0.45f)

    /** A row's name: grey for a muted one, which can still be opened, so it stays as readable as other text. */
    fun rowTitle(isMuted: Boolean): Color = if (isMuted) textMuted else text

    /** The chevron in an Inbox channel's bar that says whether its topics are folded: --color-inbox-row-chevron. */
    val foldChevron: Color get() = if (isDark) Color(0xFFAAADBA) else Color(0xFF535663)

    /**
     * The chevron between a channel and a topic in a recipient bar, and in lists drawn like one:
     * the web app's --color-message-header-icon-non-interactive, black or white at 30%
     * (message_header.css .stream_topic_separator).
     */
    val recipientBarChevron get() = (if (isDark) Color.White else Color.Black).copy(alpha = 0.3f)

    /** Counts in every list but the Inbox's channels and a channel's topics: the web app's grey, over the row. */
    val listBadge get() = badgeOn(row)

    /** The same grey over another [fill]. */
    fun badgeOn(fill: Color) = BadgeColors(countBadge.compositeOver(fill), countBadgeText)

    /** A muted conversation's count: just the number, quietly, as in the web app. */
    val mutedBadge get() = BadgeColors(Color.Transparent, quietBadgeText)
}

/**
 * How much of a channel's color each shade gets, on the dark and light theme, all on
 * the web app's scale. [BAR] is the web app's recipient bar. [COUNT] goes a step
 * further toward the channel's icon color, the color the web app gives the channel's
 * icon on each theme: on dark that is half again the bar's amount, and on light, where
 * the bar is paler, a little under twice it. On a bar the count stands out a bit more
 * than the web app's grey counter does there, enough for pale and grey channels too, and
 * every palette color keeps 4.5:1 digits in the preferred color: white at 90% on dark,
 * the darkened icon color on light. On the rows the same count is the only color, which
 * is how a topic shows its channel.
 */
private enum class ChannelShade(val dark: Float, val light: Float) {
    BAR(0.38f, 0.22f),
    COUNT(0.57f, 0.40f),
}

@Immutable
data class BadgeColors(val fill: Color, val text: Color)

/** People pick any color for a channel, so each is worked out once and kept. */
private val channelBadges = ConcurrentHashMap<Pair<String, Boolean>, BadgeColors>()

/** The color mixed with black in small steps until it reaches 4.5:1 on [fill]. */
private fun darkenedUntilReadable(color: Color, fill: Color): Color {
    for (step in 0..20) {
        val candidate = lerpSrgb(color, Color.Black, step / 20f)
        if (contrast(candidate, fill) >= 4.5f) return candidate
    }
    return Color.Black
}

/**
 * White where it reaches a contrast of 4.5:1, then a soft black, then pure black.
 * One of white and black always gets there, whatever the fill.
 */
private fun digitsOn(fill: Color): Color {
    val softBlack = Color(0xFF1A1A1A)
    return when {
        contrast(Color.White, fill) >= 4.5f -> Color.White
        contrast(softBlack, fill) >= 4.5f -> softBlack
        else -> Color.Black
    }
}

private fun contrast(a: Color, b: Color): Float {
    val (light, dark) = a.luminance().let { la -> b.luminance().let { lb -> if (la > lb) la to lb else lb to la } }
    return (light + 0.05f) / (dark + 0.05f)
}

/** Keeps very pale and very dark channel colors within a visible lightness, as the web app does. */
private fun readable(hex: String): Color {
    val lab = parseHex(hex).convert(ColorSpaces.CieLab)
    val lightness = lab.red.coerceIn(20f, 75f)
    if (lightness == lab.red) return parseHex(hex)
    val chroma = hypot(lab.green, lab.blue)
    val hue = atan2(lab.blue, lab.green)
    return Color(lightness, chroma * cos(hue), chroma * sin(hue), 1f, ColorSpaces.CieLab).convert(ColorSpaces.Srgb)
}

private fun parseHex(hex: String): Color = hex.removePrefix("#").toLongOrNull(16)?.let { Color(0xFF000000 or it) } ?: Color(0xFFC2C2C2)

private fun lerpSrgb(from: Color, to: Color, amount: Float) = to.copy(alpha = amount).compositeOver(from)

/** Mixes two colors in CIELAB, as the web app's colord does for recipient bars. */
private fun lerpLab(from: Color, to: Color, amount: Float): Color {
    val a = from.convert(ColorSpaces.CieLab)
    val b = to.convert(ColorSpaces.CieLab)
    fun mix(x: Float, y: Float) = x + (y - x) * amount
    return Color(mix(a.red, b.red), mix(a.green, b.green), mix(a.blue, b.blue), 1f, ColorSpaces.CieLab).convert(ColorSpaces.Srgb)
}

/** The color with its HSL lightness lowered by [amount] (0 to 1), as colord's darken(). */
private fun darkenedHsl(color: Color, amount: Float): Color {
    val r = color.red
    val g = color.green
    val b = color.blue
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val lightness = (max + min) / 2
    val delta = max - min
    if (delta == 0f) return Color.hsl(0f, 0f, (lightness - amount).coerceIn(0f, 1f))
    val saturation = delta / (1 - abs(2 * lightness - 1))
    val hue = when (max) {
        r -> 60 * (((g - b) / delta).mod(6f))
        g -> 60 * ((b - r) / delta + 2)
        else -> 60 * ((r - g) / delta + 4)
    }
    return Color.hsl(hue, saturation.coerceIn(0f, 1f), (lightness - amount).coerceIn(0f, 1f))
}

private fun hsl(hue: Int, saturation: Int, lightness: Number, alpha: Int = 100) =
    Color.hsl(hue.toFloat(), saturation / 100f, lightness.toFloat() / 100f, alpha / 100f)

val LightColors = ZulixColors(
    isDark = false,
    background = hsl(0, 0, 94),
    navigation = hsl(0, 0, 97),
    messageBackground = Color.White,
    directMessageBackground = hsl(45, 20, 96),
    directMessageHeader = hsl(46, 35, 93),
    row = Color.White,
    text = hsl(0, 0, 15),
    textStrong = Color.Black,
    textMuted = Color(0xFF606064), // 4.8:1 on a find field
    sectionHeading = Color(0xFF606064),
    icon = hsl(240, 30, 40),
    divider = hsl(0, 0, 0, 10),
    countBadge = hsl(240, 10, 50, 20),
    countBadgeText = hsl(0, 0, 0, 90),
    quietBadgeText = hsl(240, 15, 50),
    tabBadge = hsl(240, 10, 50), // 4.6:1 with white
    tabBadgeText = Color.White,
    composeArea = hsl(232, 30, 92),
    floating = hsl(232, 30, 92),
    floatingBorder = Color.Transparent,
    composeField = Color.White,
    composeBorder = hsl(0, 0, 0, 10),
    sendButton = hsl(240, 80, 66), // 4.6:1 with white
    onSendButton = Color.White,
    fab = Color(0xFFD0D1F7),
    onFab = Color(0xFF33337D),
    selected = Color(0xFFDCDCF9),
    onSelected = Color(0xFF35358A),
    searchField = Color(0xFFE2E2E8),
    searchFieldActive = Color(0xFFDCDCE4),
    topicBar = Color(0xFFEEEDF3),
    topicBarLine = Color.Transparent,
    feedBackground = Color.White,
    feedTopBar = Color(0xFFEEEDF3),
    card = Color.White,
    unreadCard = Color.White,
    sheet = Color(0xFFF4F4F8),
    sheetButton = Color(0xFFE2E2E9),
    brandText = hsl(255, 54, 50),
    menuIcon = hsl(240, 35, 60),
    scrollButtonIcon = hsl(240, 30, 50, 95),
    inputFocus = hsl(229, 22, 10, 80),
    inputPill = hsl(237, 68, 94),
    sheetField = hsl(0, 0, 91),
    modal = hsl(0, 0, 93),
    popover = Color.White,
    errorBackground = hsl(0, 35, 92),
    link = hsl(200, 100, 36),
    linkActive = hsl(200, 100, 30),
    alertWord = hsl(18, 100, 84),
    alertWordText = Color.Unspecified,
    linkAlertWord = hsl(200, 100, 40),
    insertedText = hsl(122, 72, 30),
    inserted = hsl(120, 64, 95),
    deletedText = hsl(0, 100, 50),
    deleted = hsl(7, 90, 92),
    changedLink = hsl(200, 100, 36),
    codeInMention = hsl(0, 0, 0, 7),
    code = hsl(0, 0, 0, 6),
    codeText = Color.Black,
    codeBlock = hsl(0, 0, 0, 4),
    quoteBar = hsl(0, 0, 15, 25),
    tableHeader = hsl(0, 0, 93),
    tableBorder = hsl(0, 0, 80),
    timeChip = hsl(0, 0, 93),
    timeRing = hsl(0, 0, 80),
    directMentionBackground = hsl(240, 52, 95),
    groupMentionBackground = hsl(180, 40, 94),
    directMentionChip = hsl(240, 70, 70, 20),
    groupMentionChip = hsl(183, 60, 45, 18),
    directMentionText = hsl(240, 52, 45),
    otherMentionText = hsl(0, 0, 15),
    groupMentionText = hsl(183, 52, 26),
    star = hsl(41, 100, 47),
    error = hsl(359, 94, 35),
    reactionBackground = Color.White,
    reactionBackgroundYours = Color.White,
    reactionBorder = hsl(0, 0, 0, 10),
    reactionBorderYours = hsl(0, 0, 0, 45),
    reactionText = hsl(210, 20, 25),
    dmPartnersIcon = hsl(240, 30, 60),
    botIcon = hsl(180, 8, 65),
    presenceActive = Color(0xFF43A35E),
    presenceIdle = Color(0xFFF5B266),
    presenceOffline = Color(0xFFBCC0CF),
    presenceDeactivated = hsl(0, 0, 50),
)

val DarkColors = ZulixColors(
    isDark = true,
    background = hsl(0, 0, 11),
    navigation = hsl(0, 0, 13),
    messageBackground = hsl(0, 0, 13.5),
    directMessageBackground = hsl(46, 7, 13.5), // 16 in the web app, as light as the bars in feeds
    directMessageHeader = hsl(46, 15, 20),
    row = hsl(0, 0, 14),
    text = hsl(0, 0, 87),
    textStrong = Color.White,
    textMuted = hsl(0, 0, 62),
    sectionHeading = hsl(0, 0, 62),
    icon = hsl(240, 35, 68),
    divider = hsl(0, 0, 100, 10),
    countBadge = hsl(240, 10, 50, 35),
    countBadgeText = hsl(0, 0, 100, 85),
    quietBadgeText = hsl(240, 15, 65),
    tabBadge = Color(0xFF6A6A98), // 3.2:1 on the bar, 5.0:1 with white
    tabBadgeText = Color.White,
    composeArea = hsl(228, 11, 17),
    floating = hsl(228, 11, 25),
    floatingBorder = hsl(0, 0, 100, 16),
    composeField = hsl(228, 11, 13.6),
    composeBorder = hsl(0, 0, 0, 80),
    sendButton = hsl(245, 55, 50), // 7.9:1 with white
    onSendButton = Color.White,
    fab = Color(0xFF4A4480),
    onFab = Color(0xFFE4DFFF), // 6.7:1
    selected = Color(0xFF35315C),
    onSelected = Color(0xFFD5CFFF), // 8:1
    searchField = Color(0xFF2B2B2D),
    searchFieldActive = Color(0xFF333336),
    topicBar = Color(0xFF2B2B2D),
    topicBarLine = Color(0xFF3B3B3F),
    feedBackground = hsl(0, 0, 11),
    feedTopBar = hsl(0, 0, 13),
    card = Color(0xFF303034),
    unreadCard = Color(0xFF3B3B42),
    sheet = Color(0xFF2A2A2D),
    sheetButton = Color(0xFF3A3A3F),
    brandText = hsl(246, 96, 79),
    menuIcon = hsl(240, 35, 60),
    scrollButtonIcon = hsl(244, 96, 82),
    inputFocus = hsl(0, 0, 100, 50),
    inputPill = hsl(240, 65, 60, 38),
    sheetField = hsl(0, 0, 20),
    modal = hsl(0, 0, 14),
    popover = hsl(0, 0, 17),
    errorBackground = hsl(0, 52, 18),
    link = hsl(200, 100, 50),
    linkActive = hsl(200, 100, 80),
    alertWord = hsl(18, 100, 75),
    alertWordText = Color.Black,
    linkAlertWord = hsl(210, 100, 25),
    insertedText = hsl(122, 100, 81),
    inserted = hsl(120, 64, 95, 30),
    deletedText = hsl(0, 90, 67),
    deleted = hsl(7, 54, 62, 38),
    changedLink = hsl(200, 100, 85.49),
    codeInMention = hsl(0, 0, 100, 8),
    code = hsl(0, 0, 100, 8),
    codeText = hsl(0, 0, 100, 85),
    codeBlock = hsl(0, 0, 100, 4),
    quoteBar = hsl(0, 0, 87, 40),
    tableHeader = hsl(0, 0, 0, 50),
    tableBorder = hsl(0, 0, 33),
    timeChip = hsl(0, 0, 0, 20),
    timeRing = hsl(0, 0, 0, 40),
    directMentionBackground = hsl(240, 13, 16),
    groupMentionBackground = hsl(180, 13, 14),
    directMentionChip = hsl(240, 52, 60, 25),
    groupMentionChip = hsl(183, 52, 40, 20),
    directMentionText = hsl(240, 100, 88),
    otherMentionText = hsl(0, 0, 100, 80),
    groupMentionText = hsl(184, 52, 63),
    star = hsl(41, 100, 47),
    error = hsl(7, 100, 74),
    reactionBackground = hsl(0, 0, 0, 30),
    reactionBackgroundYours = hsl(0, 0, 0, 80),
    reactionBorder = hsl(0, 0, 100, 15),
    reactionBorderYours = hsl(0, 0, 100, 70),
    reactionText = hsl(0, 0, 100, 80),
    dmPartnersIcon = hsl(240, 35, 58),
    botIcon = hsl(180, 5, 50),
    presenceActive = Color(0xFF4CDC75),
    presenceIdle = Color(0xFFAE640A),
    presenceOffline = Color(0xFF545764),
    presenceDeactivated = hsl(0, 0, 50),
)
