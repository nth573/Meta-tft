package vn.metatft.coach

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt

fun Context.dp(value: Int): Int =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).roundToInt()

fun Context.dpF(value: Float): Float =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)

fun roundedBg(fillColor: Int, radiusPx: Float, strokeColor: Int = 0, strokeWidthPx: Int = 0): GradientDrawable {
    return GradientDrawable().apply {
        setColor(fillColor)
        cornerRadius = radiusPx
        if (strokeWidthPx > 0 && strokeColor != 0) {
            setStroke(strokeWidthPx, strokeColor)
        }
    }
}

fun makePill(context: Context, text: String, bgColor: Int, textColor: Int, strokeColor: Int = 0): TextView {
    return TextView(context).apply {
        this.text = text
        setTextColor(textColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setPadding(context.dp(8), context.dp(3), context.dp(8), context.dp(3))
        gravity = Gravity.CENTER
        background = roundedBg(
            bgColor,
            context.dpF(10f),
            strokeColor,
            if (strokeColor != 0) context.dp(1) else 0
        )
    }
}

fun copyToClipboard(context: Context, label: String, text: String, toastMessage: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, toastMessage, Toast.LENGTH_SHORT).show()
}

fun LinearLayout.addSpacer(widthDp: Int = 0, heightDp: Int = 0) {
    val v = View(context)
    v.layoutParams = LinearLayout.LayoutParams(
        if (widthDp > 0) context.dp(widthDp) else 0,
        if (heightDp > 0) context.dp(heightDp) else 0
    )
    addView(v)
}
