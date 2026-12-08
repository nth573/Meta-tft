package vn.metatft.coach

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import kotlin.math.roundToInt

object Palette {
    val bg: Int = Color.parseColor("#070C18")
    val bgTop: Int = Color.parseColor("#0C1326")
    val card: Int = Color.parseColor("#10192E")
    val cardSoft: Int = Color.parseColor("#16233A")
    val line: Int = Color.parseColor("#1FFFFFFF")
    val text: Int = Color.parseColor("#E8EFFC")
    val textDim: Int = Color.parseColor("#8FA3BE")
    val gold: Int = Color.parseColor("#FFC939")
    val goldSoft: Int = Color.parseColor("#33FFC939")
    val red: Int = Color.parseColor("#E5322D")
}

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
