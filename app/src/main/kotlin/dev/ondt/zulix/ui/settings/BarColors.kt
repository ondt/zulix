package dev.ondt.zulix.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import dev.ondt.zulix.ui.theme.DarkColors
import dev.ondt.zulix.ui.theme.LightColors
import dev.ondt.zulix.ui.theme.ZulixTheme

/** Colors for the bars on the debug pages. [parts] are soft ones that go together, starting with Zulix's violet. */
internal class BarColors(
    /**
     * In the order they're used. Each can be told from the next with red-green color blindness
     * too, helped by a gap between them.
     */
    val parts: List<Color>,
    /** For all that's small. */
    val rest: Color,
    /** For what Zulix does itself, in a bar that tells only that from [waiting]. */
    val work: Color,
    val waiting: Color,
) {
    companion object {
        val current: BarColors
            @Composable @ReadOnlyComposable
            get() = if (ZulixTheme.colors.isDark) Dark else Light

        private val Dark = BarColors(
            listOf(Color(0xFF8F83E0), Color(0xFF71B3E1), Color(0xFF57A8A3), Color(0xFFDBB879), Color(0xFFD07C87)),
            rest = Color(0xFF696969),
            work = DarkColors.brandText,
            waiting = Color(0xFF8A93A6),
        )
        private val Light = BarColors(
            listOf(Color(0xFF6D5BC2), Color(0xFF4F99D4), Color(0xFF3D908B), Color(0xFFE0AE57), Color(0xFFCB6574)),
            rest = Color(0xFFA4A4A4),
            work = LightColors.brandText,
            waiting = Color(0xFF707A8F),
        )
    }
}
