package dev.ondt.zulix.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import dev.ondt.zulix.ui.theme.ZulixTheme

/** Soft colors for the parts of a bar on the debug pages, starting with Zulix's violet. */
internal class BarColors(
    /**
     * In the order they're used. Each can be told from the next with red-green color blindness
     * too, helped by a gap between them.
     */
    val parts: List<Color>,
    /** For all that's small. */
    val rest: Color,
) {
    companion object {
        val current: BarColors
            @Composable @ReadOnlyComposable
            get() = if (ZulixTheme.colors.isDark) Dark else Light

        private val Dark = BarColors(
            listOf(Color(0xFF8F83E0), Color(0xFF71B3E1), Color(0xFF57A8A3), Color(0xFFDBB879), Color(0xFFD07C87)),
            rest = Color(0xFF696969),
        )
        private val Light = BarColors(
            listOf(Color(0xFF6D5BC2), Color(0xFF4F99D4), Color(0xFF3D908B), Color(0xFFE0AE57), Color(0xFFCB6574)),
            rest = Color(0xFFA4A4A4),
        )
    }
}
