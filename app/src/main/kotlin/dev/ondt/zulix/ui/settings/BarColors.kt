package dev.ondt.zulix.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.core.graphics.toColorInt
import dev.ondt.zulix.ui.channel.ChannelPalette
import dev.ondt.zulix.ui.theme.DarkRoles
import dev.ondt.zulix.ui.theme.LightRoles
import dev.ondt.zulix.ui.theme.ZulixTheme

/** Colors for the bars on the debug pages. */
internal class BarColors(
    /** For all that's small. */
    val rest: Color,
    /** For what Zulix does itself, in a bar that tells only that from [waiting]. */
    val work: Color,
    val waiting: Color,
) {
    companion object {
        /** For the largest parts, in the order they're used. Channel colors as they are, as darker ones for light would turn the yellow brown. */
        val parts: List<Color> = listOf(
            ChannelPalette[2][3], // blue
            ChannelPalette[1][0], // light green
            ChannelPalette[1][5], // yellow
            ChannelPalette[0][3], // orange red
            ChannelPalette[3][4], // purple
        ).map { Color(it.toColorInt()) }

        val current: BarColors
            @Composable @ReadOnlyComposable
            get() = if (ZulixTheme.colors.isDark) Dark else Light

        private val Dark = BarColors(
            rest = Color(0xFF696969),
            work = DarkRoles.primary,
            waiting = Color(0xFF8A93A6),
        )
        private val Light = BarColors(
            rest = Color(0xFFA4A4A4),
            work = LightRoles.primary,
            waiting = Color(0xFF707A8F),
        )
    }
}
