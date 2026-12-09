package vn.metatft.coach

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.min

data class AugmentEntry(
    val apiName: String,
    val name: String,
    val normName: String,
    val tier: String,
    val avgPlace: Double
)

object AugmentCatalog {
    private const val METATFT_TIERS_API = "https://api-hc.metatft.com/tft-stat-api/augments_tiers"
    private const val CDRAGON_VI = "https://raw.communitydragon.org/latest/cdragon/tft/vi_vn.json"
    private const val TTL_MS = 6 * 60 * 60 * 1000L
    private val loaderPool = Executors.newSingleThreadExecutor()

    @Volatile
    var entries: List<AugmentEntry> = emptyList()
        private set

    private val apiTiers = ConcurrentHashMap<String, String>()
    private val liveTiers = ConcurrentHashMap<String, Pair<String, Double>>()

    fun updateLiveTiers(list: List<Triple<String, String, Double>>) {
        for ((name, tier, avg) in list) {
            liveTiers[normText(name)] = Pair(tier.uppercase(Locale.US), avg)
        }
        if (entries.isNotEmpty()) {
            entries = entries.map { e ->
                val apiTier = apiTiers[e.apiName]
                val live = liveTiers[e.normName]
                e.copy(
                    tier = apiTier ?: live?.first ?: e.tier,
                    avgPlace = live?.second ?: e.avgPlace
                )
            }
        }
    }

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

    private fun loadBlocking(
        context: Context,
        onProgress: (done: Int, total: Int, status: String) -> Unit
    ) {
        onProgress(0, 0, "Đang tải bảng hạng Lõi từ MetaTFT API...")
        val fetchedTiers = fetchMetaTftTiers(context)
        apiTiers.clear()
        apiTiers.putAll(fetchedTiers)

        val cacheFile = File(context.cacheDir, "cdragon_tft_vi_v2.json")
        val raw = if (cacheFile.exists() && cacheFile.length() > 10000 &&
            System.currentTimeMillis() - cacheFile.lastModified() < TTL_MS
        ) {
            onProgress(0, 0, "Đang đọc tên Lõi tiếng Việt từ bộ nhớ đệm...")
            cacheFile.readText()
        } else {
            onProgress(0, 0, "Đang tải tên Lõi tiếng Việt từ CommunityDragon...")
            val conn = (URL(CDRAGON_VI).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 60000
                setRequestProperty("User-Agent", "MetaTFT-Coach")
            }
            val text = conn.inputStream.bufferedReader().readText()
            if (text.length > 10000) cacheFile.writeText(text)
            text
        }

        val root = JSONObject(raw)
        val itemsArr = root.optJSONArray("items") ?: throw IllegalStateException("Thiếu dữ liệu items")
        val itemMap = HashMap<String, String>(itemsArr.length())
        for (i in 0 until itemsArr.length()) {
            val obj = itemsArr.optJSONObject(i) ?: continue
            val api = obj.optString("apiName")
            val name = obj.optString("name")
            if (api.isNotBlank() && name.isNotBlank()) {
                itemMap[api] = name
            }
        }

        val list = ArrayList<AugmentEntry>()
        val seen = HashSet<String>()
        fun addEntry(api: String, name: String) {
            if (!seen.add(api)) return
            val nn = normText(name)
            if (nn.length < 3) return
            val live = liveTiers[nn]
            val resolvedTier = apiTiers[api] ?: live?.first ?: "?"
            list.add(
                AugmentEntry(
                    apiName = api,
                    name = name,
                    normName = nn,
                    tier = resolvedTier,
                    avgPlace = live?.second ?: 4.30
                )
            )
        }

        // 1. All augments from MetaTFT augments_tiers API
        for (api in fetchedTiers.keys) {
            itemMap[api]?.let { addEntry(api, it) }
        }

        // 2. Supplement with latest setData augments
        val setData = root.optJSONArray("setData")
        if (setData != null) {
            var maxNum = -1
            for (i in 0 until setData.length()) {
                val s = setData.optJSONObject(i) ?: continue
                val augs = s.optJSONArray("augments")
                if (augs != null && augs.length() > 0) {
                    val num = s.optInt("number", -1)
                    if (num > maxNum) maxNum = num
                }
            }
            for (i in 0 until setData.length()) {
                val s = setData.optJSONObject(i) ?: continue
                if (s.optInt("number", -1) == maxNum && maxNum > 0) {
                    val augs = s.optJSONArray("augments") ?: continue
                    for (j in 0 until augs.length()) {
                        val api = augs.optString(j)
                        if (api.isNotBlank()) itemMap[api]?.let { addEntry(api, it) }
                    }
                }
            }
        }

        if (list.isEmpty()) throw IllegalStateException("Không tìm thấy danh sách Lõi")
        entries = list
    }

    fun matchByText(ocrRaw: String): Pair<AugmentEntry, Float>? {
        val list = entries
        if (list.isEmpty()) return null
        val q = normText(ocrRaw)
        if (q.length < 3) return null

        // 1. Exact accent-stripped match
        for (e in list) {
            if (e.normName == q) return Pair(e, 1.0f)
        }

        // 2. Best fuzzy match (handles minor OCR typos or extra characters)
        var best: AugmentEntry? = null
        var bestScore = 0f
        for (e in list) {
            val s = if (q.contains(e.normName) && e.normName.length >= 6) {
                0.92f
            } else {
                similarity(q, e.normName)
            }
            if (s > bestScore) {
                bestScore = s
                best = e
            }
        }
        return if (best != null && bestScore >= 0.72f) Pair(best, bestScore) else null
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

    fun normText(s: String): String {
        val decomposed = Normalizer.normalize(s, Normalizer.Form.NFD)
        val noMarks = decomposed.replace(Regex("\\p{M}+"), "")
            .replace('đ', 'd')
            .replace('Đ', 'D')
        return noMarks.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "")
    }
}
