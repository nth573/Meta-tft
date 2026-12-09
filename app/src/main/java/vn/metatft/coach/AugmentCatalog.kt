package vn.metatft.coach

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.min

data class AugmentEntry(
    val apiName: String,
    val name: String,
    val normName: String,
    val words: List<String>,
    val tier: String
)

object AugmentCatalog {
    private const val METATFT_TIERS_API = "https://api-hc.metatft.com/tft-stat-api/augments_tiers"
    private const val CDRAGON_VI = "https://raw.communitydragon.org/latest/cdragon/tft/vi_vn.json"
    private const val DICT_TTL_MS = 7 * 24 * 60 * 60 * 1000L
    private val loaderPool = Executors.newSingleThreadExecutor()

    @Volatile
    var entries: List<AugmentEntry> = emptyList()
        private set

    fun ensureLoaded(
        context: Context,
        onProgress: (done: Int, total: Int, status: String) -> Unit = { _, _, _ -> },
        onReady: (count: Int, error: String?) -> Unit
    ) {
        if (entries.isNotEmpty()) {
            onReady(entries.size, null)
            return
        }
        val appCtx = context.applicationContext
        loaderPool.execute {
            var err: String? = null
            try {
                loadBlocking(appCtx, onProgress)
            } catch (e: Exception) {
                err = e.message ?: "Lỗi mạng"
            }
            onReady(entries.size, err)
        }
    }

    private fun fetchMetaTftTiers(context: Context): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val cacheFile = File(context.cacheDir, "metatft_augments_tiers.json")
        val raw = try {
            val conn = (URL(METATFT_TIERS_API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10000
                readTimeout = 15000
                setRequestProperty("User-Agent", "Mozilla/5.0")
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode in 200..299) {
                val text = conn.inputStream.bufferedReader().readText()
                if (text.contains("tierList")) cacheFile.writeText(text)
                text
            } else if (cacheFile.exists()) {
                cacheFile.readText()
            } else ""
        } catch (_: Exception) {
            if (cacheFile.exists()) cacheFile.readText() else ""
        }

        if (raw.isBlank()) return out
        try {
            val root = JSONObject(raw)
            val c1 = root.optJSONObject("content")
            val c2 = c1?.optJSONObject("content")
            val tierList = c2?.optJSONArray("tierList") ?: c1?.optJSONArray("tierList") ?: return out
            for (i in 0 until tierList.length()) {
                val tObj = tierList.optJSONObject(i) ?: continue
                val label = tObj.optString("label").trim().uppercase(Locale.US)
                if (label.isBlank()) continue
                val arr = tObj.optJSONArray("content") ?: continue
                for (j in 0 until arr.length()) {
                    val item = arr.optJSONObject(j) ?: continue
                    val id = item.optString("id").trim()
                    if (id.isNotBlank()) out[id] = label
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    // Build & cache lightweight ID -> Vietnamese name dictionary (never hits web pages)
    private fun loadViNameMap(
        context: Context,
        onProgress: (done: Int, total: Int, status: String) -> Unit
    ): Map<String, String> {
        val miniCache = File(context.cacheDir, "augment_vi_names_v1.json")
        if (miniCache.exists() && miniCache.length() > 500 &&
            System.currentTimeMillis() - miniCache.lastModified() < DICT_TTL_MS
        ) {
            val obj = JSONObject(miniCache.readText())
            val map = HashMap<String, String>(obj.length())
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = obj.optString(k)
            }
            if (map.isNotEmpty()) return map
        }

        val cdragonCache = File(context.cacheDir, "cdragon_tft_vi_v2.json")
        val raw = if (cdragonCache.exists() && cdragonCache.length() > 10000 &&
            System.currentTimeMillis() - cdragonCache.lastModified() < DICT_TTL_MS
        ) {
            onProgress(0, 0, "Đang lập chỉ mục tên Lõi tiếng Việt...")
            cdragonCache.readText()
        } else {
            onProgress(0, 0, "Đang tải từ điển tên Lõi tiếng Việt (chỉ 1 lần)...")
            val conn = (URL(CDRAGON_VI).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 60000
                setRequestProperty("User-Agent", "MetaTFT-Coach")
            }
            val text = conn.inputStream.bufferedReader().readText()
            if (text.length > 10000) cdragonCache.writeText(text)
            text
        }

        val root = JSONObject(raw)
        val itemsArr = root.optJSONArray("items") ?: throw IllegalStateException("Thiếu dữ liệu items")
        val map = HashMap<String, String>(itemsArr.length())
        val miniJson = JSONObject()
        for (i in 0 until itemsArr.length()) {
            val obj = itemsArr.optJSONObject(i) ?: continue
            val api = obj.optString("apiName")
            val name = obj.optString("name")
            if (api.isNotBlank() && name.isNotBlank()) {
                map[api] = name
                miniJson.put(api, name)
            }
        }
        if (map.isNotEmpty()) {
            miniCache.writeText(miniJson.toString())
        }
        return map
    }

    private fun loadBlocking(
        context: Context,
        onProgress: (done: Int, total: Int, status: String) -> Unit
    ) {
        onProgress(0, 0, "Đang tải bảng hạng Lõi từ MetaTFT API...")
        val apiTiers = fetchMetaTftTiers(context)
        if (apiTiers.isEmpty()) {
            throw IllegalStateException("Không lấy được dữ liệu từ API MetaTFT")
        }
        val itemMap = loadViNameMap(context, onProgress)

        val list = ArrayList<AugmentEntry>(apiTiers.size)
        val seen = HashSet<String>()
        for ((api, tier) in apiTiers) {
            if (!seen.add(api)) continue
            val name = itemMap[api] ?: continue
            val nn = normText(name)
            if (nn.length < 3) continue
            list.add(
                AugmentEntry(
                    apiName = api,
                    name = name,
                    normName = nn,
                    words = splitNormWords(name),
                    tier = tier
                )
            )
        }

        if (list.isEmpty()) throw IllegalStateException("Không ghép được tên Lõi với API MetaTFT")
        entries = list
    }

    fun matchByText(ocrRaw: String): Pair<AugmentEntry, Float>? {
        val list = entries
        if (list.isEmpty()) return null
        val q = normText(ocrRaw)
        if (q.length < 3) return null
        val qWords = splitNormWords(ocrRaw)

        // 1. Exact accent-stripped match
        for (e in list) {
            if (e.normName == q) return Pair(e, 1.0f)
        }

        // 2. Hybrid substring + Levenshtein + per-word similarity
        var best: AugmentEntry? = null
        var bestScore = 0f
        for (e in list) {
            val s = when {
                q.contains(e.normName) && e.normName.length >= 6 -> 0.94f
                e.normName.contains(q) && q.length >= 6 -> 0.88f
                else -> {
                    val lev = similarity(q, e.normName)
                    val tok = tokenScore(qWords, e.words)
                    maxOf(lev, tok * 0.95f)
                }
            }
            if (s > bestScore) {
                bestScore = s
                best = e
            }
        }
        return if (best != null && bestScore >= 0.72f) Pair(best, bestScore) else null
    }

    private fun tokenScore(qWords: List<String>, targetWords: List<String>): Float {
        if (qWords.isEmpty() || targetWords.isEmpty()) return 0f
        var matched = 0f
        for (tw in targetWords) {
            var bestW = 0f
            for (qw in qWords) {
                val sim = if (qw == tw) 1f else similarity(qw, tw)
                if (sim > bestW) bestW = sim
            }
            if (bestW >= 0.75f) matched += bestW
        }
        val recall = matched / targetWords.size.toFloat()
        val precision = matched / qWords.size.toFloat()
        return if (recall + precision == 0f) 0f else (2f * recall * precision) / (recall + precision)
    }

    private fun similarity(a: String, b: String): Float {
        val maxLen = maxOf(a.length, b.length)
        if (maxLen == 0) return 0f
        val dist = levenshtein(a, b)
        return 1f - dist.toFloat() / maxLen.toFloat()
    }

    private fun levenshtein(a: String, b: String): Int {
        val m = a.length
        val n = b.length
        val prev = IntArray(n + 1) { it }
        val curr = IntArray(n + 1)
        for (i in 1..m) {
            curr[0] = i
            for (j in 1..n) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            System.arraycopy(curr, 0, prev, 0, n + 1)
        }
        return prev[n]
    }

    private fun stripAccents(s: String): String {
        return Normalizer.normalize(s, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace('đ', 'd')
            .replace('Đ', 'D')
            .lowercase(Locale.US)
    }

    private fun splitNormWords(s: String): List<String> {
        return stripAccents(s)
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
    }

    fun normText(s: String): String {
        return stripAccents(s).replace(Regex("[^a-z0-9]"), "")
    }
}
