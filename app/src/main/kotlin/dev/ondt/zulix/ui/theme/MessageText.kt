package dev.ondt.zulix.ui.theme

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp

/**
 * The text of messages, on the web app's 140% line (WEB_LINE_HEIGHT_PERCENT_DEFAULT). Roboto at 15 is as wide as the web
 * app's Source Sans 3 at 16 (WEB_FONT_SIZE_PX_DEFAULT), and between as tall by its small letters (14.5) and by its
 * capitals (14.9).
 */
val messageTextStyle: TextStyle = MessageTypography.bodyLarge.copy(fontSize = 15.sp)

/**
 * One em of the web app's text, in ems of the text here. The web app's sizes in em that aren't text, such as those of
 * emoji, pictures and code, are times this.
 */
const val WEB_EM = 16f / 15

/** The smaller texts of a message, in the sizes that look as large as the web app's in its own font. */
object MessageStyles {
    /**
     * A message's time, 0.9286em (message_row.css .message-time). It sits on the sender's baseline; its line is shorter
     * than the name's, so it never makes the sender line taller.
     */
    val time = messageTextStyle.copy(fontSize = 14.sp, lineHeight = 19.sp)

    /** EDITED, MOVED and SAVING. */
    val notice = messageTextStyle.copy(fontSize = 11.sp, lineHeight = 15.sp)

    /** The count or names in a reaction: 12.6px on a 13px line, for 14px text. */
    val reactionCount = messageTextStyle.copy(fontSize = 13.5.sp, lineHeight = 15.sp)

    /** A reaction's :name:, 0.8em, and the times of an audio player. */
    val small = messageTextStyle.copy(fontSize = 12.sp, lineHeight = 18.sp)
}

/**
 * How high a line of this text is drawn. Where Android makes large sizes grow less than small ones, that isn't what its
 * [TextStyle.lineHeight] converts to: Compose keeps the line's ratio to the text (resolveLineHeightInPx).
 */
fun TextStyle.drawnLine(density: Density): Dp = with(density) { fontSize.toDp() } * (lineHeight.value / fontSize.value)
