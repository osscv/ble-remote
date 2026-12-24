package com.osscv.bleremote.ui

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.osscv.bleremote.R
import com.osscv.bleremote.surfaces.AppLook
import com.osscv.bleremote.surfaces.Disguise
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.google.android.material.R as M

/** Out of the recent apps, another name and icon, or none at all. */
class DisguiseActivity : ScreenActivity(R.string.disguise_title) {

    private var picture: Bitmap? = null
    private var typed: String? = null

    private val pick = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) lifecycleScope.launch {
            picture = withContext(Dispatchers.IO) { runCatching { square(uri) }.getOrNull() }
            render()
        }
    }

    override fun render() {
        content.removeAllViews()
        content.card(top = 4, padding = 12) {
            switchRow(R.drawable.ic_hide, getString(R.string.disguise_recents), getString(R.string.disguise_recents_text), prefs.hideFromRecents) {
                prefs.hideFromRecents = it
                getSystemService(android.app.ActivityManager::class.java).appTasks.forEach { t -> t.setExcludeFromRecents(it) }
            }
        }
        content.header(getString(R.string.disguise_icon))
        content.soft(getString(R.string.disguise_icon_text), top = 0)
        content.card(top = 8, padding = 12) { looks() }
        content.header(getString(R.string.disguise_own))
        content.card(top = 2, padding = 20) { own() }
        content.header(getString(R.string.disguise_honest))
        content.soft(getString(R.string.disguise_honest_text), top = 0)
    }

    private fun LinearLayout.looks() {
        val current = Disguise.current(context)
        for (line in AppLook.entries.chunked(5)) {
            val row = LinearLayout(context)
            for (look in line) {
                val label = getString(look.label)
                val item = context.column(4) {
                    gravity = Gravity.CENTER_HORIZONTAL
                    val image = ImageView(context)
                    if (look == AppLook.HIDDEN) {
                        image.setImageResource(R.drawable.ic_hide)
                        image.imageTintList = ColorStateList.valueOf(color(M.attr.colorOnSurfaceVariant))
                        val pad = context.dp(14)
                        image.setPadding(pad, pad, pad, pad)
                        image.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color(M.attr.colorSurfaceContainerHigh)) }
                    } else {
                        image.setImageResource(look.icon)
                    }
                    addView(image, LinearLayout.LayoutParams(context.dp(50), context.dp(50)))
                    text(label, M.attr.textAppearanceLabelMedium, if (look == current) androidx.appcompat.R.attr.colorPrimary else M.attr.colorOnSurface, top = 6, lines = 1).gravity = Gravity.CENTER
                    setPadding(paddingLeft, context.dp(8), paddingRight, context.dp(8))
                }
                if (look == current) item.background = GradientDrawable().apply { cornerRadius = context.dp(18).toFloat(); setStroke(context.dp(2), item.color(androidx.appcompat.R.attr.colorPrimary)) }
                item.isFocusable = true
                item.isSelected = look == current
                item.contentDescription = label
                item.setOnClickListener { choose(look) }
                row.addView(item, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            add(row, top = 2)
        }
    }

    private fun choose(look: AppLook) {
        if (look == Disguise.current(this)) return
        fun go() {
            Disguise.use(this, look)
            Toast.makeText(this, R.string.disguise_done, Toast.LENGTH_LONG).show()
            render()
        }
        if (look != AppLook.HIDDEN) return go()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.disguise_none_sure)
            .setMessage(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) R.string.disguise_none_new else R.string.disguise_none_old)
            .setPositiveButton(R.string.disguise_none_do) { _, _ -> go() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun LinearLayout.own() {
        soft(getString(R.string.disguise_own_text), top = 0)
        if (!Disguise.canPin(context)) {
            text(getString(R.string.disguise_unsupported), top = 10)
            return
        }
        lateinit var name: EditText
        val line = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val image = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color(M.attr.colorPrimaryContainer)) }
            val p = picture
            if (p != null) setImageDrawable(BitmapDrawable(resources, p)) else setImageResource(Disguise.current(context).icon.takeIf { it != 0 } ?: R.mipmap.ic_launcher)
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        line.addView(image, LinearLayout.LayoutParams(context.dp(56), context.dp(56)))
        line.addView(
            context.column { name = field(getString(R.string.disguise_name), typed ?: prefs.ownAppName.orEmpty(), MAX_NAME) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = context.dp(16) },
        )
        add(line, top = 8)
        buttons(
            makeButton(getString(if (picture == null) R.string.disguise_picture else R.string.disguise_picture_change), kind = Kind.OUTLINED) {
                typed = name.text.toString()
                pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            makeButton(getString(R.string.disguise_add), kind = Kind.TONAL) {
                val own = name.text.toString().trim().take(MAX_NAME)
                prefs.ownAppName = own.ifEmpty { null }
                if (!Disguise.pin(context, own.ifEmpty { Disguise.name(context) }, picture)) Toast.makeText(context, R.string.disguise_unsupported, Toast.LENGTH_LONG).show()
            },
            top = 14,
        )
    }

    /** The middle of the picture, with the margin that round icons cut away. */
    private fun square(uri: Uri): Bitmap {
        val whole = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                d.setTargetSampleSize((minOf(info.size.width, info.size.height) / SIZE).coerceAtLeast(1))
            }
        } else {
            @Suppress("DEPRECATION")
            MediaStore.Images.Media.getBitmap(contentResolver, uri)
        }
        val side = minOf(whole.width, whole.height)
        val middle = Bitmap.createBitmap(whole, (whole.width - side) / 2, (whole.height - side) / 2, side, side)
        return Bitmap.createScaledBitmap(middle, SIZE, SIZE, true)
    }

    private companion object {
        const val MAX_NAME = 20
        const val SIZE = 432
    }
}
