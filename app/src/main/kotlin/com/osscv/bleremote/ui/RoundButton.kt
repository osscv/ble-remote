package com.osscv.bleremote.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.util.AttributeSet
import androidx.annotation.DrawableRes
import androidx.appcompat.widget.AppCompatImageButton
import androidx.core.graphics.ColorUtils

/**
 * A round button for the player, on whatever colour the player has at the moment. The circle
 * may be smaller than what can be touched, which is never under 48 dp.
 */
class RoundButton @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : AppCompatImageButton(context, attrs) {

    /** Size of the circle in dp. */
    var circle = 44
    private var strong = false
    private var ink = 0
    private var ground = 0

    init {
        scaleType = ScaleType.CENTER
        minimumWidth = context.dp(48)
        minimumHeight = context.dp(48)
    }

    fun show(@DrawableRes icon: Int, label: CharSequence) {
        setImageResource(icon)
        contentDescription = label
        tooltipText = label
    }

    /** [strong] fills the circle with the text colour; otherwise it is a light tint of it. */
    fun colours(ink: Int, ground: Int, strong: Boolean) {
        if (this.ink == ink && this.ground == ground && this.strong == strong && background != null) return
        this.ink = ink
        this.ground = ground
        this.strong = strong
        val disc = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (strong) ink else ColorUtils.setAlphaComponent(ink, 36))
        }
        val inset = ((layoutParams?.width?.takeIf { it > 0 } ?: context.dp(48)) - context.dp(circle)).coerceAtLeast(0) / 2
        background = InsetDrawable(RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(if (strong) ground else ink, 60)), disc, null), inset)
        imageTintList = ColorStateList.valueOf(if (strong) ground else ink)
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else 0.38f
    }
}
