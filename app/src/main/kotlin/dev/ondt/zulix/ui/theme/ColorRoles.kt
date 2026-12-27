package dev.ondt.zulix.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// Material's roles, filled from the palette.
//
// What's chosen, switched on or marked has one of two violet fills. secondaryContainer is for the page, a sheet, and rows and
// messages on them. primaryContainer is for the floating button, for the one row chosen among others, and on everything nearer
// to the first in brightness: fields, the message box and its panel, menus and dialogs. Material's defaults there have to be
// changed to it. Its menus use tertiaryContainer, so that's the same. Filled buttons have Material's own primary.
//
// Its scrim is black already, and gets the [Veil]'s strength where it's drawn.

internal val DarkRoles = with(DarkPalette) { darkColorScheme().filled(this, other = LightPalette, brightest = raisedMore) }

internal val LightRoles = with(LightPalette) { lightColorScheme().filled(this, other = DarkPalette, brightest = row) }

/** [other] is the palette of the other theme, as a snackbar has its colors. */
private fun ColorScheme.filled(palette: Palette, other: Palette, brightest: Color) = copy(
    primary = palette.violet,
    onPrimary = palette.onViolet,
    primaryContainer = palette.violetFill,
    onPrimaryContainer = palette.onVioletFill,
    inversePrimary = other.violet,
    secondary = palette.violet,
    onSecondary = palette.onViolet,
    secondaryContainer = palette.violetSoft,
    onSecondaryContainer = palette.onVioletFill,
    tertiary = palette.violet,
    onTertiary = palette.onViolet,
    tertiaryContainer = palette.violetFill,
    onTertiaryContainer = palette.onVioletFill,
    background = palette.page,
    onBackground = palette.text,
    surface = palette.page,
    onSurface = palette.text,
    surfaceVariant = palette.raisedMore,
    onSurfaceVariant = palette.quietText,
    surfaceTint = palette.page,
    inverseSurface = palette.text,
    inverseOnSurface = other.text,
    error = palette.red,
    onError = palette.onViolet,
    errorContainer = palette.redTint,
    onErrorContainer = palette.red,
    outline = palette.outline,
    outlineVariant = palette.line,
    surfaceDim = palette.page,
    surfaceBright = brightest,
    surfaceContainerLowest = palette.page,
    surfaceContainerLow = palette.sheet,
    surfaceContainer = palette.row,
    surfaceContainerHigh = palette.raised,
    surfaceContainerHighest = palette.raisedMore,
)
