package dev.ondt.zulix.ui.channel

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.Half
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ShaderBrush
import dev.ondt.zulix.ui.theme.Lab
import dev.ondt.zulix.ui.theme.Oklch
import dev.ondt.zulix.ui.theme.SrgbLimits
import dev.ondt.zulix.ui.theme.radians
import java.nio.ShortBuffer
import kotlin.math.cos
import kotlin.math.sin

/**
 * An area whose colors are worked out in OKLab for every pixel, with noise of less than a step of a color, so that no steps show. What
 * sRGB doesn't have is cut off, if it isn't limited before. That only matters for the outer half of the pixels at the edge of a shape.
 * Before Android 13, which has no shaders of an app's own, a small bitmap is stretched instead.
 */
internal sealed interface OklabGradient {
    fun lab(x: Float, y: Float): Lab

    /**
     * Each pixel to the right or down is another [right] or [down] from [origin]. If it [isLimited], what sRGB doesn't have is less strong
     * instead of cut off.
     */
    class Flat(val origin: Lab, val right: Lab, val down: Lab, val isLimited: Boolean = false) : OklabGradient {
        override fun lab(x: Float, y: Float): Lab {
            val lab = Lab(
                origin.lightness + right.lightness * x + down.lightness * y,
                origin.a + right.a * x + down.a * y,
                origin.b + right.b * x + down.b * y,
            )
            if (!isLimited) return lab
            val chroma = lab.chroma
            val most = SrgbLimits.max(lab.lightness, lab.hue)
            return if (chroma <= most) lab else Lab(lab.lightness, lab.a * most / chroma, lab.b * most / chroma)
        }
    }

    /** Hues from [left] on across and lightnesses from [top] on down, in one [chroma]. */
    class Hues(val chroma: Float, val left: Float, val perPixel: Float, val top: Float, val downPerPixel: Float) : OklabGradient {
        override fun lab(x: Float, y: Float): Lab {
            val hue = left + perPixel * x
            return Lab(top + downPerPixel * y, chroma * cos(hue.radians), chroma * sin(hue.radians))
        }
    }

    /** The same in the chroma of one [strength], see [fieldChroma]. */
    class EvenHues(val left: Float, val perPixel: Float, val top: Float, val downPerPixel: Float, val strength: Float) : OklabGradient {
        override fun lab(x: Float, y: Float): Lab {
            val hue = left + perPixel * x
            val lightness = (top + downPerPixel * y).coerceIn(0f, 1f)
            val chroma = fieldChroma(lightness, hue, strength)
            return Lab(lightness, chroma * cos(hue.radians), chroma * sin(hue.radians))
        }
    }
}

/** At the strength [EVEN_STRENGTH] it's the same for nearly all hues, see [SrgbLimits]. More goes to the most that sRGB has, less to gray. */
internal fun fieldChroma(lightness: Float, hue: Float, strength: Float): Float {
    val even = SrgbLimits.even(lightness, hue)
    return if (strength < EVEN_STRENGTH) {
        even * strength / EVEN_STRENGTH
    } else {
        even + (SrgbLimits.max(lightness, hue) - even) * (strength - EVEN_STRENGTH) / (1 - EVEN_STRENGTH)
    }
}

/** The other way round. */
internal fun fieldStrength(lightness: Float, hue: Float, chroma: Float): Float {
    val even = SrgbLimits.even(lightness, hue)
    val most = SrgbLimits.max(lightness, hue)
    return when {
        even <= 0f -> EVEN_STRENGTH
        chroma <= even || most <= even -> chroma / even * EVEN_STRENGTH
        else -> EVEN_STRENGTH + (1 - EVEN_STRENGTH) * (chroma - even) / (most - even)
    }.coerceIn(0f, 1f)
}

private const val EVEN_STRENGTH = 0.7f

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
    private val limits by lazy {
        BitmapShader(limitsBitmap, Shader.TileMode.REPEAT, Shader.TileMode.CLAMP).apply { filterMode = BitmapShader.FILTER_MODE_LINEAR }
    }
    private val limited by lazy { RuntimeShader(LIMITED + COLOR).apply { setInputBuffer("limits", limits) } }
    private val evenHues by lazy { RuntimeShader(EVEN_HUES + COLOR).apply { setInputBuffer("limits", limits) } }

    fun shader(gradient: OklabGradient): Shader = when (gradient) {
        is OklabGradient.Flat -> (if (gradient.isLimited) limited else flat).apply {
            setFloatUniform("origin", gradient.origin.lightness, gradient.origin.a, gradient.origin.b)
            setFloatUniform("right", gradient.right.lightness, gradient.right.a, gradient.right.b)
            setFloatUniform("down", gradient.down.lightness, gradient.down.a, gradient.down.b)
        }

        is OklabGradient.Hues -> hues.apply {
            setFloatUniform("across", gradient.left, gradient.perPixel)
            setFloatUniform("down", gradient.top, gradient.downPerPixel)
            setFloatUniform("chroma", gradient.chroma)
        }

        is OklabGradient.EvenHues -> evenHues.apply {
            setFloatUniform("across", gradient.left, gradient.perPixel)
            setFloatUniform("down", gradient.top, gradient.downPerPixel)
            setFloatUniform("strength", gradient.strength)
        }
    }

    private companion object {
        /** The buffer takes the bits of the halves as they are. */
        @SuppressLint("HalfFloat")
        private fun limitsAsHalves(): ShortBuffer {
            val chromas = SrgbLimits.chromas
            val halves = ShortBuffer.allocate(SrgbLimits.HUES * SrgbLimits.LIGHTNESSES * 4)
            for (place in 0 until SrgbLimits.HUES * SrgbLimits.LIGHTNESSES) {
                val at = place * SrgbLimits.KINDS
                halves.put(Half.toHalf(chromas[at])).put(Half.toHalf(chromas[at + 2])).put(0).put(Half.toHalf(1f))
            }
            halves.rewind()
            return halves
        }

        /** The most and the even chroma of [SrgbLimits] for a shader, which reads between its places by itself. */
        val limitsBitmap: Bitmap by lazy {
            Bitmap.createBitmap(SrgbLimits.HUES, SrgbLimits.LIGHTNESSES, Bitmap.Config.RGBA_F16).apply {
                copyPixelsFromBuffer(limitsAsHalves())
            }
        }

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
        const val LIMITS = """
            uniform shader limits;
            float2 limitsAt(float hue, float lightness) { return limits.eval(float2(hue + 0.5, lightness * ${SrgbLimits.LIGHTNESSES - 1}.0 + 0.5)).rg; }
            half4 colorOf(float3 lab, float2 at);
        """
        const val LIMITED = LIMITS + """
            uniform float3 origin;
            uniform float3 right;
            uniform float3 down;
            half4 main(float2 at) {
                float3 lab = origin + right * at.x + down * at.y;
                float chroma = length(lab.yz);
                if (chroma > 0.0001) {
                    float hue = mod(degrees(atan(lab.z, lab.y)), 360.0);
                    lab.yz *= min(1.0, limitsAt(hue, lab.x).x / chroma);
                }
                return colorOf(lab, at);
            }
        """
        const val EVEN_HUES = LIMITS + """
            uniform float2 across;
            uniform float2 down;
            uniform float strength;
            half4 main(float2 at) {
                float hue = across.x + across.y * at.x;
                float lightness = saturate(down.x + down.y * at.y);
                float2 limit = limitsAt(mod(hue, 360.0), lightness);
                float chroma = strength < $EVEN_STRENGTH ? limit.y * strength / $EVEN_STRENGTH
                    : mix(limit.y, limit.x, (strength - $EVEN_STRENGTH) / (1.0 - $EVEN_STRENGTH));
                return colorOf(float3(lightness, chroma * cos(radians(hue)), chroma * sin(radians(hue))), at);
            }
        """
    }
}
