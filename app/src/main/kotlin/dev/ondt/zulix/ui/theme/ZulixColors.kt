package dev.ondt.zulix.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.colorspace.connect
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.util.lerp
import dev.ondt.zulix.core.api.DEFAULT_CHANNEL_COLOR
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Colors by what they're for, where Material's roles (ColorRoles.kt) have no name for it. All come from the [Palette]. Most
 * are for messages.
 */
@Immutable
class ZulixColors internal constructor(private val palette: Palette) {
    val isDark = palette.isDark

    // Messages, and what's around them in a feed.

    val messageBackground = palette.row

    /** Behind a feed's messages, which are blocks on it. */
    val feedBackground = palette.page

    /** The bar above each conversation's messages in a feed. With nothing else between them, it sets them apart. */
    val topicBar = feedBackground

    /** The card of a note below a feed's newest message, and below a conversation's. It has the color of rows, unless it's on that. */
    val noteOnFeed = palette.row
    val noteOnMessages = palette.raisedOnRow
    val directMentionBackground = palette.violetTint
    val groupMentionBackground = palette.tealTint

    /** Over what a link or the like led to, for a moment. */
    val pulse = palette.pulse

    /** Beside a message that's new. */
    val unreadStrip = palette.unreadMark

    /** For names and titles: a bit stronger than the text beside them. */
    val textStrong = palette.strongText

    /** The icon by a bot's name. */
    val botIcon = palette.outline
    val star = palette.star

    /** Of a message by someone muted. */
    val mutedSender = palette.mutedText

    // Lists.

    /** A row with something new in it, among others without. */
    val unreadCard = palette.unread

    /** A shape on [unreadCard]. */
    val unreadCardHighest = palette.unreadMore

    /** Of a muted row, also in a list where others stand out for what's unread. */
    val muted = MutedColors(
        row = palette.page,
        name = palette.mutedText,
        icon = palette.mutedIcon,
        pictureAlpha = if (isDark) 0.4f else 0.45f,
    )
    private val mutedCounter = CounterColors(
        fill = palette.faint,
        digits = palette.mutedText,
        mention = palette.mutedIcon,
        time = palette.mutedText,
    )

    /** One step from what it's on: violet on [unreadCard], which is violet too, and gray elsewhere. */
    private val counter = CounterColors(
        fill = palette.raisedMore,
        digits = palette.text,
        mention = palette.quietText,
        time = palette.quietText,
    )
    private val counterOnUnread = counter.copy(fill = palette.unreadMore)

    /** Of an unread counter that's on [background], fainter if it only counts what's muted. */
    fun counter(isMuted: Boolean = false, background: Color = Color.Unspecified): CounterColors = when {
        isMuted -> mutedCounter
        background == unreadCard -> counterOnUnread
        else -> counter
    }

    /** That there's something new in another organization. */
    val newsDot = palette.unreadMark

    /** Of an unread counter on a tab, or the dot in its place. It covers part of a gray icon, where a gray one would be hard to see. */
    val tabCounter = palette.unreadMark
    val tabCounterDigits = if (isDark) palette.page else palette.row

    /** Across the bottom of a page, whose list ends above it. */
    val bottomBanner = palette.raisedOnRow

    // Fields and what opens from them. A field in use is always the brighter one.

    /** A field on the page, and a bar on messages. */
    val fieldAtRest = palette.raisedOnRow
    val fieldInUse = palette.brightest

    /** The emoji picker above a message box, and what's around the box then. */
    val pickerPanel = if (isDark) palette.raised else palette.sheet

    /** The message box and rows of emoji on the [pickerPanel]. */
    val onPickerPanel = palette.brightest

    // In messages.

    /** Links in messages, in topic names, and wherever else something looks like one. */
    val link = palette.blue

    /** Below a [link], or below one in a [color] of its own. */
    fun linkUnderline(color: Color = link): Color = color.copy(alpha = 0.35f)

    /** A link's text while it's pressed. */
    val linkActive = palette.text

    /** Behind an alert word and a word that was searched for. */
    val foundWord = palette.amberTint

    /** What an edit put in, in a message's history. */
    val insertedText = palette.green
    val inserted = palette.greenTint

    /** What an edit took out. */
    val deletedText = palette.red
    val deleted = palette.redTint

    /** Inline code. */
    val code = palette.soft
    val codeText = palette.text
    val codeBlock = palette.faint

    /** The bar beside a quote, and every line drawn in a message. */
    val line = palette.line
    val tableHeader = palette.faint
    val timeChip = palette.soft

    /** Behind a picture or video that isn't there, and around one. */
    val mediaFrame = palette.faint

    /** In the place of an emoji or a profile picture that isn't there. */
    val placeholder = palette.soft

    /** Behind "Show more" and an audio player, whose text and buttons are Material's primary. */
    val messageButton = palette.soft

    /** A mention of you. */
    val directMentionText = palette.violet

    /** Behind a mention of a person, whoever it is. */
    val directMentionChip = palette.violetSoft

    /** A mention of someone else, or of a group you aren't in. */
    val otherMentionText = palette.text
    val groupMentionText = palette.teal
    val groupMentionChip = palette.tealFill
    val reactionBackground = palette.sunken
    val reactionBorder = palette.line
    val reactionBackgroundYours = palette.strong
    val reactionBorderYours = palette.quietText
    val reactionText = palette.text

    /** Math that KaTeX can't read, shown as it was written. */
    val brokenMath = palette.quietText

    // Polls, to-do lists and their forms.

    /** The number of votes, ticks, and "Add". */
    val vote = palette.teal

    /** Behind the number of votes, if one is yours. */
    val yourVote = palette.tealFill

    /** Around that number and "Add". */
    val voteBorder = palette.tealFill

    /** On [vote]. */
    val onVote = palette.onViolet

    /** Behind the buttons of a poll or to-do list. */
    val widgetButton = palette.soft

    /** Around a box to tick, and a field to add something. */
    val widgetEdge = palette.outline

    // Charts. Text beside them never has these colors.

    val chartEveryone = palette.chartBlue
    val chartBots = palette.chartYellow
    val chartYou = palette.chartRed

    /** Behind the name of a line that shows. Every color of a line has a contrast of 3:1 on it, unlike on raisedMore on light. */
    val chartLegend = if (isDark) palette.raised else palette.page

    // Everything else.

    /** The group icon in a notification. */
    val dmPartnersIcon = palette.violet

    /** What stands in for someone's picture in a notification. */
    val noPicture = palette.quietText

    /** The icon and the background of something to think about before going on. */
    val warning = palette.amber
    val warningContainer = palette.amberTint
    val presenceActive = palette.greenMark
    val presenceIdle = palette.amberMark
    val presenceOffline = palette.outline
    val presenceDeactivated = palette.outline

    /** The bar of a password the server takes. The darker green, for 3:1 on [strengthTrack]. */
    val strongPassword = palette.green

    /** The rest of that bar. */
    val strengthTrack = palette.line

    // Channels, whose colors people choose from more than the palette has.

    /** The tint behind a symbol in [icon], where it stands alone: the page with some of it. */
    fun iconShade(icon: Color): Color = lerpLab(palette.page, icon, if (isDark) 0.38f else 0.22f)

    /** The same for a channel's. */
    fun recipientBar(channelColor: String): Color = iconShade(channelIcon(channelColor))

    /**
     * The color of a channel's symbol. On dark it's the channel's own, made lighter only where black, navy and the like would
     * nearly disappear. On light it's a little darker and stronger, unless it's dark already, see [lightIcon].
     */
    fun channelIcon(channelColor: String): Color =
        channelIcons.getOrPut(Triple(channelColor, null, isDark)) { channelIconNow(parseHex(channelColor)) }

    /** The same without keeping it, for a [color] that's only tried out. */
    fun channelIconNow(color: Color): Color =
        if (isDark) shiftedUntilVisible(color, palette.raisedMore, isLighter = true) else lightIcon(color)

    /** The same on [fill], a strong color of its own that sets it off from the list it's in, such as a pill's. */
    fun channelIconOn(fill: Color, channelColor: String): Color = channelIcons.getOrPut(Triple(channelColor, fill, isDark)) {
        shiftedUntilVisible(channelIcon(channelColor), fill, isDark)
    }
}

/** Nothing is further from the page: a field in use, and the box and rows on a panel. */
private val Palette.brightest get() = if (isDark) raisedMore else row

/** What has to be told from a row it's on. */
internal val Palette.raisedOnRow get() = if (isDark) raised else raisedMore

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
 * Every color of a muted row but its counter's, which [ZulixColors.counter] has. All are grays, so that it can't be taken for a
 * row with something new in it.
 */
@Immutable
data class MutedColors(
    /** Behind it: the page's own color, so it looks like less than the rows around it. */
    val row: Color,
    /** Of all its text. */
    val name: Color,
    /** Of its icons, but for the pictures. */
    val icon: Color,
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

/** By the channel's color, the strong color the symbol is on, if any, and the theme. Each is worked out once and kept. */
private val channelIcons = ConcurrentHashMap<Triple<String, Color?, Boolean>, Color>()

private const val MIN_ICON_CONTRAST = 3f

/** The color, lighter or darker in small steps of HSL lightness, which keeps blue blue, until it can be seen on [behind]. */
private fun shiftedUntilVisible(color: Color, behind: Color, isLighter: Boolean): Color {
    if (contrast(color, behind) >= MIN_ICON_CONTRAST) return color
    for (step in 1..100) {
        val candidate = darkenedHsl(color, (if (isLighter) -step else step) / 100f)
        if (contrast(candidate, behind) >= MIN_ICON_CONTRAST) return candidate
    }
    return if (isLighter) Color.White else Color.Black
}

/** On white. The name beside a symbol is easy to read, so it needs less than the 3:1 of one that's alone. */
private const val MIN_LIGHT_ICON_CONTRAST = 2.2f

/**
 * A channel's color on light: close to the real one, only as much darker as it has to be, and up to a fifth stronger. They
 * get a lightness from 0.585 to 0.75 in OKLCH, a lighter one still a lighter one. Orange stays a little lighter, as it looks brown
 * sooner than the rest, and yellow turns a little towards it, or it would become olive. A color that's already as dark as
 * its target stays as it is.
 */
private fun lightIcon(color: Color): Color {
    val (lightness, a, b) = ToOklab.transform(color.red, color.green, color.blue)
    val ownChroma = hypot(a, b)
    val ownHue = Math.toDegrees(atan2(b, a).toDouble()).toFloat().mod(360f)
    val nearOrange = max(0f, 1 - abs(ownHue - 68) / 20)
    var target = 0.585f + ((lightness - 0.6f) / 0.32f).coerceIn(0f, 1f) * 0.165f + 0.035f * nearOrange
    if (lightness <= target) return color
    // A color that hardly gets darker gets less of the other changes too, or it would differ from a similar one that's kept.
    val amount = min((lightness - target) / 0.015f, 1f)
    val hue = if (ownHue > 60 && ownHue < 112) ownHue - (ownHue - 60) * 0.16f * amount else ownHue
    val chroma = if (ownChroma > 0.03f) lerp(ownChroma, max(ownChroma, min(ownChroma * 1.2f, 0.2f)), amount) else ownChroma
    while (true) {
        val icon = oklch(target, chroma, hue)
        if (contrast(icon, Color.White) >= MIN_LIGHT_ICON_CONTRAST) return icon
        target -= 0.003f
    }
}

/** With as much of the [chroma] as sRGB has at that [lightness]. */
private fun oklch(lightness: Float, chroma: Float, hue: Float): Color {
    val angle = Math.toRadians(hue.toDouble()).toFloat()
    var strength = chroma
    while (true) {
        val rgb = FromOklab.transform(lightness, strength * cos(angle), strength * sin(angle))
        if (strength == 0f || rgb.all { it in -0.001f..1.001f }) {
            return Color(rgb[0].coerceIn(0f, 1f), rgb[1].coerceIn(0f, 1f), rgb[2].coerceIn(0f, 1f))
        }
        strength = max(0f, strength - 0.001f)
    }
}

private val ToOklab = ColorSpaces.Srgb.connect(ColorSpaces.Oklab)
private val FromOklab = ColorSpaces.Oklab.connect(ColorSpaces.ExtendedSrgb)

private fun contrast(a: Color, b: Color): Float = contrast(a.luminance(), b.luminance())

/** The contrast of two colors by their luminance, from 1 to 21. */
internal fun contrast(a: Float, b: Float): Float = (max(a, b) + 0.05f) / (min(a, b) + 0.05f)

private fun parseHex(hex: String): Color =
    Color(0xFF000000 or (hex.removePrefix("#").toLongOrNull(16) ?: DEFAULT_CHANNEL_COLOR.removePrefix("#").toLong(16)))

/** Mixes two colors in CIELAB. */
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

/** [ZulixTheme] has one of them. Only for where there's none, such as notifications. */
val LightColors = ZulixColors(LightPalette)
val DarkColors = ZulixColors(DarkPalette)
