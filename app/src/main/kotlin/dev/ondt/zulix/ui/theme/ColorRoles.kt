package dev.ondt.zulix.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// Material's roles. The grays are Material's tones in the hue of the dark page, which is a little violet, with three
// differences. A plain message is surfaceContainer, so that lists and feeds have the same blocks: on dark that role is only
// 1.1:1 from the page, no lighter than a sheet, and what's above it is darker and more violet than Material's. The page is
// white on light. And nothing gets a tint where it floats.
//
// What's chosen, switched on or marked has one of two violet fills. secondaryContainer is for the page, a sheet, and rows and
// messages on them. Everything nearer to it in brightness needs primaryContainer: fields, the message box and its panel, menus,
// dialogs, and a chosen row among others. Material's defaults there have to be changed to it, as secondaryContainer is only 1 to
// 1.25:1 from those, which can't be seen.

internal val DarkRoles = darkColorScheme(
    primary = Color(0xFFA096FD), // 7.3:1 on the page, and 4.7:1 or more on every other surface
    onPrimary = Color(0xFF131316),
    primaryContainer = Color(0xFF4A4480), // Zulip's violet as a fill, 1.4:1 or more on every surface
    onPrimaryContainer = Color(0xFFE4DFFF), // 6.7:1
    inversePrimary = Color(0xFF5D3BC4),
    secondary = Color(0xFFA096FD),
    onSecondary = Color(0xFF131316),
    secondaryContainer = Color(0xFF35315C),
    onSecondaryContainer = Color(0xFFD5CFFF), // 8:1
    tertiary = Color(0xFF00AAFF),
    onTertiary = Color(0xFF131316),
    // What's chosen in a menu, and AM and PM.
    tertiaryContainer = Color(0xFF35315C),
    onTertiaryContainer = Color(0xFFD5CFFF),
    background = Color(0xFF131316),
    onBackground = Color(0xFFE2E2E6),
    surface = Color(0xFF131316),
    onSurface = Color(0xFFE2E2E6),
    surfaceVariant = Color(0xFF46464A),
    onSurfaceVariant = Color(0xFFA2A2A6), // 7.3:1 on the page, and 4.7:1 or more on every other surface
    surfaceTint = Color(0xFF131316),
    inverseSurface = Color(0xFFE2E2E6),
    inverseOnSurface = Color(0xFF303033),
    error = Color(0xFFFF8A7A),
    onError = Color(0xFF131316),
    errorContainer = Color(0xFF461616),
    onErrorContainer = Color(0xFFFF8A7A),
    outline = Color(0xFF909094),
    outlineVariant = Color(0xFF46464A),
    surfaceDim = Color(0xFF131316),
    surfaceBright = Color(0xFF363641),
    surfaceContainerLowest = Color(0xFF0E0E12),
    surfaceContainerLow = Color(0xFF1B1B1E),
    surfaceContainer = Color(0xFF1C1C20),
    surfaceContainerHigh = Color(0xFF28282F),
    surfaceContainerHighest = Color(0xFF30303A),
)

internal val LightRoles = lightColorScheme(
    primary = Color(0xFF5D3BC4), // 7.3:1 on the page, and 5.4:1 or more on every other surface
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB9BAF4), // 1.3:1 or more on every surface
    onPrimaryContainer = Color(0xFF33337D), // 6:1
    inversePrimary = Color(0xFFA096FD),
    secondary = Color(0xFF5D3BC4),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCDCF9),
    onSecondaryContainer = Color(0xFF35358A),
    tertiary = Color(0xFF006DA3),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFDCDCF9),
    onTertiaryContainer = Color(0xFF35358A),
    background = Color.White,
    onBackground = Color(0xFF252528),
    surface = Color.White,
    onSurface = Color(0xFF252528),
    surfaceVariant = Color(0xFFE3E2E8),
    onSurfaceVariant = Color(0xFF5F5E63), // 6.4:1 on the page, and 4.8:1 or more on every other surface
    surfaceTint = Color.White,
    inverseSurface = Color(0xFF303033),
    inverseOnSurface = Color(0xFFF1F0F6),
    error = Color(0xFFAD0508),
    onError = Color.White,
    errorContainer = Color(0xFFF2E3E3),
    onErrorContainer = Color(0xFFAD0508),
    outline = Color(0xFF77767C),
    outlineVariant = Color(0xFFC7C6CB),
    surfaceDim = Color(0xFFDAD9DF),
    surfaceBright = Color.White,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFAF9FE),
    surfaceContainer = Color(0xFFF1F0F6),
    surfaceContainerHigh = Color(0xFFE8E7ED),
    surfaceContainerHighest = Color(0xFFE3E2E8),
)
