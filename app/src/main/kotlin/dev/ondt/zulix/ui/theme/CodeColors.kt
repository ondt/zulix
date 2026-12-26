package dev.ondt.zulix.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight

/**
 * Syntax colors by Pygments token class. Which classes look the same, and which are bold or in italics, is as in the web
 * app's pygments.css, with the palette's colors. A class that isn't here looks like the one named by its first letter, or
 * else like plain code.
 */
internal object CodeColors {
    private val light: Map<String, SpanStyle> = with(LightPalette) {
        styles(teal, "c", isItalic = true) +
            styles(green, "k", "nt", isBold = true) +
            styles(green, "kp", "nb", "gi", "sx", "bp") +
            styles(red, "s", "kt", "gd", "gr") +
            styles(red, "sd", isItalic = true) +
            styles(red, "ne", isBold = true) +
            styles(blue, "nc", "nn", "gh", "gp", isBold = true) +
            styles(blue, "nf", "fm", "nv", "vc", "vg", "vi", "vm", "ss", "gt") +
            styles(violet, "nd", "sr") +
            styles(violet, "ow", "si", "gu", isBold = true) +
            styles(amber, "no", "na", "nl", "cp") +
            styles(amber, "se", isBold = true) +
            styles(quietText, "m", "il", "o", "go", "w") +
            styles(quietText, "ni", isBold = true)
    } + emphasis

    private val dark: Map<String, SpanStyle> = with(DarkPalette) {
        styles(quietText, "c", "gu") +
            styles(blue, "k", "no", "go") +
            styles(amber, "s", "ld") +
            styles(green, "nf", "fm", "nc", "ne", "nd", "na", "nx", "gi") +
            styles(violet, "m", "l", "il", "se") +
            styles(red, "o", "kn", "nt", "gd", "err") +
            styles(red, "gp", isBold = true)
    } + emphasis

    fun of(colors: ZulixColors): Map<String, SpanStyle> = if (colors.isDark) dark else light

    private val emphasis
        get() = styles(Color.Unspecified, "ge", isItalic = true) +
            styles(Color.Unspecified, "gs", isBold = true) +
            styles(Color.Unspecified, "ges", isBold = true, isItalic = true)

    private fun styles(color: Color, vararg classes: String, isBold: Boolean = false, isItalic: Boolean = false): Map<String, SpanStyle> {
        val style = SpanStyle(
            color = color,
            fontWeight = if (isBold) FontWeight.Bold else null,
            fontStyle = if (isItalic) FontStyle.Italic else null,
        )
        return classes.associateWith { style }
    }
}
