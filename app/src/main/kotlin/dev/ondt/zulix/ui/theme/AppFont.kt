package dev.ondt.zulix.ui.theme

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.R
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
import kotlin.math.max
import kotlin.math.roundToInt

/** Bundled, because a phone's own font isn't always Roboto: Samsung's phones have theirs, and one you can choose. */
private val Roboto = FontFamily(
    variable(R.font.roboto, FontWeight.Normal),
    variable(R.font.roboto, FontWeight.Medium),
    variable(R.font.roboto, FontWeight.SemiBold),
    variable(R.font.roboto, FontWeight.Bold),
    variable(R.font.roboto_italic, FontWeight.Normal, FontStyle.Italic),
    variable(R.font.roboto_italic, FontWeight.SemiBold, FontStyle.Italic),
    variable(R.font.roboto_italic, FontWeight.Bold, FontStyle.Italic),
)

/**
 * Material's own sizes and weights, on the lines Source Sans has, so that nothing changes its height
 * with the font. Source Sans looks small for its size, so its sizes, the web app's, are larger.
 */
private fun robotoTypography(): Typography {
    val source = appTypography(SourceSans)

    // A line of Source Sans is as tall as the font itself where the line height set is less.
    fun TextStyle.on(line: TextStyle): TextStyle {
        val height = max(line.lineHeight.value, line.fontSize.value * (AppFont.SOURCE_SANS.ascent + AppFont.SOURCE_SANS.descent))
        return copy(fontFamily = Roboto, lineHeight = height.sp, letterSpacing = 0.sp)
    }
    return Typography().run {
        Typography(
            displayLarge = displayLarge.on(source.displayLarge),
            displayMedium = displayMedium.on(source.displayMedium),
            displaySmall = displaySmall.on(source.displaySmall),
            headlineLarge = headlineLarge.on(source.headlineLarge),
            headlineMedium = headlineMedium.on(source.headlineMedium),
            headlineSmall = headlineSmall.on(source.headlineSmall),
            titleLarge = titleLarge.on(source.titleLarge),
            titleMedium = titleMedium.on(source.titleMedium),
            titleSmall = titleSmall.on(source.titleSmall),
            bodyLarge = bodyLarge.on(source.bodyLarge),
            bodyMedium = bodyMedium.on(source.bodyMedium),
            bodySmall = bodySmall.on(source.bodySmall),
            labelLarge = labelLarge.on(source.labelLarge),
            labelMedium = labelMedium.on(source.labelMedium),
            labelSmall = labelSmall.on(source.labelSmall),
        )
    }
}

/**
 * What Zulix writes everything in, except code, math and notifications. [id] is what's saved. The
 * measures are in em, from the upright font at weight 400: what's drawn around or beside text by
 * hand needs them.
 */
enum class AppFont(
    val id: String,
    @param:StringRes val title: Int,
    val family: FontFamily,
    /** How far a line's own height reaches above and below the baseline (the hhea table). */
    val ascent: Float,
    val descent: Float,
    val xHeight: Float,
    /** The width of "0", which is CSS's ch. Every digit is as wide. */
    val digitWidth: Float,
    val spaceWidth: Float,
    /**
     * The size of messages, in sp. Roboto at 15 is as wide as Source Sans at 16, and between as tall
     * by its small letters (14.5) and by its capitals (14.9).
     */
    private val messageSize: Float,
) {
    SOURCE_SANS("source_sans", R.string.font_source_sans, SourceSans, 1f, 0.326f, 0.478f, 0.497f, 0.2f, 16f),
    ROBOTO("roboto", R.string.font_roboto, Roboto, 0.928f, 0.244f, 0.528f, 0.562f, 0.248f, 15f),
    ;

    /** The middle of a line, above the baseline: where the web app's align-self: center puts an icon in a line of text. */
    val middle get() = (ascent - descent) / 2

    internal val typography by lazy { if (this == ROBOTO) robotoTypography() else appTypography(family) }

    /** The text of messages, and of whatever else [dev.ondt.zulix.ui.content.MessageContentView] shows. */
    val messageText by lazy { typography.bodyLarge.copy(fontSize = messageSize.sp) }

    /**
     * What Source Sans at 16 sp is to [messageText]. Sizes in em that aren't this font's text, such
     * as those of emoji, pictures and code, times this are the same in every font.
     */
    val webEm = 16 / messageSize

    /** For the sizes beside the theme's: what looks as big as [sourceSans] sp of Source Sans, to half an sp. */
    fun size(sourceSans: Float): TextUnit = ((sourceSans / webEm * 2).roundToInt() / 2f).sp
}

val messageTextStyle: TextStyle
    @Composable @ReadOnlyComposable
    get() = LocalAppFont.current.messageText

/** The font chosen in Settings, for text that doesn't take its style from the theme. */
val LocalAppFont = staticCompositionLocalOf { AppFont.SOURCE_SANS }

/** Settings' "Font", kept on this phone, whichever account you use. */
@Singleton
class FontSetting @Inject constructor(@ApplicationContext context: Context, @AppScope private val scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("font") }

    private val _font = MutableStateFlow<AppFont?>(null)

    /** Null for a moment at startup, when nothing is drawn yet. Changes show at once and are saved in the background. */
    val font: StateFlow<AppFont?> = _font.asStateFlow()

    init {
        scope.launch {
            val saved = try {
                store.data.first()[FONT]
            } catch (_: IOException) {
                null // the default
            }
            _font.compareAndSet(null, AppFont.entries.find { it.id == saved } ?: AppFont.SOURCE_SANS)
        }
    }

    fun choose(font: AppFont) {
        _font.value = font
        scope.launch { store.edit { it[FONT] = _font.value!!.id } }
    }

    private companion object {
        val FONT = stringPreferencesKey("font")
    }
}
