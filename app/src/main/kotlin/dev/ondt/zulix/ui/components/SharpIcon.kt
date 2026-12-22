package dev.ondt.zulix.ui.components

import android.content.Context
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.PathSegment
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp

/** The vector drawable [id], to be drawn exactly [size] pixels large, with its edges on whole pixels ([fitToPixels]). */
@Composable
fun sharpIconPainter(@DrawableRes id: Int, size: Int): Painter {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    return rememberVectorPainter(remember(id, size, density, context) { SharpIcons.vector(context, id, size, density) })
}

/**
 * The shape of [sharpIconPainter], for drawing an icon whose size is only known then. A picture, as drawing
 * the paths straight onto the screen leaves slanted and round edges jagged.
 */
fun sharpIconMask(context: Context, @DrawableRes id: Int, size: Int): ImageBitmap {
    val mask = ImageBitmap(size, size, ImageBitmapConfig.Alpha8)
    val canvas = Canvas(mask)
    val paint = Paint()
    for (node in SharpIcons.vector(context, id, size, density = 1f).root) if (node is VectorPath) canvas.drawPath(node.path(), paint)
    return mask
}

/** Every icon in the sizes it was drawn at lately. */
private object SharpIcons {
    private data class Key(val id: Int, val size: Int, val density: Float)

    private val cache = LruCache<Key, ImageVector>(200)

    fun vector(context: Context, id: Int, size: Int, density: Float): ImageVector {
        val key = Key(id, size, density)
        return cache[key]
            ?: ImageVector.vectorResource(context.theme, context.resources, id).fitted(size, density).also { cache.put(key, it) }
    }
}

private fun ImageVector.fitted(size: Int, density: Float): ImageVector {
    val paths = ArrayList<Pair<VectorPath, Path>>()
    collect(root, Matrix().apply { scale(size / viewportWidth, size / viewportHeight) }, paths)
    val fitted = fitToPixels(paths.map { (source, path) -> path.outline(source.pathFillType) }, size)
    val builder =
        ImageVector.Builder(name, (size / density).dp, (size / density).dp, size.toFloat(), size.toFloat(), autoMirror = autoMirror)
    paths.zip(fitted) { (source, _), outline ->
        builder.addPath(outline.nodes(), source.pathFillType, fill = source.fill, fillAlpha = source.fillAlpha)
    }
    return builder.build()
}

/** The filled paths in [group], moved and scaled as its groups say. No icon has strokes, clips or rotated groups. */
private fun collect(group: VectorGroup, matrix: Matrix, into: MutableList<Pair<VectorPath, Path>>) {
    for (node in group) {
        when (node) {
            is VectorPath -> into += node to node.path().apply { transform(matrix) }

            is VectorGroup -> {
                val inner = Matrix(matrix.values.copyOf())
                inner.translate(node.translationX + node.pivotX, node.translationY + node.pivotY)
                inner.scale(node.scaleX, node.scaleY)
                inner.translate(-node.pivotX, -node.pivotY)
                collect(node, inner, into)
            }
        }
    }
}

private fun VectorPath.path() = pathData.toPath().also { it.fillType = pathFillType }

private fun Path.outline(fillType: PathFillType): Outline {
    val contours = ArrayList<Outline.Contour>()
    val points = ArrayList<Float>()

    fun curve(vararg to: Float) = to.forEach { points += it }

    fun line(x: Float, y: Float) {
        val fromX = points[points.size - 2]
        val fromY = points.last()
        if (x == fromX && y == fromY) return
        curve(fromX + (x - fromX) / 3, fromY + (y - fromY) / 3, fromX + (x - fromX) * 2 / 3, fromY + (y - fromY) * 2 / 3, x, y)
    }

    fun close() {
        if (points.size > 2) {
            line(points[0], points[1])
            contours += Outline.Contour(points.toFloatArray())
        }
    }

    for (segment in this) {
        val p = segment.points
        when (segment.type) {
            PathSegment.Type.Move -> {
                close()
                points.clear()
                curve(p[0], p[1])
            }

            PathSegment.Type.Line -> line(p[2], p[3])

            PathSegment.Type.Quadratic -> curve(
                p[0] + (p[2] - p[0]) * 2 / 3,
                p[1] + (p[3] - p[1]) * 2 / 3,
                p[4] + (p[2] - p[4]) * 2 / 3,
                p[5] + (p[3] - p[5]) * 2 / 3,
                p[4],
                p[5],
            )

            PathSegment.Type.Cubic -> curve(p[2], p[3], p[4], p[5], p[6], p[7])

            PathSegment.Type.Close -> {
                close()
                val start = points.take(2)
                points.clear()
                points += start
            }

            // Iterating turns conics into quadratics.
            PathSegment.Type.Conic, PathSegment.Type.Done -> Unit
        }
    }
    close()
    return Outline(contours, isEvenOdd = fillType == PathFillType.EvenOdd)
}

private fun Outline.nodes(): List<PathNode> = buildList {
    for (contour in contours) {
        val p = contour.curves
        add(PathNode.MoveTo(p[0], p[1]))
        for (i in 2 until p.size step 6) add(PathNode.CurveTo(p[i], p[i + 1], p[i + 2], p[i + 3], p[i + 4], p[i + 5]))
        add(PathNode.Close)
    }
}
