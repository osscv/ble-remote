package com.osscv.bleremote.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import com.google.android.material.R as M

/** A rounded bar that fills up to [fraction]. */
class ProgressLine @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var color: Int = color(androidx.appcompat.R.attr.colorPrimary)

    var fraction = 0f
        set(value) {
            val v = value.coerceIn(0f, 1f)
            if (v == field) return
            field = v
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        val r = height / 2f
        paint.color = color(M.attr.colorSurfaceContainerHighest)
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, paint)
        if (fraction <= 0f) return
        paint.color = color
        canvas.drawRoundRect(0f, 0f, (width * fraction).coerceAtLeast(height.toFloat()), height.toFloat(), r, r, paint)
    }
}
