package vn.metatft.coach

import android.graphics.Color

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
    val green: Int = Color.parseColor("#2EE694")
    val red: Int = Color.parseColor("#E5322D")
    val purple: Int = Color.parseColor("#A855F7")
    val blue: Int = Color.parseColor("#3B82F6")
    val orange: Int = Color.parseColor("#F97316")

    fun costColor(cost: Int): Int = when (cost) {
        1 -> Color.parseColor("#8E9AAF")
        2 -> Color.parseColor("#22C55E")
        3 -> Color.parseColor("#3B82F6")
        4 -> Color.parseColor("#A855F7")
        5 -> Color.parseColor("#F59E0B")
        else -> Color.parseColor("#64748B")
    }

    fun tierColor(tier: String): Int = when (tier.uppercase()) {
        "S" -> Color.parseColor("#FF5C5C")
        "A" -> Color.parseColor("#FFA940")
        "B" -> Color.parseColor("#FADB14")
        "C" -> Color.parseColor("#52C41A")
        else -> Color.parseColor("#8FA3BE")
    }
}
