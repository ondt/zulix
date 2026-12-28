package dev.ondt.zulix.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Every color of the app, by name. docs/colors.md says what each one is for and how to choose. Screens don't take them from
 * here, but by what they're for: from Material's roles (ColorRoles.kt) and from [ZulixColors].
 *
 * The only colors written elsewhere aren't ours to choose: those of channels, of formulas, and of the app's icons, which
 * Android reads from its resources.
 */
@Immutable
internal class Palette(
    val isDark: Boolean,
    /** What everything lies on. */
    val page: Color,
    /** Rows and messages. */
    val row: Color,
    /** Bottom sheets. */
    val sheet: Color,
    /** On a sheet or the page. On light it's as white as [row], so on one of those it has to be [raisedMore]. */
    val raised: Color,
    /** One step further. */
    val raisedMore: Color,
    /** A row with something unread. */
    val unread: Color,
    /** A shape on [unread]. */
    val unreadMore: Color,
    /** What says that something is new: the @, the time, the strip, the dot, a counter on a tab. */
    val unreadMark: Color,
    /** Behind the number of unread messages. */
    val unreadFill: Color,
    /** Thin lines. */
    val line: Color,
    /** Edges that matter, and neutral dots. */
    val outline: Color,
    /** Text of what's muted, without any hue. */
    val mutedText: Color,
    /** Icons of what's muted, without any hue. */
    val mutedIcon: Color,
    /** The second level, for text and icons. */
    val quietText: Color,
    /** The first level. */
    val text: Color,
    /** Names and titles. */
    val strongText: Color,
    /** The accent, as text, a mark or a small fill. */
    val violet: Color,
    /** The main action, and what's chosen among others. */
    val violetFill: Color,
    /** What's on, or names a person. */
    val violetSoft: Color,
    /** On [violet]. */
    val onViolet: Color,
    /** On [violetFill] and [violetSoft]. */
    val onVioletFill: Color,
    /** A message that mentions you. */
    val violetTint: Color,
    /** What deletes or has failed. */
    val red: Color,
    val redTint: Color,
    /** A warning, as text. */
    val amber: Color,
    /** Idle. */
    val amberMark: Color,
    val star: Color,
    /** Warnings and found words. */
    val amberTint: Color,
    /** What was added, as text. */
    val green: Color,
    /** Active. */
    val greenMark: Color,
    val greenTint: Color,
    /** Groups and votes. */
    val teal: Color,
    /** A message that mentions a group. */
    val tealTint: Color,
    /** A mention of a group, and your vote. */
    val tealFill: Color,
    /** Links, in messages and in topic names. */
    val blue: Color,
    /** In charts, everyone or all people. */
    val chartBlue: Color,
    /** In charts, bots. */
    val chartYellow: Color,
    /** In charts, you. */
    val chartRed: Color,
) {
    // One see-through neutral in three strengths, for shapes in messages, whose backgrounds differ.

    /** Large shapes, such as blocks of code. */
    val faint = text.copy(alpha = 0.05f)

    /** Small ones, such as code in a line of text. */
    val soft = text.copy(alpha = 0.07f)

    /** Your own reaction. */
    val strong = text.copy(alpha = 0.14f)

    /** The violet over what was asked for, such as a message, whose background may be [violetTint]. */
    val pulse = violet.copy(alpha = 0.2f)

    /** Other reactions, darker than the message on both themes. */
    val sunken = if (isDark) Color.Black.copy(alpha = 0.3f) else page
}

internal val DarkPalette = Palette(
    isDark = true,
    page = Color(0xFF131316),
    row = Color(0xFF1C1C20),
    sheet = Color(0xFF1C1C20),
    raised = Color(0xFF2A292F),
    raisedMore = Color(0xFF35343C),
    unread = Color(0xFF2B2A39),
    unreadMore = Color(0xFF3F3E53),
    unreadMark = Color(0xFFA9A4E0),
    unreadFill = Color(0xFF52506F),
    line = Color(0xFF4A4A50),
    outline = Color(0xFF7F7F89),
    mutedText = Color(0xFF8E8E8E),
    mutedIcon = Color(0xFF6A6A6A),
    quietText = Color(0xFFABABBA),
    text = Color(0xFFE6E6EA),
    strongText = Color(0xFFFAFAFB),
    violet = Color(0xFFAA9EF9),
    violetFill = Color(0xFF4D4583),
    violetSoft = Color(0xFF383559),
    onViolet = Color(0xFF15102F),
    onVioletFill = Color(0xFFE2E1FF),
    violetTint = Color(0xFF2A2840),
    red = Color(0xFFF89286),
    redTint = Color(0xFF4D2623),
    amber = Color(0xFFF4AE55),
    amberMark = Color(0xFFF4AE55),
    star = Color(0xFFF4AE55),
    amberTint = Color(0xFF523915),
    green = Color(0xFF76CE90),
    greenMark = Color(0xFF76CE90),
    greenTint = Color(0xFF1F3A29),
    teal = Color(0xFF82CDCD),
    tealTint = Color(0xFF1B3131),
    tealFill = Color(0xFF1B494B),
    blue = Color(0xFF68B5F5),
    chartBlue = Color(0xFF5A9AEA),
    chartYellow = Color(0xFFC39620),
    chartRed = Color(0xFFD4513C),
)

internal val LightPalette = Palette(
    isDark = false,
    page = Color(0xFFF3F3F8),
    row = Color(0xFFFFFFFF),
    sheet = Color(0xFFEEEDF4),
    raised = Color(0xFFFFFFFF),
    raisedMore = Color(0xFFE1E0EA),
    unread = Color(0xFFE9E6FD),
    unreadMore = Color(0xFFD1CCED),
    unreadMark = Color(0xFF61589B),
    unreadFill = Color(0xFFC3BFD7),
    line = Color(0xFFCECCD5),
    outline = Color(0xFF7B7A86),
    mutedText = Color(0xFF666666),
    mutedIcon = Color(0xFF8C8C8C),
    quietText = Color(0xFF585666),
    text = Color(0xFF1E1D24),
    strongText = Color(0xFF0B0B0F),
    violet = Color(0xFF5B49AF),
    violetFill = Color(0xFFCDC3FC),
    violetSoft = Color(0xFFDAD3FC),
    onViolet = Color(0xFFFFFFFF),
    onVioletFill = Color(0xFF291B63),
    violetTint = Color(0xFFEBE7FF),
    red = Color(0xFFB7281F),
    redTint = Color(0xFFFCDEDC),
    amber = Color(0xFF8C5007),
    amberMark = Color(0xFFC86906),
    star = Color(0xFFE69B05),
    amberTint = Color(0xFFFADBAC),
    green = Color(0xFF1C6F3A),
    greenMark = Color(0xFF2E9250),
    greenTint = Color(0xFFCDF1D8),
    teal = Color(0xFF0C6468),
    tealTint = Color(0xFFD0EFEE),
    tealFill = Color(0xFFB0E3E3),
    blue = Color(0xFF1064A3),
    chartBlue = Color(0xFF2F78C4),
    chartYellow = Color(0xFFB58105),
    chartRed = Color(0xFFC2412E),
)

/** Over the app, behind a sheet, a dialog or a screen on its way. */
internal val Veil = Color.Black.copy(alpha = 0.32f)

/** The same in both themes, for what's on a picture or a video, which are always shown on black. */
internal object OnPicture {
    val behind = Color.Black

    /** Behind buttons and text on a picture, whatever its colors. */
    val bar = Color.Black.copy(alpha = 0.65f)
    val text = Color.White
    val quietText = Color.White.copy(alpha = 0.85f)

    /** The rest of a bar that fills up. */
    val track = Color.White.copy(alpha = 0.3f)
}
