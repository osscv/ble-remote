package com.osscv.bleremote.ui

import android.content.Context
import android.text.Layout
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.appcompat.widget.AppCompatTextView
import kotlin.math.abs

/** One line that gets a little smaller before it is cut off, for large text and narrow phones. */
class FitTextView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : AppCompatTextView(context, attrs) {

    /** The size it has when there is room. Taken from the style at the first measuring. */
    private var full = 0f

    /** How small it may get, as a part of [full]. */
    var least = 0.72f

    /** Never larger than this, in pixels: set by [evenOut]. */
    private var limit = Float.MAX_VALUE
        set(value) {
            field = value
            forceLayout()
            (parent as? View)?.forceLayout()
        }

    init {
        maxLines = 1
        if (ellipsize == null) ellipsize = TextUtils.TruncateAt.END
    }

    override fun onTextChanged(text: CharSequence?, start: Int, before: Int, after: Int) {
        super.onTextChanged(text, start, before, after)
        // Otherwise a text in a field of fixed width is not measured again.
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (full == 0f) full = textSize
        val room = MeasureSpec.getSize(widthMeasureSpec) - compoundPaddingLeft - compoundPaddingRight
        if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED && room > 0) {
            val needed = Layout.getDesiredWidth(text, paint) * full / textSize
            var size = (if (needed <= room) full else (full * room / needed * 0.98f).coerceAtLeast(full * least)).coerceAtMost(limit)
            if (abs(size - textSize) > 0.5f) setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
            // Letters are as wide as whole pixels on some screens, so a smaller text is not smaller by just as much.
            while (size > full * least && Layout.getDesiredWidth(text, paint) > room) {
                size = (size - 0.5f).coerceAtLeast(full * least)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    companion object {
        /** Words that stand next to each other look wrong in different sizes: all take the smallest. Call it from onMeasure. */
        fun evenOut(labels: List<FitTextView>, measure: () -> Unit) {
            labels.forEach { it.limit = Float.MAX_VALUE }
            measure()
            val smallest = labels.minOfOrNull { it.textSize } ?: return
            if (labels.none { it.textSize > smallest + 0.5f }) return
            labels.forEach { it.limit = smallest }
            measure()
        }
    }
}
