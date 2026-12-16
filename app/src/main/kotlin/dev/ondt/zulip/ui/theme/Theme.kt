package dev.ondt.zulip.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.ondt.zulip.R
import dev.ondt.zulip.core.model.ColorScheme

private fun variable(resource: Int, weight: FontWeight, style: FontStyle = FontStyle.Normal) = Font(
    resource, weight, style,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))

val SourceSans = FontFamily(
    variable(R.font.source_sans, FontWeight.Normal),
    variable(R.font.source_sans, FontWeight.Medium),
    variable(R.font.source_sans, FontWeight.SemiBold),
    variable(R.font.source_sans, FontWeight.Bold),
    variable(R.font.source_sans_italic, FontWeight.Normal, FontStyle.Italic),
    variable(R.font.source_sans_italic, FontWeight.SemiBold, FontStyle.Italic),
    variable(R.font.source_sans_italic, FontWeight.Bold, FontStyle.Italic),
)

val SourceCode = FontFamily(
    variable(R.font.source_code, FontWeight.Normal),
    variable(R.font.source_code, FontWeight.Bold),
)

private val AppTypography = Typography().run {
    // Source Sans runs small for its size, so reading text gets a little more than Material's default.
    fun TextStyle.source(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
        copy(fontFamily = SourceSans, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = 0.sp)
    Typography(
        displayLarge = displayLarge.copy(fontFamily = SourceSans),
        displayMedium = displayMedium.copy(fontFamily = SourceSans),
        displaySmall = displaySmall.copy(fontFamily = SourceSans),
        headlineLarge = headlineLarge.copy(fontFamily = SourceSans),
        headlineMedium = headlineMedium.source(28, 34, FontWeight.SemiBold),
        headlineSmall = headlineSmall.source(24, 30, FontWeight.SemiBold),
        titleLarge = titleLarge.source(21, 26, FontWeight.SemiBold),
        titleMedium = titleMedium.source(18, 22, FontWeight.SemiBold),
        titleSmall = titleSmall.source(15, 20, FontWeight.SemiBold),
        bodyLarge = bodyLarge.source(17, 23),
        bodyMedium = bodyMedium.source(16, 21),
        bodySmall = bodySmall.source(14, 18),
        labelLarge = labelLarge.source(16, 20, FontWeight.SemiBold),
        labelMedium = labelMedium.source(13, 16, FontWeight.Medium),
        labelSmall = labelSmall.source(12, 15, FontWeight.Medium),
    )
}

private val LocalZulipColors = staticCompositionLocalOf { LightColors }

object ZulipTheme {
    val colors: ZulipColors
        @Composable @ReadOnlyComposable get() = LocalZulipColors.current
}

/** Follows the theme chosen in your Zulip settings, or the phone's if that's automatic. */
@Composable
fun ZulipTheme(scheme: ColorScheme = ColorScheme.AUTOMATIC, content: @Composable () -> Unit) {
    val isDark = when (scheme) {
        ColorScheme.AUTOMATIC -> isSystemInDarkTheme()
        ColorScheme.DARK -> true
        ColorScheme.LIGHT -> false
    }
    val colors = if (isDark) DarkColors else LightColors
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    val material = base.copy(
        primary = colors.icon,
        onPrimary = if (isDark) colors.background else colors.messageBackground,
        primaryContainer = colors.sendButton,
        onPrimaryContainer = colors.unreadBadgeText,
        secondaryContainer = colors.quietBadge,
        onSecondaryContainer = colors.text,
        background = colors.background,
        onBackground = colors.text,
        surface = colors.background,
        onSurface = colors.text,
        onSurfaceVariant = colors.textMuted,
        surfaceContainerLowest = colors.messageBackground,
        surfaceContainerLow = colors.navigation,
        surfaceContainer = colors.navigation,
        surfaceContainerHigh = if (isDark) colors.composeArea else colors.messageBackground,
        surfaceContainerHighest = colors.composeArea,
        outline = colors.textMuted,
        outlineVariant = colors.divider,
        error = colors.error,
    )
    CompositionLocalProvider(LocalZulipColors provides colors) {
        MaterialTheme(colorScheme = material, typography = AppTypography, content = content)
    }
}
