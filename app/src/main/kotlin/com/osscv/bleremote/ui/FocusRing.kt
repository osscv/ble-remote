package com.osscv.bleremote.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver

/**
 * Shows where you are when a TV remote or a keyboard moves around: a ring around whatever
 * has the focus, the same on every screen. Not drawn while fingers are used.
 */
class FocusRing(context: Context) : View(context) {

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val now = Rect()
    private val spot = Rect()
    private val shape = RectF()
    private val origin = IntArray(2)
    private var radius = 0f
    private val follow = ViewTreeObserver.OnPreDrawListener {
        update()
        true
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isFocusable = false
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(follow)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(follow)
        super.onDetachedFromWindow()
    }

    private fun update() {
        val target = if (isInTouchMode) null else rootView.findFocus()
        now.setEmpty()
        // A list that merely scrolls is not something to point at.
        if (target != null && (target !is ViewGroup || target.isClickable) && target.getGlobalVisibleRect(now)) {
            getLocationInWindow(origin)
            now.offset(-origin[0], -origin[1])
            radius = minOf(target.height / 2f, context.dp(26).toFloat())
        }
        if (now != spot) {
            spot.set(now)
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (spot.isEmpty) return
        // Light with a dark edge, so it shows on every colour of the app.
        for ((color, width) in listOf(0xFF14121A.toInt() to 6, 0xFFFFFFFF.toInt() to 3)) {
            line.color = color
            line.strokeWidth = context.dp(width).toFloat()
            val out = context.dp(1).toFloat()
            shape.set(spot.left - out, spot.top - out, spot.right + out, spot.bottom + out)
            canvas.drawRoundRect(shape, radius + out, radius + out, line)
        }
    }
}
