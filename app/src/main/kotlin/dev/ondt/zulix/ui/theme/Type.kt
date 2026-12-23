package dev.ondt.zulix.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.ondt.zulix.R

private fun variable(resource: Int, weight: FontWeight, style: FontStyle = FontStyle.Normal) = Font(
    resource,
    weight,
    style,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)

/**
 * What Zulix writes everything in, except code, math, notifications and, if chosen, messages ([MessageFont]). Bundled,
 * because a phone's own font isn't always Roboto: Samsung's phones have theirs, and one you can choose.
 */
val Roboto = FontFamily(
    variable(R.font.roboto, FontWeight.Normal),
    variable(R.font.roboto, FontWeight.Medium),
    variable(R.font.roboto, FontWeight.SemiBold),
    variable(R.font.roboto, FontWeight.Bold),
    variable(R.font.roboto_italic, FontWeight.Normal, FontStyle.Italic),
    variable(R.font.roboto_italic, FontWeight.SemiBold, FontStyle.Italic),
    variable(R.font.roboto_italic, FontWeight.Bold, FontStyle.Italic),
)

val SourceCode = FontFamily(
    variable(R.font.source_code, FontWeight.Normal),
    variable(R.font.source_code, FontWeight.Bold),
)

/** The bullets of lists and the narrow no-break space, which Roboto doesn't have (tools/generate-marks-font.py). */
val Marks = FontFamily(Font(R.font.marks))

/** Source Sans 3, the web app's font, in the version it uses. Its files are read once some text is in it. */
val SourceSans = FontFamily(
    // The web app's own weight for the time of a message.
    variable(R.font.source_sans, FontWeight(350)),
    variable(R.font.source_sans, FontWeight.Normal),
    variable(R.font.source_sans, FontWeight.Medium),
    // And for the count of a reaction with yours, in dark.
    variable(R.font.source_sans, FontWeight(550)),
    variable(R.font.source_sans, FontWeight.SemiBold),
    variable(R.font.source_sans, FontWeight.Bold),
    variable(R.font.source_sans_italic, FontWeight.Normal, FontStyle.Italic),
    variable(R.font.source_sans_italic, FontWeight.SemiBold, FontStyle.Italic),
    variable(R.font.source_sans_italic, FontWeight.Bold, FontStyle.Italic),
)

/**
 * The measures of the web app's font, Source Sans 3, in em, from the upright font at weight 400: what's drawn
 * around or beside a message's text by hand has the web app's size and place with them, whatever font the text is in.
 * They're in ems of the web app's text, so each is times [webEm].
 */
object WebFont {
    /** How far a line's own height reaches above and below the baseline (the hhea table). */
    const val ASCENT = 1f
    const val DESCENT = 0.326f

    /** The middle of a line, above the baseline: where the web app's align-self: center puts an icon in a line of text. */
    const val MIDDLE = (ASCENT - DESCENT) / 2
    const val X_HEIGHT = 0.486f

    /** The width of "0", which is CSS's ch. Every digit is as wide. */
    const val DIGIT_WIDTH = 0.497f
    const val SPACE_WIDTH = 0.2f
}

/** Material's own, in Zulix's own font. */
internal val ZulixTypography = Typography(fontFamily = Roboto)

/**
 * For messages, what's between them and the image viewer: Material's sizes and weights, on lines of Zulix's own
 * without extra room between letters. Where the web app has the same kind of
 * text, the line follows it, relative to its 16px text on a 140% line (WEB_FONT_SIZE_PX_DEFAULT and
 * WEB_LINE_HEIGHT_PERCENT_DEFAULT): bodyLarge has that text's line, and labelMedium a date divider's.
 * Zulix doesn't follow your web font size setting; the phone's font size applies on top instead.
 */
val MessageTypography = Typography().run {
    fun TextStyle.on(line: Double) = copy(fontFamily = Roboto, lineHeight = line.sp, letterSpacing = 0.sp)
    Typography(
        displayLarge = displayLarge.on(75.582),
        displayMedium = displayMedium.on(59.67),
        displaySmall = displaySmall.on(47.736),
        headlineLarge = headlineLarge.on(42.432),
        headlineMedium = headlineMedium.on(34.476),
        headlineSmall = headlineSmall.on(29.835),
        titleLarge = titleLarge.on(26.52),
        titleMedium = titleMedium.on(22.542),
        titleSmall = titleSmall.on(19.0),
        bodyLarge = bodyLarge.on(22.5),
        bodyMedium = bodyMedium.on(20.0),
        bodySmall = bodySmall.on(18.564),
        labelLarge = labelLarge.on(21.216),
        labelMedium = labelMedium.on(17.901),
        labelSmall = labelSmall.on(15.249),
    )
}

/** Code, logs and other text where every letter is as wide, in what isn't a message. */
val monospaceStyle = ZulixTypography.bodySmall.copy(fontFamily = SourceCode, letterSpacing = 0.sp)
