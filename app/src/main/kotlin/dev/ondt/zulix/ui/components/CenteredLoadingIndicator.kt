/*
 * Copyright 2024 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Changed for Zulix: taken from LoadingIndicator.kt of Compose Material 3 1.5.0 and reduced to the indeterminate indicator
 * without a container. Shapes rotate around their centroid, and the spring of a morph runs until it's nearly at rest.
 */
package dev.ondt.zulix.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicatorDefaults
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.InfiniteAnimationPolicy
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.TransformResult
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Material's `LoadingIndicator` without two faults of the library's: that one rotates a shape around the center of its bounding
 * box, up to 1.2 dp from the centroid for a pentagon, and ends every morph by jumping back 8 degrees.
 */
// TODO: Use the library's LoadingIndicator again once both are fixed there. They aren't in 1.6.0-alpha03.
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CenteredLoadingIndicator(modifier: Modifier = Modifier, color: Color = LoadingIndicatorDefaults.indicatorColor) {
    val morphProgress = remember { Animatable(0f) }
    val globalRotation = remember { Animatable(0f) }
    var morphsDone by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        suspend fun animate() = coroutineScope {
            launch {
                while (true) {
                    val morph = launch {
                        // With the default visibility threshold. The library's, 0.1, ends the spring in its overshoot.
                        morphProgress.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 200f))
                        morphsDone++
                        morphProgress.snapTo(0f)
                    }
                    delay(MORPH_INTERVAL_MILLIS)
                    morph.join()
                }
            }
            launch {
                globalRotation.animateTo(360f, infiniteRepeatable(tween(GLOBAL_ROTATION_MILLIS, easing = LinearEasing)))
            }
        }
        // Tests with a clock of their own leave out animations without an end.
        currentCoroutineContext()[InfiniteAnimationPolicy]?.onInfiniteOperation { animate() } ?: animate()
    }
    val path = remember { Path() }
    val matrix = remember { Matrix() }
    Spacer(
        modifier
            .progressSemantics()
            .size(LoadingIndicatorDefaults.ContainerWidth, LoadingIndicatorDefaults.ContainerHeight)
            .drawBehind {
                val progress = morphProgress.value
                rotate((progress + 1 + morphsDone % 4) * 90 + globalRotation.value) {
                    morphs[morphsDone % morphs.size].toPath(progress, path)
                    matrix.reset()
                    matrix.scale(size.width * shapeScale, size.height * shapeScale)
                    path.transform(matrix)
                    path.translate(size.center)
                    drawPath(path, color)
                }
            },
    )
}

private const val GLOBAL_ROTATION_MILLIS = 4666
private const val MORPH_INTERVAL_MILLIS = 650L

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val shapes = LoadingIndicatorDefaults.IndeterminateIndicatorPolygons

/** From each shape to the next one, and from the last to the first, all with their centroid at (0, 0). */
private val morphs by lazy {
    val centered = shapes.map { shape ->
        val (centerX, centerY) = shape.normalized().centroid()
        shape.normalized().transformed { x, y -> TransformResult(x - centerX, y - centerY) }
    }
    centered.mapIndexed { index, shape -> Morph(shape, centered[(index + 1) % centered.size]) }
}

/** The size of a shape of 1 by 1, relative to the indicator, with which no shape is cut off as it rotates. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val shapeScale by lazy {
    val fitting = shapes.minOf { shape ->
        val bounds = shape.calculateBounds()
        val maxBounds = shape.calculateMaxBounds()
        // The larger one, because of long shapes such as the pill.
        maxOf((bounds[2] - bounds[0]) / (maxBounds[2] - maxBounds[0]), (bounds[3] - bounds[1]) / (maxBounds[3] - maxBounds[1]))
    }
    minOf(fitting, 1f) * (LoadingIndicatorDefaults.IndicatorSize / LoadingIndicatorDefaults.ContainerWidth)
}

/** The centroid of the area, from points along the outline. */
private fun RoundedPolygon.centroid(): Offset {
    val points = cubics.flatMap { cubic ->
        List(POINTS_PER_CURVE) { step ->
            val t = step.toFloat() / POINTS_PER_CURVE
            val u = 1 - t
            val start = u * u * u
            val control0 = 3 * u * u * t
            val control1 = 3 * u * t * t
            val end = t * t * t
            Offset(
                start * cubic.anchor0X + control0 * cubic.control0X + control1 * cubic.control1X + end * cubic.anchor1X,
                start * cubic.anchor0Y + control0 * cubic.control0Y + control1 * cubic.control1Y + end * cubic.anchor1Y,
            )
        }
    }
    var sum = Offset.Zero
    var doubleArea = 0f
    points.forEachIndexed { index, point ->
        val next = points[(index + 1) % points.size]
        val cross = point.x * next.y - next.x * point.y
        sum += (point + next) * cross
        doubleArea += cross
    }
    return sum / (3 * doubleArea)
}

private const val POINTS_PER_CURVE = 16
