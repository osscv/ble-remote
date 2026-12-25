package com.osscv.bleremote.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import com.google.android.material.R as M
import com.google.android.material.color.MaterialColors

/** How strong something is: one, two or three filled dots. */
class StrengthDots(context: Context, private val strength: Int) : Drawable() {

    private val size = context.dp(7).toFloat()
    private val gap = context.dp(4).toFloat()
    private val on = MaterialColors.getColor(context, androidx.appcompat.R.attr.colorPrimary, 0)
    private val off = MaterialColors.getColor(context, M.attr.colorOutlineVariant, 0)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun getIntrinsicWidth() = (size * MOST + gap * (MOST - 1)).toInt()
    override fun getIntrinsicHeight() = size.toInt()

    override fun draw(canvas: Canvas) {
        repeat(MOST) { i ->
            paint.color = if (i < strength) on else off
            canvas.drawCircle(bounds.left + size / 2 + i * (size + gap), bounds.exactCenterY(), size / 2, paint)
        }
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    private companion object {
        const val MOST = 3
    }
}
