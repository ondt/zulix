package dev.ondt.zulix.ui.components

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.data.AppScope
import dev.ondt.zulix.ui.theme.ZulixTheme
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
 * Whether [ChannelSquare] draws its square, kept on this phone.
 *
 * TODO: Only one of the two looks will stay. Then this class, its view model, [LocalChannelSquares] and the switch
 * in the settings go, and so does the other look's branch in [ChannelSquare] and [ChannelBarTitle].
 */
@Singleton
class ChannelSquares @Inject constructor(@ApplicationContext context: Context, @AppScope private val scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("channel_squares") }

    private val _isOn = MutableStateFlow(true)
    val isOn: StateFlow<Boolean> = _isOn.asStateFlow()

    private val loading = scope.launch {
        try {
            store.data.first()[IS_ON]?.let { _isOn.value = it }
        } catch (_: IOException) {
            // the default
        }
    }

    /** Shows at once and is saved in the background. */
    fun set(isOn: Boolean) {
        scope.launch {
            loading.join() // or it could put the saved one back
            _isOn.value = isOn
            store.edit { it[IS_ON] = isOn }
        }
    }

    private companion object {
        val IS_ON = booleanPreferencesKey("is_on")
    }
}

@HiltViewModel
class ChannelSquaresViewModel @Inject constructor(private val squares: ChannelSquares) : ViewModel() {
    val isOn: StateFlow<Boolean> = squares.isOn

    fun set(isOn: Boolean) = squares.set(isOn)
}

/** [ChannelSquares.isOn]. Only this file reads it. */
val LocalChannelSquares = compositionLocalOf { true }

/**
 * A channel's symbol where it stands on its own, at the start of a row or a title: Zulip's hash, lock, globe or box
 * in the channel's color, on a faint square of that color or without it. It takes up [size] either way, so that
 * nothing around it moves. Without the square, the symbol is [plainSize]. Inside a line of text it's [ChannelIcon].
 */
@Composable
fun ChannelSquare(channel: Channel?, size: Dp, modifier: Modifier = Modifier, plainSize: Dp = 18.dp) {
    val colors = ZulixTheme.colors
    val tint = if (channel == null) MaterialTheme.colorScheme.onSurfaceVariant else colors.channelIcon(channel.color)
    val hasSquare = LocalChannelSquares.current
    val (icon, scale) = when {
        channel?.isArchived == true -> R.drawable.ic_archive to 1.08f
        channel?.isWebPublic == true -> R.drawable.ic_globe to 1f
        channel?.isPrivate == true -> R.drawable.ic_lock to 0.97f
        else -> R.drawable.ic_hashtag to 0.97f
    }
    IconSquare(
        icon,
        (if (hasSquare) size * SYMBOL else plainSize) * scale,
        size,
        tint,
        when {
            !hasSquare -> Color.Transparent
            channel == null -> tint.copy(alpha = 0.19f)
            else -> colors.channelSquare(channel.color)
        },
        modifier,
    )
}

/** What stands for a conversation of several people instead of a picture, on gray, as large as one person's picture. */
@Composable
fun GroupSquare(size: Dp, modifier: Modifier = Modifier) = with(MaterialTheme.colorScheme) {
    IconSquare(R.drawable.ic_symbol_group, size * 0.65f, size, onSurface.copy(alpha = 0.85f), surfaceContainerHighest, modifier)
}

/** Rounded like [Avatar]. */
@Composable
private fun IconSquare(@DrawableRes icon: Int, iconSize: Dp, size: Dp, tint: Color, fill: Color, modifier: Modifier) =
    Box(modifier.size(size).background(fill, RoundedCornerShape(size / 8)), Alignment.Center) {
        AppIcon(icon, size = iconSize, tint = tint)
    }

/**
 * The title of a top bar about a channel. With squares, one is to its left, as tall as the title's two lines. Without
 * them, [content] draws the small symbol in the line with the channel's name, which its parameter asks for.
 */
@Composable
fun ChannelBarTitle(channel: Channel?, content: @Composable (withSymbol: Boolean) -> Unit) {
    if (channel == null || !LocalChannelSquares.current) return content(channel != null)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        ChannelSquare(channel, 36.dp)
        content(false)
    }
}

/** How much of the square's side the symbol takes. */
private const val SYMBOL = 0.54f
