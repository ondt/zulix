package dev.ondt.zulix.ui.theme

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.data.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The font of messages, with everything that depends on which it is. [ZulixTheme] provides the chosen one. Text that
 * only quotes a piece of a message, such as a preview in a list, has the font of what's around it.
 *
 * Sizes are the web app's for Source Sans 3, and for Roboto those that look as large.
 */
enum class MessageFont(
    /** The text of messages, on the web app's 140% line (WEB_LINE_HEIGHT_PERCENT_DEFAULT). */
    val text: TextStyle,
    /**
     * One em of the web app's text, in ems of [text]. The web app's sizes in em that aren't text of this font, such as
     * those of emoji, pictures and code, are times this.
     */
    val webEm: Float,
    /** Has the bullets of lists and the narrow no-break space. */
    val marks: FontFamily,
    /** Whether it has small capitals. */
    val hasSmallCaps: Boolean,
    timeSize: TextUnit,
    timeWeight: FontWeight,
    timeSpacing: TextUnit,
    noticeSize: TextUnit,
    reactionCountSize: TextUnit,
    smallSize: TextUnit,
) {
    /**
     * Roboto at 15 is as wide as Source Sans 3 at 16, and between as tall by its small letters (14.5) and by its
     * capitals (14.9).
     */
    ROBOTO(
        text = MessageTypography.bodyLarge.copy(fontSize = 15.sp),
        webEm = 16f / 15,
        marks = Marks,
        hasSmallCaps = false,
        timeSize = 14.sp,
        timeWeight = FontWeight.Normal,
        timeSpacing = 0.sp,
        noticeSize = 11.sp,
        reactionCountSize = 13.5.sp,
        smallSize = 12.sp,
    ),

    /** The web app's font, at its 16px (WEB_FONT_SIZE_PX_DEFAULT). */
    SOURCE_SANS(
        text = MessageTypography.bodyLarge.copy(fontFamily = SourceSans, fontSize = 16.sp),
        webEm = 1f,
        marks = SourceSans,
        hasSmallCaps = true,
        timeSize = 15.sp,
        timeWeight = FontWeight(350),
        timeSpacing = 0.02.em,
        noticeSize = 11.5.sp,
        reactionCountSize = 14.5.sp,
        smallSize = 13.sp,
    ),
    ;

    /**
     * A message's time, 0.9286em (message_row.css .message-time), and lighter and wider than the text in the web app.
     * It sits on the sender's baseline; its line is shorter than the name's, so it never makes the sender line taller.
     */
    val time = text.copy(fontSize = timeSize, lineHeight = 19.sp, fontWeight = timeWeight, letterSpacing = timeSpacing)

    /** EDITED, MOVED and SAVING. */
    val notice = text.copy(fontSize = noticeSize, lineHeight = 15.sp)

    /** The count or names in a reaction: 12.6px on a 13px line, for 14px text. */
    val reactionCount = text.copy(fontSize = reactionCountSize, lineHeight = 15.sp)

    /** A reaction's :name:, 0.8em, and the times of an audio player. */
    val small = text.copy(fontSize = smallSize, lineHeight = 18.sp)
}

/** The text of messages, in the chosen [MessageFont]. */
val messageTextStyle: TextStyle
    @Composable @ReadOnlyComposable
    get() = ZulixTheme.messageFont.text

/** The font this text has as part of a message, or of something else drawn like one. */
val TextStyle.messageFont get() = if (fontFamily == SourceSans) MessageFont.SOURCE_SANS else MessageFont.ROBOTO

/** [MessageFont.webEm] of the [messageFont]. */
val TextStyle.webEm get() = messageFont.webEm

/** The chosen [MessageFont], kept on this phone. */
@Singleton
class MessageFonts @Inject constructor(@ApplicationContext context: Context, @AppScope private val scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("message_font") }

    private val _chosen = MutableStateFlow(MessageFont.ROBOTO)
    val chosen: StateFlow<MessageFont> = _chosen.asStateFlow()

    private val loading = scope.launch {
        try {
            if (store.data.first()[IS_SOURCE_SANS] == true) _chosen.value = MessageFont.SOURCE_SANS
        } catch (_: IOException) {
            // the default
        }
    }

    /** Shows at once and is saved in the background. */
    fun setSourceSans(isOn: Boolean) {
        scope.launch {
            loading.join() // or it could put the saved one back
            _chosen.value = if (isOn) MessageFont.SOURCE_SANS else MessageFont.ROBOTO
            store.edit { it[IS_SOURCE_SANS] = isOn }
        }
    }

    private companion object {
        val IS_SOURCE_SANS = booleanPreferencesKey("is_source_sans")
    }
}

@HiltViewModel
class MessageFontViewModel @Inject constructor(private val fonts: MessageFonts) : ViewModel() {
    val chosen: StateFlow<MessageFont> = fonts.chosen

    fun setSourceSans(isOn: Boolean) = fonts.setSourceSans(isOn)
}
