package vn.metatft.coach

import android.content.Context
import android.content.SharedPreferences

object AppPrefs {
    private const val PREF = "metatft_coach_prefs"
    private const val KEY_LANG = "lang"
    private const val KEY_SET = "set_override"
    private const val KEY_QUEUE = "queue"
    private const val KEY_RANK = "rank"
    private const val KEY_CUSTOM_BASE = "custom_api_base"
    private const val KEY_PINNED_IDS = "pinned_comp_ids"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun getLanguage(context: Context): String = prefs(context).getString(KEY_LANG, "vi_vn") ?: "vi_vn"
    fun setLanguage(context: Context, lang: String) = prefs(context).edit().putString(KEY_LANG, lang).apply()

    fun getSetOverride(context: Context): Int = prefs(context).getInt(KEY_SET, 0) // 0 = auto
    fun setSetOverride(context: Context, setNum: Int) = prefs(context).edit().putInt(KEY_SET, setNum).apply()

    fun getQueue(context: Context): String = prefs(context).getString(KEY_QUEUE, "1100") ?: "1100"
    fun setQueue(context: Context, queue: String) = prefs(context).edit().putString(KEY_QUEUE, queue).apply()

    fun getRank(context: Context): String = prefs(context).getString(KEY_RANK, "PLATINUM") ?: "PLATINUM"
    fun setRank(context: Context, rank: String) = prefs(context).edit().putString(KEY_RANK, rank).apply()

    fun getCustomApiBase(context: Context): String = prefs(context).getString(KEY_CUSTOM_BASE, "") ?: ""
    fun setCustomApiBase(context: Context, url: String) = prefs(context).edit().putString(KEY_CUSTOM_BASE, url.trim()).apply()

    fun getPinnedIds(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_PINNED_IDS, emptySet())?.toSet() ?: emptySet()

    fun togglePinned(context: Context, compId: String): Boolean {
        val current = getPinnedIds(context).toMutableSet()
        val pinned = if (current.contains(compId)) {
            current.remove(compId)
            false
        } else {
            current.add(compId)
            true
        }
        prefs(context).edit().putStringSet(KEY_PINNED_IDS, current).apply()
        return pinned
    }
}
