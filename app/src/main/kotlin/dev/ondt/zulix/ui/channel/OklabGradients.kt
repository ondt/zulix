package dev.ondt.zulix.ui.channel

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ShaderBrush
import dev.ondt.zulix.ui.theme.Lab
import dev.ondt.zulix.ui.theme.Oklch
import dev.ondt.zulix.ui.theme.radians
import kotlin.math.cos
import kotlin.math.sin

/**
 * An area whose colors are worked out in OKLab for every pixel, with noise of less than a step of a color, so that no steps show. What
 * sRGB doesn't have is cut off, which only matters for the outer half of the pixels at the edge of a shape.
 * Before Android 13, which has no shaders of an app's own, a small bitmap is stretched instead.
 */
internal sealed interface OklabGradient {
    fun lab(x: Float, y: Float): Lab

    /** Each pixel to the right or down is another [right] or [down] from [origin]. */
    class Flat(val origin: Lab, val right: Lab, val down: Lab) : OklabGradient {
        override fun lab(x: Float, y: Float) = Lab(
            origin.lightness + right.lightness * x + down.lightness * y,
            origin.a + right.a * x + down.a * y,
            origin.b + right.b * x + down.b * y,
        )
    }

    /** Hues from [left] on across and lightnesses from [top] on down, in one [chroma]. */
    class Hues(val chroma: Float, val left: Float, val perPixel: Float, val top: Float, val downPerPixel: Float) : OklabGradient {
        override fun lab(x: Float, y: Float): Lab {
            val hue = left + perPixel * x
            return Lab(top + downPerPixel * y, chroma * cos(hue.radians), chroma * sin(hue.radians))
        }
    }
}

/** Adds the same noise to a gradient of one line, whose steps would show even more: they're as high as the line is thick. */
internal class NoisePainter {
    private val noise = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) RuntimeShader(NOISE) else null

    fun brush(gradient: Shader): Brush {
        val shader = if (noise != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            noise.apply { setInputShader("gradient", gradient) }
        } else {
            gradient
        }
        return object : ShaderBrush() {
            override fun createShader(size: Size) = shader
        }
    }
}

private const val ADD_NOISE = """
    half4 withNoise(float3 color, float2 at) {
        float noise = fract(52.9829189 * fract(dot(floor(at), float2(0.06711056, 0.00583715)))) - 0.5;
        return half4(half3(saturate(color + noise / 255.0)), 1.0);
    }
"""
private const val NOISE = ADD_NOISE + """
    uniform shader gradient;
    half4 main(float2 at) { return withNoise(gradient.eval(at).rgb, at); }
"""

/** Draws gradients one after the other, as in a drag, with the same shader or bitmap. */
internal class OklabPainter {
    private val shaders = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) OklabShaders() else null
    private val pixels = if (shaders == null) IntArray(SMALL * SMALL) else IntArray(0)

    fun brush(gradient: OklabGradient, size: Size): Brush {
        val shader = if (shaders != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            shaders.shader(gradient)
        } else {
            stretched(gradient, size)
        }
        return object : ShaderBrush() {
            override fun createShader(size: Size) = shader
        }
    }

    private fun stretched(gradient: OklabGradient, size: Size): Shader {
        for (row in 0 until SMALL) {
            for (column in 0 until SMALL) {
                val lab = gradient.lab((column + 0.5f) * size.width / SMALL, (row + 0.5f) * size.height / SMALL)
                pixels[row * SMALL + column] = Oklch.argb(lab.lightness, lab.a, lab.b)
            }
        }
        val bitmap = Bitmap.createBitmap(pixels, SMALL, SMALL, Bitmap.Config.ARGB_8888)
        return BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setScale(size.width / SMALL, size.height / SMALL) })
        }
    }

    private companion object {
        const val SMALL = 96
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class OklabShaders {
    private val flat by lazy { RuntimeShader(FLAT + COLOR) }
    private val hues by lazy { RuntimeShader(HUES + COLOR) }

    fun shader(gradient: OklabGradient): Shader = when (gradient) {
        is OklabGradient.Flat -> flat.apply {
            setFloatUniform("origin", gradient.origin.lightness, gradient.origin.a, gradient.origin.b)
            setFloatUniform("right", gradient.right.lightness, gradient.right.a, gradient.right.b)
            setFloatUniform("down", gradient.down.lightness, gradient.down.a, gradient.down.b)
        }

        is OklabGradient.Hues -> hues.apply {
            setFloatUniform("across", gradient.left, gradient.perPixel)
            setFloatUniform("down", gradient.top, gradient.downPerPixel)
            setFloatUniform("chroma", gradient.chroma)
        }
    }

    private companion object {
        const val COLOR = ADD_NOISE + """
            half4 colorOf(float3 lab, float2 at) {
                float3 lms = float3(
                    lab.x + 0.3963377774 * lab.y + 0.2158037573 * lab.z,
                    lab.x - 0.1055613458 * lab.y - 0.0638541728 * lab.z,
                    lab.x - 0.0894841775 * lab.y - 1.2914855480 * lab.z);
                lms = lms * lms * lms;
                float3 light = saturate(float3(
                    4.0767416621 * lms.x - 3.3077115913 * lms.y + 0.2309699292 * lms.z,
                    -1.2684380046 * lms.x + 2.6097574011 * lms.y - 0.3413193965 * lms.z,
                    -0.0041960863 * lms.x - 0.7034186147 * lms.y + 1.7076147010 * lms.z));
                float3 color = mix(1.055 * pow(max(light, float3(0.0031308)), float3(1.0 / 2.4)) - 0.055, light * 12.92,
                    step(light, float3(0.0031308)));
                return withNoise(color, at);
            }
        """
        const val FLAT = """
            uniform float3 origin;
            uniform float3 right;
            uniform float3 down;
            half4 colorOf(float3 lab, float2 at);
            half4 main(float2 at) { return colorOf(origin + right * at.x + down * at.y, at); }
        """
        const val HUES = """
            uniform float2 across;
            uniform float2 down;
            uniform float chroma;
            half4 colorOf(float3 lab, float2 at);
            half4 main(float2 at) {
                float hue = radians(across.x + across.y * at.x);
                return colorOf(float3(down.x + down.y * at.y, chroma * cos(hue), chroma * sin(hue)), at);
            }
        """
    }
}
