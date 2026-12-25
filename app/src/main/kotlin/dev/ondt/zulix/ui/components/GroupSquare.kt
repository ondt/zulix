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
import androidx.compose.ui.unit.Dp
import dev.ondt.zulix.R

/**
 * What stands for a conversation of several people instead of a picture, on gray, as large as one person's picture and
 * rounded like an [Avatar].
 */
@Composable
fun GroupSquare(size: Dp, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.surfaceContainerHighest) =
    with(MaterialTheme.colorScheme) {
        Box(modifier.size(size).background(color, RoundedCornerShape(size / 8)), Alignment.Center) {
            AppIcon(R.drawable.ic_symbol_group, size = size * 0.65f, tint = onSurface.copy(alpha = 0.85f))
        }
    }
