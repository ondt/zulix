package dev.ondt.zulix.ui.content

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.test.platform.app.InstrumentationRegistry
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.ui.theme.LightColors
import dev.ondt.zulix.ui.theme.SourceSans
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * A mention, time or word of inline code never comes apart from its padding at the end of a
 * line: it moves to the next line whole, as the web app's white-space: nowrap does. Inline code
 * with a space may wrap there. Laid out
 * at every width from narrow to wide, with the phone's own line breaker.
 */
class InlineBreakTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val measurer = TextMeasurer(createFontFamilyResolver(context), Density(context), LayoutDirection.Ltr)
    private val style = TextStyle(fontFamily = SourceSans, fontSize = 16.sp, lineHeight = 22.5.sp)
    private val environment = ContentEnvironment(realmUrl = "https://zulip.example.invalid", selfUserId = 99, use24HourTime = true)

    @Test fun pillsMoveToTheNextLineWhole() {
        val written = inlineTextForTest(
            listOf(
                Inline.Text("can we meet up? "),
                Inline.Mention("@Walter Finch", 1, Inline.MentionKind.USER, isSilent = false),
                Inline.Text(" , "),
                Inline.Mention("@Clara Whitmore", 2, Inline.MentionKind.USER, isSilent = false),
                Inline.Text(", then "),
                Inline.Code("a-"),
                Inline.Text(" and "),
                Inline.Code("two_words"),
                Inline.Text(" at "),
                Inline.Time(Instant.ofEpochSecond(1_766_000_000)),
                Inline.Text(", ok"),
            ),
            LightColors,
            environment,
        )
        assertEquals(5, written.pills.size)
        var checked = 0
        for (width in 40..800 step 2) {
            val layout = measurer.measure(
                written.text,
                style,
                constraints = Constraints(maxWidth = width),
                placeholders = written.placeholders,
            )
            for (pill in written.pills) {
                val icons = written.placeholders.filter { it.start in pill }
                    .map { AnnotatedString.Range(it.item, it.start - pill.first, it.end - pill.first) }
                val alone = measurer.measure(written.text.subSequence(pill.first, pill.last + 1), style, placeholders = icons).size.width
                // Longer than a line, so it has to break; the comma after it, which can't start a line, needs room too.
                if (alone + 32 > width) continue
                val firstLine = layout.getLineForOffset(pill.first)
                val lastLine = layout.getLineForOffset(pill.last)
                assertEquals("pill $pill at width $width", firstLine, lastLine)
                checked++
            }
        }
        assertTrue(checked > 1000)
    }

    /** Nothing that follows a pill without a space, like a comma, starts the next line alone. */
    @Test fun punctuationStaysWithThePillBeforeIt() {
        val written = inlineTextForTest(
            listOf(
                Inline.Text("ask "),
                Inline.Mention("@Clara Whitmore", 2, Inline.MentionKind.USER, isSilent = false),
                Inline.Text(", please"),
            ),
            LightColors,
            environment,
        )
        val comma = written.text.text.indexOf(',')
        for (width in 40..400 step 2) {
            val layout = measurer.measure(
                written.text,
                style,
                constraints = Constraints(maxWidth = width),
                placeholders = written.placeholders,
            )
            if (layout.getLineForOffset(comma) != layout.getLineForOffset(written.pills.single().last)) {
                val pillAlone = measurer.measure(written.text.subSequence(written.pills.single().first, comma + 1), style)
                assertTrue("comma split at width $width", pillAlone.size.width > width)
            }
        }
    }
}
