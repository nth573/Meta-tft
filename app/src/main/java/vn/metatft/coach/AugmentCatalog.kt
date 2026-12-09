package vn.metatft.coach

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.min

data class AugmentAlias(
    val normName: String,
    val words: List<String>
)

data class AugmentEntry(
    val apiName: String,
    val name: String,
    val aliases: List<AugmentAlias>,
    val tier: String
)

object AugmentCatalog {
    private const val METATFT_TIERS_API = "https://api-hc.metatft.com/tft-stat-api/augments_tiers"
    private const val CDRAGON_LATEST_VI = "https://raw.communitydragon.org/latest/cdragon/tft/vi_vn.json"
    private const val CDRAGON_PBE_VI = "https://raw.communitydragon.org/pbe/cdragon/tft/vi_vn.json"
    private const val CDRAGON_LATEST_EN = "https://raw.communitydragon.org/latest/cdragon/tft/en_us.json"
    private const val DICT_TTL_MS = 7 * 24 * 60 * 60 * 1000L
    private const val REFRESH_COOLDOWN_MS = 6 * 60 * 60 * 1000L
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

    private fun httpGetText(url: String, timeoutReadMs: Int = 45000): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = timeoutReadMs
            setRequestProperty("User-Agent", "MetaTFT-Coach")
            setRequestProperty("Accept", "application/json")
        }
        return if (conn.responseCode in 200..299) {
            conn.inputStream.bufferedReader().readText()
        } else {
            ""
        }
    }

    private fun fetchMetaTftTiers(context: Context): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val cacheFile = File(context.cacheDir, "metatft_augments_tiers.json")
        val raw = try {
            val text = httpGetText(METATFT_TIERS_API, timeoutReadMs = 15000)
            if (text.contains("tierList")) {
                cacheFile.writeText(text)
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

    private fun parseCdragonNamesInto(rawJson: String, target: MutableMap<String, String>, overwrite: Boolean) {
        if (rawJson.isBlank()) return
        try {
            val root = JSONObject(rawJson)
            fun scanArray(arr: JSONArray?) {
                if (arr == null) return
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val api = obj.optString("apiName").trim()
                    val name = obj.optString("name").trim()
                    if (api.isNotBlank() && name.isNotBlank()) {
                        if (overwrite || !target.containsKey(api)) {
                            target[api] = name
                        }
                    }
                }
            }
            scanArray(root.optJSONArray("items"))
            val setData = root.optJSONArray("setData")
            if (setData != null) {
                for (i in 0 until setData.length()) {
                    val s = setData.optJSONObject(i) ?: continue
                    scanArray(s.optJSONArray("augments"))
                    scanArray(s.optJSONArray("items"))
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun readMapFromFile(file: File): MutableMap<String, String> {
        val map = HashMap<String, String>()
        if (!file.exists() || file.length() < 10) return map
        try {
            val obj = JSONObject(file.readText())
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k)
                if (v.isNotBlank()) map[k] = v
            }
        } catch (_: Exception) {
        }
        return map
    }

    private fun writeMapToFile(file: File, map: Map<String, String>) {
        try {
            val obj = JSONObject()
            for ((k, v) in map) obj.put(k, v)
            file.writeText(obj.toString())
        } catch (_: Exception) {
        }
    }

    private fun loadDictionaries(
        context: Context,
        requiredIds: Set<String>,
        onProgress: (done: Int, total: Int, status: String) -> Unit
    ): Pair<Map<String, String>, Map<String, String>> {
        val viCache = File(context.cacheDir, "augment_vi_names_v2.json")
        val enCache = File(context.cacheDir, "augment_en_names_v2.json")
        val stampFile = File(context.cacheDir, "augment_dict_refresh.txt")

        val viMap = readMapFromFile(viCache)
        val enMap = readMapFromFile(enCache)

        val missingInVi = requiredIds.count { !viMap.containsKey(it) }
        val cacheExpired = !viCache.exists() || (System.currentTimeMillis() - viCache.lastModified() >= DICT_TTL_MS)
        val canRefreshMissing = !stampFile.exists() || (System.currentTimeMillis() - stampFile.lastModified() >= REFRESH_COOLDOWN_MS)

        if (viMap.isEmpty() || cacheExpired || (missingInVi > 0 && canRefreshMissing)) {
            onProgress(0, 0, "Đang tải từ điển tên Lõi tiếng Việt mới nhất...")
            try {
                val latestVi = httpGetText(CDRAGON_LATEST_VI, timeoutReadMs = 60000)
                parseCdragonNamesInto(latestVi, viMap, overwrite = true)
            } catch (_: Exception) {
            }

            // If MetaTFT API contains brand-new patch augments not yet in latest, check PBE Vietnamese data
            val stillMissingAfterLatest = requiredIds.count { !viMap.containsKey(it) }
            if (stillMissingAfterLatest > 0) {
                onProgress(0, 0, "Đang bổ sung tên Lõi bản mới (PBE)...")
                try {
                    val pbeVi = httpGetText(CDRAGON_PBE_VI, timeoutReadMs = 60000)
                    parseCdragonNamesInto(pbeVi, viMap, overwrite = false)
                } catch (_: Exception) {
                }
            }

            // Also load English names as secondary alias (helps with mixed/untranslated names like "Arcane Viktor-y")
            if (enMap.isEmpty() || cacheExpired || missingInVi > 0) {
                onProgress(0, 0, "Đang đồng bộ tên Lõi song ngữ...")
                try {
                    val latestEn = httpGetText(CDRAGON_LATEST_EN, timeoutReadMs = 60000)
                    parseCdragonNamesInto(latestEn, enMap, overwrite = true)
                } catch (_: Exception) {
                }
            }

            if (viMap.isNotEmpty()) writeMapToFile(viCache, viMap)
            if (enMap.isNotEmpty()) writeMapToFile(enCache, enMap)
            try { stampFile.writeText(System.currentTimeMillis().toString()) } catch (_: Exception) {}
        }

        return Pair(viMap, enMap)
    }

    private fun fallbackNameFromApiId(apiId: String): String {
        val raw = apiId
            .replace(Regex("^DA_([A-Za-z0-9]+\\d+_)?"), "")
            .replace(Regex("^TFT\\d*_Augment_"), "")
            .replace("PlusPlus", " ++")
            .replace("Plus", " +")
            .replace("_", " ")
            .replace(Regex("([a-z])([A-Z])"), "$1 $2")
            .trim()
        return if (raw.isNotBlank()) raw else apiId
    }

    private fun loadBlocking(
        context: Context,
        onProgress: (done: Int, total: Int, status: String) -> Unit
    ) {
        onProgress(0, 0, "Đang tải full danh sách Lõi từ MetaTFT API...")
        val apiTiers = fetchMetaTftTiers(context)
        if (apiTiers.isEmpty()) {
            throw IllegalStateException("Không lấy được dữ liệu từ API MetaTFT")
        }
        val (viMap, enMap) = loadDictionaries(context, apiTiers.keys, onProgress)

        val list = ArrayList<AugmentEntry>(apiTiers.size)
        val seen = HashSet<String>()
        for ((api, tier) in apiTiers) {
            if (!seen.add(api)) continue
            val viName = viMap[api]?.trim().orEmpty()
            val enName = enMap[api]?.trim().orEmpty()
            val idFallback = fallbackNameFromApiId(api)
            val displayName = when {
                viName.isNotBlank() -> viName
                enName.isNotBlank() -> enName
                else -> idFallback
            }

            val aliasSet = LinkedHashSet<String>()
            if (viName.isNotBlank()) aliasSet.add(viName)
            if (enName.isNotBlank()) aliasSet.add(enName)
            aliasSet.add(idFallback)

            val aliases = aliasSet.mapNotNull { rawAlias ->
                val nn = normText(rawAlias)
                if (nn.length < 3) null else AugmentAlias(nn, splitNormWords(rawAlias))
            }
            if (aliases.isEmpty()) continue

            list.add(
                AugmentEntry(
                    apiName = api,
                    name = displayName,
                    aliases = aliases,
                    tier = tier
                )
            )
        }

        if (list.isEmpty()) throw IllegalStateException("Không tải được danh sách Lõi từ API MetaTFT")
        entries = list
    }

    fun matchByText(ocrRaw: String): Pair<AugmentEntry, Float>? {
        val list = entries
        if (list.isEmpty()) return null
        val q = normText(ocrRaw)
        if (q.length < 3) return null
        val qWords = splitNormWords(ocrRaw)

        // 1. Exact accent-stripped match across all aliases
        for (e in list) {
            for (al in e.aliases) {
                if (al.normName == q) return Pair(e, 1.0f)
            }
        }

        // 2. Hybrid substring + Levenshtein + per-word similarity across all aliases
        var best: AugmentEntry? = null
        var bestScore = 0f
        for (e in list) {
            for (al in e.aliases) {
                val s = when {
                    q.contains(al.normName) && al.normName.length >= 6 -> 0.94f
                    al.normName.contains(q) && q.length >= 6 -> 0.88f
                    else -> {
                        val lev = similarity(q, al.normName)
                        val tok = tokenScore(qWords, al.words)
                        maxOf(lev, tok * 0.95f)
                    }
                }
                if (s > bestScore) {
                    bestScore = s
                    best = e
                }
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
            if (bestW >= 0.72f) matched += bestW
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
