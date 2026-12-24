package com.osscv.bleremote.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import androidx.core.graphics.ColorUtils
import com.osscv.bleremote.R
import com.osscv.bleremote.core.Command

/** The last levels as thin bars, the newest at the right; a line shows how far it may go. */
class TrailView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var levels: List<Int> = emptyList()
    private var ceiling = 0

    fun show(levels: List<Int>, ceiling: Int) {
        this.levels = levels
        this.ceiling = ceiling
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val slot = width / 40f
        val w = slot - context.dp(2)
        val r = w / 2
        val on = color(R.attr.onStage)
        val unit = height / Command.MODE_COUNT.toFloat()
        paint.style = Paint.Style.FILL
        levels.forEachIndexed { i, l ->
            val x = width - (levels.size - i) * slot
            paint.color = ColorUtils.setAlphaComponent(on, if (i == levels.lastIndex) 255 else 130)
            canvas.drawRoundRect(x, height - (l * unit).coerceAtLeast(w), x + w, height.toFloat(), r, r, paint)
        }
        if (ceiling in 1 until Command.MODE_COUNT) {
            paint.color = ColorUtils.setAlphaComponent(on, 90)
            val y = height - ceiling * unit
            canvas.drawRect(0f, y - context.dp(1) / 2f, width.toFloat(), y + context.dp(1) / 2f, paint)
        }
    }
}
