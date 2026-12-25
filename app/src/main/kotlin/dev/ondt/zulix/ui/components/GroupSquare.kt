package dev.ondt.zulix.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.Dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.theme.ZulixTheme

/**
 * What stands for a conversation of several people instead of a picture, on gray, as large as one person's picture and
 * rounded like an [Avatar].
 */
@Composable
fun GroupSquare(size: Dp, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.surfaceContainerHighest) {
    val icon = rowNameColor.copy(alpha = 0.85f)
    val muted = if (isInMutedRow) ZulixTheme.colors.muted else null
    Box(modifier.size(size).background(muted?.inPicture(color) ?: color, RoundedCornerShape(size / 8)), Alignment.Center) {
        AppIcon(R.drawable.ic_symbol_group, size = size * 0.65f, tint = muted?.inPicture(icon.compositeOver(color)) ?: icon)
    }
}
