package vn.metatft.coach

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

object TeamCode {
    private const val URL_TEMPLATE =
        "https://raw.communitydragon.org/%s/plugins/rcp-be-lol-game-data/global/default/v1/tftchampions-teamplanner.json"
    private const val TTL_MS = 24 * 60 * 60 * 1000L

    private val pool = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var setCodes: Map<String, Map<String, String>> = emptyMap()

    fun build(context: Context, comp: Comp, onResult: (String) -> Unit) {
        val appCtx = context.applicationContext
        pool.execute {
            val code = try {
                ensureLoaded(appCtx)
                generate(comp)
            } catch (_: Exception) {
                ""
            }
            main.post { onResult(code) }
        }
    }

    private fun ensureLoaded(context: Context) {
        if (setCodes.isNotEmpty()) return
        val map = HashMap<String, Map<String, String>>()
        for (branch in listOf("latest", "pbe")) {
            try {
                val file = File(context.cacheDir, "teamplanner_$branch.json")
                val body = if (file.exists() && System.currentTimeMillis() - file.lastModified() < TTL_MS) {
                    file.readText()
                } else {
                    val conn = URL(String.format(Locale.US, URL_TEMPLATE, branch)).openConnection() as HttpURLConnection
                    conn.connectTimeout = 10000
                    conn.readTimeout = 10000
                    val text = conn.inputStream.bufferedReader().readText()
                    file.writeText(text)
                    text
                }
                val json = JSONObject(body)
                val keys = json.keys()
                while (keys.hasNext()) {
                    val setId = keys.next()
                    val arr = json.optJSONArray(setId) ?: continue
                    map[setId] = parseSet(arr)
                }
            } catch (_: Exception) {
            }
        }
        setCodes = map
    }

    private fun parseSet(arr: JSONArray): Map<String, String> {
        val out = HashMap<String, String>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val hexCode = obj.optString("team_planner_code")
                .ifBlank { obj.optInt("team_planner_code", 0).takeIf { it > 0 }?.toString(16)?.padStart(3, '0') ?: "" }
            if (hexCode.isBlank()) continue

            val api = obj.optString("character_id").ifBlank { obj.optString("apiName") }
            val name = obj.optString("display_name").ifBlank { obj.optString("name") }
            if (api.isNotBlank()) out[norm(api)] = hexCode
            if (name.isNotBlank()) out[norm(name)] = hexCode
        }
        return out
    }

    private fun generate(comp: Comp): String {
        val targetSet = "TFTSet${comp.setNumber}"
        val codes = setCodes[targetSet]
            ?: setCodes.entries.maxByOrNull { it.key }?.value
            ?: return ""

        val slots = ArrayList<String>(10)
        for (u in comp.units.take(10)) {
            val code = codes[norm(u.apiName)] ?: codes[norm(u.name)]
            if (code != null) slots.add(code.padStart(3, '0').takeLast(3))
        }
        if (slots.isEmpty()) return ""
        while (slots.size < 10) slots.add("000")
        return "02${slots.joinToString("")}$targetSet"
    }

    private fun norm(s: String): String =
        s.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "")
}
