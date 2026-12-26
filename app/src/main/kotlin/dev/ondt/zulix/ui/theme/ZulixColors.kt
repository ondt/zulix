package dev.ondt.zulix.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Colors with a meaning Material's roles (ColorRoles.kt) have no name for. Most are the web app's, from
 * app_variables.css, and most are for messages.
 */
@Immutable
data class ZulixColors(
    val isDark: Boolean,
    /** It and the other backgrounds in a feed are a [FeedLook]'s. */
    val messageBackground: Color,
    /** In messages, for names and titles: a bit stronger than their text. */
    val textStrong: Color,
    /** Of unread counters on rows and tabs. [CounterLook] has both sets. */
    val counter: CounterColors,
    /** Fainter, if it only counts what's muted. */
    val mutedCounter: CounterColors,
    /** In the place of an emoji that takes long to load. */
    val emojiPlaceholder: Color,
    /** The bar above each conversation's messages in a feed. */
    val topicBar: Color,
    /** Behind a feed's messages, so between them and the next [topicBar]. */
    val feedBackground: Color,
    /** A row with something new in it, among others without: lighter than them on dark, and the same on light. */
    val unreadCard: Color,
    /** A shape on [unreadCard], as far from it as surfaceContainerHighest is from the other rows. */
    val unreadCardHighest: Color,
    /** Of a muted row, also in a list where others stand out for what's unread. */
    val muted: MutedColors,
    /** The emoji picker above a message box, and what's around the box then: one step from the messages. */
    val pickerPanel: Color,
    /** The message box on the [pickerPanel]. */
    val boxOnPanel: Color,
    /** The rows of emoji found there. */
    val rowOnPanel: Color,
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
    /** The buttons of a message's audio player, and how much of it has played. */
    val audioPlayer: Color,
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
    val reactionBackground: Color,
    val reactionBackgroundYours: Color,
    val reactionBorder: Color,
    val reactionBorderYours: Color,
    val reactionText: Color,
    /** The group icon in a notification: the web app's --color-left-sidebar-dm-partners-icon. */
    val dmPartnersIcon: Color,
    /** The bot icon by a bot's name: the web app's --color-icon-bot (components.css). */
    val botIcon: Color,
    /** The icon and the background of something to think about before going on, for which Material has no role. */
    val warning: Color,
    val warningContainer: Color,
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
     * The web app's privacy icon color: a channel's own color, the readable one on dark and 12 points
     * darker in HSL on light.
     */
    private fun webChannelIcon(channelColor: String): Color = readable(channelColor).let { if (isDark) it else darkenedHsl(it, 0.12f) }

    /** The lightest of the backgrounds channel symbols are drawn on. */
    private val lightestBehindIcons: Color = if (isDark) DarkRoles.surfaceContainerHighest else LightRoles.surface

    /**
     * The color of a channel's symbol: [webChannelIcon]. On dark, black, navy and the like would nearly disappear
     * on that, so they're made lighter until they stand out from [lightestBehindIcons] by [MIN_ICON_CONTRAST].
     * On light even the palest are about as visible as those Zulip gives channels itself.
     */
    fun channelIcon(channelColor: String): Color = channelIcons.getOrPut(channelColor to lightestBehindIcons) {
        val icon = webChannelIcon(channelColor)
        if (isDark) shiftedUntilVisible(icon, lightestBehindIcons, isLighter = true) else icon
    }

    /**
     * The same on [fill], a strong color of its own that sets it off from the list it's in, such as a pill's. It has to stand
     * out a little more there, as that has a hue too.
     */
    fun channelIconOn(fill: Color, channelColor: String): Color = channelIcons.getOrPut(channelColor to fill) {
        shiftedUntilVisible(webChannelIcon(channelColor), fill, isDark, MIN_ICON_CONTRAST_ON_FILL)
    }

    /** A small shape's [color], lighter on dark or darker on light until it stands out from every row by [MIN_ICON_CONTRAST]. */
    fun visible(color: Color): Color = visibleColors.getOrPut(color to unreadCard) { shiftedUntilVisible(color, unreadCard, isDark) }

    fun counter(isMuted: Boolean): CounterColors = if (isMuted) mutedCounter else counter
}

/** An unread counter and the @ beside it, which belong together, and the time in the same row. */
@Immutable
data class CounterColors(
    /** May be see-through, as rows differ. */
    val fill: Color,
    val digits: Color,
    /** Never louder than the counter. */
    val mention: Color,
    val time: Color,
)

/**
 * Every color of a muted row but its counter's, [ZulixColors.mutedCounter]. All are grays, so that it can't be taken for a
 * row with something new in it.
 */
@Immutable
data class MutedColors(
    /** Behind it: the page's own color, so it looks like less than the rows around it. */
    val row: Color,
    /** Of what it's called: 4.6:1. */
    val name: Color,
    /** Of everything else: 3.1:1. */
    val details: Color,
    /** How much is left of a person's picture. */
    val pictureAlpha: Float,
) {
    /** Draws an emoji in gray. */
    val emojiFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

    /** Draws a person's picture in gray and fainter. */
    val pictureFilter = ColorFilter.colorMatrix(
        ColorMatrix().apply {
            setToSaturation(0f)
            this[3, 3] = pictureAlpha
        },
    )

    /** What [pictureFilter] makes of a [color] on [row], for what's drawn in the place of a picture or on one. */
    fun inPicture(color: Color): Color {
        // The matrix's own weights.
        val gray = 0.213f * color.red + 0.715f * color.green + 0.072f * color.blue
        return Color(gray, gray, gray, color.alpha * pictureAlpha).compositeOver(row)
    }
}

/** How much of a channel's color a shade gets, on the dark and light theme, on the web app's scale. [BAR] is its recipient bar. */
private enum class ChannelShade(val dark: Float, val light: Float) {
    BAR(0.38f, 0.22f),
}

/** By the channel's color and the lightest background behind it, which differs by theme. Each is worked out once and kept. */
private val channelIcons = ConcurrentHashMap<Pair<String, Color>, Color>()

/** By the color and what it's on. */
private val visibleColors = ConcurrentHashMap<Pair<Color, Color>, Color>()

/**
 * On the lightest background. Just under the weakest color Zulip gives channels itself, #a47462 with 3.26:1, so that all
 * of those stay as they are and no other is harder to see. On the darker backgrounds, which most rows have, it's more.
 */
private const val MIN_ICON_CONTRAST = 3.25f

private const val MIN_ICON_CONTRAST_ON_FILL = 3.9f

/** The color, lighter or darker in small steps of HSL lightness, which keeps blue blue, until its contrast on [behind] is [enough]. */
private fun shiftedUntilVisible(color: Color, behind: Color, isLighter: Boolean, enough: Float = MIN_ICON_CONTRAST): Color {
    if (contrast(color, behind) >= enough) return color
    for (step in 1..100) {
        val candidate = darkenedHsl(color, (if (isLighter) -step else step) / 100f)
        if (contrast(candidate, behind) >= enough) return candidate
    }
    return if (isLighter) Color.White else Color.Black
}

private fun contrast(a: Color, b: Color): Float = contrast(a.luminance(), b.luminance())

/** The contrast of two colors by their luminance, from 1 to 21. */
internal fun contrast(a: Float, b: Float): Float = (max(a, b) + 0.05f) / (min(a, b) + 0.05f)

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
    messageBackground = LightRoles.surfaceContainer,
    textStrong = Color.Black,
    counter = CounterLook.GRAY.light,
    mutedCounter = CounterColors(
        fill = hsl(240, 10, 50, 12),
        digits = Color(0xFF757579),
        mention = Color(0xFF8A8A90),
        time = Color(0xFF8A8A90),
    ),
    emojiPlaceholder = hsl(240, 10, 50, 20),
    topicBar = LightRoles.surface,
    feedBackground = LightRoles.surface,
    unreadCard = LightRoles.surfaceContainer,
    unreadCardHighest = LightRoles.surfaceContainerHighest,
    muted = MutedColors(
        row = LightRoles.surface,
        name = Color(0xFF757579),
        details = Color(0xFF929296),
        pictureAlpha = 0.45f,
    ),
    pickerPanel = LightRoles.surfaceContainerHigh,
    boxOnPanel = LightRoles.surfaceDim, // 4.6:1 with a hint in it
    rowOnPanel = LightRoles.surfaceContainerLow,
    link = hsl(200, 100, 32), // 36 in the web app, too light on a mention's background
    linkActive = hsl(200, 100, 26),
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
    audioPlayer = hsl(240, 30, 40),
    tableHeader = hsl(0, 0, 93),
    tableBorder = hsl(0, 0, 80),
    timeChip = hsl(0, 0, 93),
    timeRing = hsl(0, 0, 80),
    directMentionBackground = Color(0xFFE8E6FF),
    groupMentionBackground = Color(0xFFD6EDEB),
    directMentionChip = hsl(240, 70, 70, 20),
    groupMentionChip = hsl(183, 60, 45, 18),
    directMentionText = hsl(240, 52, 45),
    otherMentionText = hsl(0, 0, 15),
    groupMentionText = hsl(183, 52, 26),
    star = hsl(41, 100, 47),
    reactionBackground = Color.White,
    reactionBackgroundYours = Color.White,
    reactionBorder = hsl(0, 0, 0, 10),
    reactionBorderYours = hsl(0, 0, 0, 45),
    reactionText = hsl(210, 20, 25),
    dmPartnersIcon = hsl(240, 30, 60),
    botIcon = hsl(180, 8, 65),
    warning = Color(0xFF7A5200), // 5.9:1
    warningContainer = Color(0xFFF6ECD3),
    presenceActive = Color(0xFF43A35E),
    presenceIdle = Color(0xFFF5B266),
    presenceOffline = Color(0xFF858999), // darker than the web app's, whose thin ring is hard to see here
    presenceDeactivated = hsl(0, 0, 50),
)

val DarkColors = ZulixColors(
    isDark = true,
    messageBackground = DarkRoles.surfaceContainer,
    textStrong = Color.White,
    counter = CounterLook.GRAY.dark,
    mutedCounter = CounterColors(
        fill = hsl(240, 10, 50, 22),
        digits = Color(0xFF7E7E82),
        mention = Color(0xFF6C6C72),
        time = Color(0xFF6C6C72),
    ),
    emojiPlaceholder = hsl(240, 10, 50, 35),
    topicBar = DarkRoles.surface,
    feedBackground = DarkRoles.surface,
    unreadCard = Color(0xFF292935), // 1.2:1 from the other rows
    unreadCardHighest = Color(0xFF3B3B4A),
    muted = MutedColors(
        row = DarkRoles.surface,
        name = Color(0xFF7E7E82),
        details = Color(0xFF636367),
        pictureAlpha = 0.4f,
    ),
    pickerPanel = Color(0xFF25252B), // surfaceContainerHigh is too near the box on it
    boxOnPanel = DarkRoles.surfaceContainerHighest,
    rowOnPanel = DarkRoles.surfaceContainerHighest,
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
    audioPlayer = hsl(240, 35, 68),
    tableHeader = hsl(0, 0, 0, 50),
    tableBorder = hsl(0, 0, 33),
    timeChip = hsl(0, 0, 0, 20),
    timeRing = hsl(0, 0, 0, 40),
    directMentionBackground = Color(0xFF2A2A3D),
    groupMentionBackground = Color(0xFF1F3232),
    directMentionChip = hsl(240, 52, 60, 25),
    groupMentionChip = hsl(183, 52, 40, 20),
    directMentionText = hsl(240, 100, 88),
    otherMentionText = hsl(0, 0, 100, 80),
    groupMentionText = hsl(184, 52, 63),
    star = hsl(41, 100, 47),
    reactionBackground = hsl(0, 0, 0, 30),
    reactionBackgroundYours = hsl(0, 0, 0, 80),
    reactionBorder = hsl(0, 0, 100, 15),
    reactionBorderYours = hsl(0, 0, 100, 70),
    reactionText = hsl(0, 0, 100, 80),
    dmPartnersIcon = hsl(240, 35, 58),
    botIcon = hsl(180, 5, 50),
    warning = Color(0xFFF2C76B), // 8.2:1
    warningContainer = Color(0xFF3A2F14),
    presenceActive = Color(0xFF4CDC75),
    presenceIdle = Color(0xFFAE640A),
    presenceOffline = Color(0xFFA3A6B5), // lighter than the web app's, for the same reason
    presenceDeactivated = hsl(0, 0, 50),
)
