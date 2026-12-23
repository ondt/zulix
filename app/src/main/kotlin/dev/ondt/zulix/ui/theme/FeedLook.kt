package dev.ondt.zulix.ui.theme

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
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
 * The backgrounds of messages and of what's between them, in feeds and conversations. [ZulixTheme] puts the chosen
 * ones into [ZulixColors], and nothing else knows which are chosen.
 *
 * TODO: Only one of these will stay. Then its colors go into [LightColors] and [DarkColors], and this file, the
 * parameter of [ZulixTheme] and the row in the settings go.
 */
enum class FeedLook(private val dark: Backgrounds, private val light: Backgrounds) {
    /** The bars, the gaps above them and the top bar are one background, and the messages are blocks on it. */
    MESSAGES(
        dark = Backgrounds(
            message = Color(0xFF232327),
            direct = Color(0xFF27231E),
            mention = Color(0xFF2A2A3D),
            groupMention = Color(0xFF233030),
            bar = Color(0xFF131316),
            gap = Color(0xFF131316),
            topBar = Color(0xFF131316),
        ),
        light = Backgrounds(
            message = Color(0xFFF1F0F6),
            direct = Color(0xFFF8EFE7),
            mention = Color(0xFFE8E6FF),
            groupMention = Color(0xFFDCEDEC),
            bar = Color.White,
            gap = Color.White,
            topBar = Color.White,
        ),
    ),

    /** The messages and the gaps are one background, with the bars on it. */
    BARS(
        dark = Backgrounds(
            message = Color(0xFF1B1B1F),
            direct = Color(0xFF1B1B1F),
            mention = Color(0xFF242437),
            groupMention = Color(0xFF1F2828),
            bar = Color(0xFF2A2A2D),
            gap = Color(0xFF1B1B1F),
            topBar = Color(0xFF2A2A2D),
        ),
        light = Backgrounds(
            message = Color.White,
            direct = Color.White,
            mention = Color(0xFFEEECFF),
            groupMention = Color(0xFFEAF6F6),
            bar = Color(0xFFEEEDF3),
            gap = Color.White,
            topBar = Color(0xFFEEEDF3),
        ),
    ),

    /** Bars on their messages, with a darker gap above each. */
    GAPS(
        dark = Backgrounds(
            message = Color(0xFF222222),
            direct = Color(0xFF252420),
            mention = Color(0xFF23232E),
            groupMention = Color(0xFF1F2828),
            bar = Color(0xFF2B2B2D),
            gap = Color(0xFF1C1C1C),
            topBar = Color(0xFF212121),
        ),
        light = Backgrounds(
            message = Color.White,
            direct = Color(0xFFF7F6F3),
            mention = Color(0xFFECECF9),
            groupMention = Color(0xFFEAF6F6),
            bar = Color(0xFFF1F0F6),
            gap = Color(0xFFE4E3E9),
            topBar = Color(0xFFF7F7F7),
        ),
    ),
    ;

    fun on(colors: ZulixColors): ZulixColors = with(if (colors.isDark) dark else light) {
        colors.copy(
            messageBackground = message,
            directMessageBackground = direct,
            directMentionBackground = mention,
            groupMentionBackground = groupMention,
            topicBar = bar,
            feedBackground = gap,
            feedTopBar = topBar,
        )
    }

    private class Backgrounds(
        val message: Color,
        val direct: Color,
        val mention: Color,
        val groupMention: Color,
        val bar: Color,
        val gap: Color,
        val topBar: Color,
    )
}

/** The chosen [FeedLook], kept on this phone. */
@Singleton
class FeedLooks @Inject constructor(@ApplicationContext context: Context, @AppScope private val scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("feed_look") }

    private val _chosen = MutableStateFlow(FeedLook.MESSAGES)
    val chosen: StateFlow<FeedLook> = _chosen.asStateFlow()

    private val loading = scope.launch {
        try {
            val saved = store.data.first()[LOOK]
            FeedLook.entries.find { it.name == saved }?.let { _chosen.value = it }
        } catch (_: IOException) {
            // the default
        }
    }

    /** Shows at once and is saved in the background. */
    fun choose(look: FeedLook) {
        scope.launch {
            loading.join() // or it could put the saved one back
            _chosen.value = look
            store.edit { it[LOOK] = look.name }
        }
    }

    private companion object {
        val LOOK = stringPreferencesKey("look")
    }
}

@HiltViewModel
class FeedLookViewModel @Inject constructor(private val looks: FeedLooks) : ViewModel() {
    val chosen: StateFlow<FeedLook> = looks.chosen

    fun choose(look: FeedLook) = looks.choose(look)
}
