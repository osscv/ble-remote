package com.osscv.bleremote.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.LinearLayout
import androidx.annotation.ColorRes
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.MaterialColors
import com.osscv.bleremote.R
import com.google.android.material.R as M

/** The colour families of tiles and scenes: a soft [fill], [ink] for line work, and [deep] behind white. */
enum class Hue(@ColorRes val fill: Int, @ColorRes val ink: Int, @ColorRes val deep: Int) {
    BLUE(R.color.hue_blue, R.color.hue_blue_ink, R.color.hue_blue_deep),
    LILAC(R.color.hue_lilac, R.color.hue_lilac_ink, R.color.hue_lilac_deep),
    AMBER(R.color.hue_amber, R.color.hue_amber_ink, R.color.hue_amber_deep),
    MINT(R.color.hue_mint, R.color.hue_mint_ink, R.color.hue_mint_deep),
    ROSE(R.color.hue_rose, R.color.hue_rose_ink, R.color.hue_rose_deep),
    SAND(R.color.hue_sand, R.color.hue_sand_ink, R.color.hue_sand_deep),
    /** The one tile that stands out in dark mode. */
    FEATURE(R.color.feature, R.color.feature_ink, R.color.hue_blue_deep),
}

/** The coloured area behind the header: a gradient over its first part, with a soft light in the corner. */
class StageDrawable(private val from: Int, private val to: Int, private val glow: Int, private val reach: Float, private val corner: Float = 0f) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val light = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    override fun onBoundsChange(bounds: Rect) {
        rect.set(bounds)
        val end = minOf(reach, bounds.height().toFloat()).coerceAtLeast(1f)
        paint.shader = LinearGradient(0f, bounds.top.toFloat(), bounds.width() * 0.25f, bounds.top + end, from, to, Shader.TileMode.CLAMP)
        light.shader = RadialGradient(
            bounds.left + bounds.width() * 0.92f, bounds.top.toFloat(), (bounds.width() * 0.75f).coerceAtLeast(1f),
            glow, ColorUtils.setAlphaComponent(glow, 0), Shader.TileMode.CLAMP,
        )
    }

    override fun draw(canvas: Canvas) {
        canvas.drawRoundRect(rect, corner, corner, paint)
        canvas.drawRoundRect(rect, corner, corner, light)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    companion object {
        /** In the colours of the current look; [corner] in dp for cards. */
        fun of(context: Context, corner: Int = 0, reach: Int = 380): StageDrawable {
            fun c(attr: Int) = MaterialColors.getColor(context, attr, 0)
            return StageDrawable(c(R.attr.stageStart), c(R.attr.stageEnd), c(R.attr.stageGlow), context.dp(reach).toFloat(), context.dp(corner).toFloat())
        }
    }
}

/** A plain gradient picture in one colour, for scenes. */
fun Context.picture(@ColorRes deep: Int, corner: Int = 20): Drawable {
    val c = getColor(deep)
    val light = ColorUtils.blendARGB(c, 0xFFFFFFFF.toInt(), 0.16f)
    return StageDrawable(light, c, 0x1FFFFFFF, dp(110).toFloat(), dp(corner).toFloat())
}

/**
 * Decoration for tiles: a glossy ribbon that loops in from the top right corner. Built from
 * strokes that get thinner and lighter, so it needs no image files. [shape] picks one of six.
 */
class RibbonArt(private val colour: Int, private val back: Int, private val shape: Int) : Drawable() {
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()

    override fun onBoundsChange(bounds: Rect) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        val p = SHAPES[shape.mod(SHAPES.size)]
        path.reset()
        path.moveTo(bounds.left + p[0] * w, bounds.top + p[1] * h)
        for (i in 2 until p.size step 6) {
            path.cubicTo(
                bounds.left + p[i] * w, bounds.top + p[i + 1] * h,
                bounds.left + p[i + 2] * w, bounds.top + p[i + 3] * h,
                bounds.left + p[i + 4] * w, bounds.top + p[i + 5] * h,
            )
        }
    }

    override fun draw(canvas: Canvas) {
        val width = bounds.height() * 0.24f
        val dark = ColorUtils.blendARGB(back, colour, 0.62f)
        val bright = ColorUtils.blendARGB(back, 0xFFFFFFFF.toInt(), 0.45f)
        for (i in 0 until LAYERS) {
            val t = i / (LAYERS - 1f)
            stroke.strokeWidth = width * (1f - 0.86f * t)
            stroke.color = ColorUtils.blendARGB(dark, bright, t * t * 0.9f)
            canvas.save()
            canvas.translate(-width * 0.13f * t, -width * 0.13f * t)
            canvas.drawPath(path, stroke)
            canvas.restore()
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    private companion object {
        const val LAYERS = 9

        /** A start point, then curves (two handles and an end), all as parts of the width and height. */
        val SHAPES = arrayOf(
            floatArrayOf(0.12f, -0.15f, 0.10f, 0.55f, 0.55f, 0.85f, 0.70f, 0.40f, 0.80f, 0.10f, 1.00f, 0.15f, 1.20f, 0.45f),
            floatArrayOf(0.30f, 0.20f, 0.45f, -0.10f, 0.95f, 0.05f, 0.80f, 0.42f, 0.65f, 0.75f, 0.25f, 0.60f, 0.50f, 0.30f, 0.70f, 0.08f, 1.00f, 0.50f, 1.20f, 0.75f),
            floatArrayOf(0.15f, 0.10f, 0.35f, 0.65f, 0.50f, -0.25f, 0.68f, 0.35f, 0.80f, 0.75f, 0.95f, 0.30f, 1.20f, 0.35f),
            floatArrayOf(0.35f, -0.20f, 0.20f, 0.35f, 0.55f, 0.40f, 0.62f, 0.12f, 0.70f, -0.15f, 1.00f, 0.20f, 0.85f, 0.50f, 0.75f, 0.70f, 1.00f, 0.80f, 1.20f, 0.70f),
            floatArrayOf(0.20f, 0.45f, 0.30f, 0.00f, 0.60f, 0.00f, 0.62f, 0.35f, 0.64f, 0.70f, 0.95f, 0.70f, 1.20f, 0.05f),
            floatArrayOf(0.45f, -0.20f, 0.95f, 0.15f, 0.20f, 0.35f, 0.55f, 0.58f, 0.80f, 0.72f, 0.95f, 0.45f, 1.20f, 0.55f),
        )
    }
}

/** The light sheet below the header: rounded at the top, and everything on it is cut to that shape. */
class SheetLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {
    init {
        setBackgroundColor(color(M.attr.colorSurface))
        val radius = context.dp(30)
        outlineProvider = object : ViewOutlineProvider() {
            // Reaches below the edge, so only the top corners are round.
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height + radius, radius.toFloat())
        }
        clipToOutline = true
    }

    /** On tablets and TVs the content stays a comfortable width, in the middle. */
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val side = ((MeasureSpec.getSize(widthSpec) - context.dp(MAX_WIDTH)) / 2).coerceAtLeast(0)
        if (paddingLeft != side) setPadding(side, paddingTop, side, paddingBottom)
        super.onMeasure(widthSpec, heightSpec)
    }

    private companion object {
        const val MAX_WIDTH = 760
    }
}
