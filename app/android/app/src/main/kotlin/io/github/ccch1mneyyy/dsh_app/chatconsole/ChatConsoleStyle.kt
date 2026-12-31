package io.github.ccch1mneyyy.dsh_app.chatconsole

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.Drawable
import android.util.TypedValue

/**
 * Surfaces, neon gradients and the two hand-drawn pieces the console wears:
 * [NeonRingDrawable] (a rotating gradient ring around the beacon and the panel) and
 * [GlowDrawable] (the breathing halo behind the beacon while an agent is running).
 */
object ConsoleColors {
    // The neon triad the ring sweeps through.
    const val NEON_A = 0xFF7C4DFF.toInt()
    const val NEON_B = 0xFF00E5FF.toInt()
    const val NEON_C = 0xFFFF3D81.toInt()

    const val DARK_SURFACE_TOP = 0xF2161A22.toInt()
    const val DARK_SURFACE_BOTTOM = 0xF20E1117.toInt()
    const val DARK_HAIRLINE = 0x33FFFFFF
    const val DARK_INK = 0xFFEAF2FF.toInt()
    const val DARK_MUTED = 0xFF8E9AB0.toInt()
    const val DARK_FIELD = 0xFF1D2430.toInt()

    const val LIGHT_SURFACE_TOP = 0xF7FFFFFF.toInt()
    const val LIGHT_SURFACE_BOTTOM = 0xF2EEF3FB.toInt()
    const val LIGHT_HAIRLINE = 0x1F0B152D
    const val LIGHT_INK = 0xFF161C26.toInt()
    const val LIGHT_MUTED = 0xFF5C6676.toInt()
    const val LIGHT_FIELD = 0xFFE7ECF5.toInt()

    const val USER_BUBBLE = 0x334B7DFF
    const val AI_BUBBLE = 0x1FFFFFFF
    const val OK = 0xFF30D158.toInt()
    const val DANGER = 0xFFFF6B6B.toInt()

    fun dark(context: Context): Boolean =
        context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES

    fun surfaceTop(context: Context): Int = if (dark(context)) DARK_SURFACE_TOP else LIGHT_SURFACE_TOP
    fun surfaceBottom(context: Context): Int = if (dark(context)) DARK_SURFACE_BOTTOM else LIGHT_SURFACE_BOTTOM
    fun hairline(context: Context): Int = if (dark(context)) DARK_HAIRLINE else LIGHT_HAIRLINE
    fun ink(context: Context): Int = if (dark(context)) DARK_INK else LIGHT_INK
    fun muted(context: Context): Int = if (dark(context)) DARK_MUTED else LIGHT_MUTED
    fun field(context: Context): Int = if (dark(context)) DARK_FIELD else LIGHT_FIELD
}

internal fun Context.dp(v: Float): Int =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

internal fun Context.sp(v: Float): Float =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

/** A rotating neon ring: three colour stops swept around, angle owned by the caller. */
class NeonRingDrawable(
    private val strokePx: Float,
    private val arc: Float = 0.62f,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokePx
        strokeCap = Paint.Cap.ROUND
    }
    private val box = RectF()
    private var angles = 0f
    private val path = Path()

    fun setAngle(degrees: Float) {
        angles = degrees % 360f
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val inset = strokePx / 2f + 1f
        box.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset)
        paint.shader = SweepGradient(
            box.centerX(), box.centerY(),
            intArrayOf(ConsoleColors.NEON_A, ConsoleColors.NEON_B, ConsoleColors.NEON_C, ConsoleColors.NEON_A),
            floatArrayOf(0f, 0.34f, 0.68f, 1f),
        )
        canvas.save()
        canvas.rotate(angles, box.centerX(), box.centerY())
        path.reset()
        path.addArc(box, 0f, 360f * arc)
        canvas.drawPath(path, paint)
        path.reset()
        path.addArc(box, 180f, 360f * arc)
        canvas.drawPath(path, paint)
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/** Soft halo that breathes behind the beacon. [level] 0..1 scales radius and alpha. */
class GlowDrawable(private val color: Int = ConsoleColors.NEON_B) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var level = 0f
    private val box = RectF()

    fun setLevel(v: Float) {
        level = v.coerceIn(0f, 1f)
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        box.set(b)
        val cx = box.centerX()
        val cy = box.centerY()
        val radius = box.width() / 2f
        paint.shader = RadialGradient(
            cx, cy, radius,
            intArrayOf(withAlpha(color, (150 * level).toInt()), withAlpha(color, (60 * level).toInt()), withAlpha(color, 0)),
            floatArrayOf(0.58f, 0.78f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, radius, paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

internal fun withAlpha(color: Int, alpha: Int): Int =
    (color and 0x00FFFFFF) or ((alpha.coerceIn(0, 255)) shl 24)

/** Glass card: a top-to-bottom fall, a rim of light and a hairline, like the pet's cards. */
class GlassDrawable(
    private val top: Int,
    private val bottom: Int,
    private val hairline: Int,
    private val radius: Float,
    private val strokePx: Float,
) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokePx
    }
    private val path = Path()
    private val box = RectF()
    private var shaderTop = Float.NaN

    override fun draw(canvas: Canvas) {
        val b = bounds
        val inset = strokePx / 2f
        box.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset)
        if (box.top != shaderTop) {
            fill.shader = LinearGradient(0f, box.top, 0f, box.bottom, top, bottom, Shader.TileMode.CLAMP)
            val fade = minOf(box.height() / 3f, radius * 1.6f)
            rim.shader = LinearGradient(
                0f, box.top, 0f, box.top + fade,
                0x66FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP,
            )
            shaderTop = box.top
        }
        path.reset()
        path.addRoundRect(box, radius, radius, Path.Direction.CW)
        canvas.drawPath(path, fill)
        canvas.drawPath(path, rim)
        rim.shader = null
        rim.color = hairline
        canvas.drawPath(path, rim)
    }

    override fun setAlpha(alpha: Int) { fill.alpha = alpha; rim.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { fill.colorFilter = colorFilter; rim.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
