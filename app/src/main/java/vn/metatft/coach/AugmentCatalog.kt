package vn.metatft.coach

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.min

data class AugmentAlias(
    val normName: String,
    val words: List<String>
)

data class AugmentEntry(
    val apiName: String,
    val name: String,
    val aliases: List<AugmentAlias>,
    val tier: String,
    val iconUrl: String? = null,
    @Volatile var iconHash: Long? = null
)

object AugmentCatalog {
    private const val METATFT_TIERS_API = "https://api-hc.metatft.com/tft-stat-api/augments_tiers"
    private const val CDRAGON_LATEST_VI = "https://raw.communitydragon.org/latest/cdragon/tft/vi_vn.json"
    private const val CDRAGON_PBE_VI = "https://raw.communitydragon.org/pbe/cdragon/tft/vi_vn.json"
    private const val CDRAGON_LATEST_EN = "https://raw.communitydragon.org/latest/cdragon/tft/en_us.json"
    private const val DICT_TTL_MS = 7 * 24 * 60 * 60 * 1000L
    private const val REFRESH_COOLDOWN_MS = 6 * 60 * 60 * 1000L
    private val loaderPool = Executors.newSingleThreadExecutor()
    private val iconWarmRunning = AtomicBoolean(false)

    private val ocrCacheLock = Any()
    private val ocrCache = object : LinkedHashMap<String, Pair<AugmentEntry, Float>?>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<AugmentEntry, Float>?>?): Boolean {
            return size > 300
        }
    }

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
            if (entries.isNotEmpty()) {
                warmIconHashesAsync(appCtx)
            }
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

    private fun toCdragonIconUrl(rawPath: String, branch: String): String? {
        if (rawPath.isBlank()) return null
        val clean = rawPath.trim()
            .replace('\\', '/')
            .lowercase(Locale.US)
            .replace(Regex("\\.(tex|dds)$"), ".png")
            .trimStart('/')
        return if (clean.startsWith("http")) clean else "https://raw.communitydragon.org/$branch/game/$clean"
    }

    private fun parseCdragonInto(
        rawJson: String,
        branch: String,
        nameTarget: MutableMap<String, String>,
        iconTarget: MutableMap<String, String>?,
        overwrite: Boolean
    ) {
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
                        if (overwrite || !nameTarget.containsKey(api)) {
                            nameTarget[api] = name
                        }
                    }
                    if (iconTarget != null && api.isNotBlank()) {
                        val iconUrl = toCdragonIconUrl(obj.optString("icon"), branch)
                        if (iconUrl != null && (overwrite || !iconTarget.containsKey(api))) {
                            iconTarget[api] = iconUrl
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
    ): Triple<Map<String, String>, Map<String, String>, Map<String, String>> {
        val viCache = File(context.cacheDir, "augment_vi_names_v2.json")
        val enCache = File(context.cacheDir, "augment_en_names_v2.json")
        val iconUrlCache = File(context.cacheDir, "augment_icon_urls_v1.json")
        val stampFile = File(context.cacheDir, "augment_dict_refresh.txt")

        val viMap = readMapFromFile(viCache)
        val enMap = readMapFromFile(enCache)
        val iconUrlMap = readMapFromFile(iconUrlCache)

        val missingInVi = requiredIds.count { !viMap.containsKey(it) }
        val missingIcons = requiredIds.count { !iconUrlMap.containsKey(it) }
        val cacheExpired = !viCache.exists() || (System.currentTimeMillis() - viCache.lastModified() >= DICT_TTL_MS)
        val canRefreshMissing = !stampFile.exists() || (System.currentTimeMillis() - stampFile.lastModified() >= REFRESH_COOLDOWN_MS)

        if (viMap.isEmpty() || iconUrlMap.isEmpty() || cacheExpired || ((missingInVi > 0 || missingIcons > 0) && canRefreshMissing)) {
            onProgress(0, 0, "Đang tải từ điển tên & icon Lõi mới nhất...")
            try {
                val latestVi = httpGetText(CDRAGON_LATEST_VI, timeoutReadMs = 60000)
                parseCdragonInto(latestVi, "latest", viMap, iconUrlMap, overwrite = true)
            } catch (_: Exception) {
            }

            val stillMissingAfterLatest = requiredIds.count { !viMap.containsKey(it) || !iconUrlMap.containsKey(it) }
            if (stillMissingAfterLatest > 0) {
                onProgress(0, 0, "Đang bổ sung Lõi bản mới (PBE)...")
                try {
                    val pbeVi = httpGetText(CDRAGON_PBE_VI, timeoutReadMs = 60000)
                    parseCdragonInto(pbeVi, "pbe", viMap, iconUrlMap, overwrite = false)
                } catch (_: Exception) {
                }
            }

            if (enMap.isEmpty() || cacheExpired || missingInVi > 0) {
                onProgress(0, 0, "Đang đồng bộ tên Lõi song ngữ...")
                try {
                    val latestEn = httpGetText(CDRAGON_LATEST_EN, timeoutReadMs = 60000)
                    parseCdragonInto(latestEn, "latest", enMap, null, overwrite = true)
                } catch (_: Exception) {
                }
            }

            if (viMap.isNotEmpty()) writeMapToFile(viCache, viMap)
            if (enMap.isNotEmpty()) writeMapToFile(enCache, enMap)
            if (iconUrlMap.isNotEmpty()) writeMapToFile(iconUrlCache, iconUrlMap)
            try { stampFile.writeText(System.currentTimeMillis().toString()) } catch (_: Exception) {}
        }

        return Triple(viMap, enMap, iconUrlMap)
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
        val (viMap, enMap, iconUrlMap) = loadDictionaries(context, apiTiers.keys, onProgress)
        val cachedHashes = readMapFromFile(File(context.cacheDir, "augment_icon_hashes_v1.json"))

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

            val hashLong = cachedHashes[api]?.let { hex ->
                try { java.lang.Long.parseUnsignedLong(hex, 16) } catch (_: Exception) { null }
            }

            list.add(
                AugmentEntry(
                    apiName = api,
                    name = displayName,
                    aliases = aliases,
                    tier = tier,
                    iconUrl = iconUrlMap[api],
                    iconHash = hashLong
                )
            )
        }

        if (list.isEmpty()) throw IllegalStateException("Không tải được danh sách Lõi từ API MetaTFT")
        synchronized(ocrCacheLock) { ocrCache.clear() }
        entries = list
    }

    private fun warmIconHashesAsync(context: Context) {
        if (!iconWarmRunning.compareAndSet(false, true)) return
        val list = entries
        val missing = list.filter { it.iconHash == null && !it.iconUrl.isNullOrBlank() }
        if (missing.isEmpty()) {
            iconWarmRunning.set(false)
            return
        }

        Thread {
            val pool = Executors.newFixedThreadPool(6)
            val hashCacheFile = File(context.cacheDir, "augment_icon_hashes_v1.json")
            val hashMap = readMapFromFile(hashCacheFile)
            val lock = Any()
            val futures = missing.map { entry ->
                pool.submit {
                    try {
                        val url = entry.iconUrl ?: return@submit
                        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 8000
                            readTimeout = 10000
                            setRequestProperty("User-Agent", "MetaTFT-Coach")
                        }
                        if (conn.responseCode in 200..299) {
                            conn.inputStream.use { stream ->
                                val bmp = BitmapFactory.decodeStream(stream)
                                if (bmp != null) {
                                    val h = computeDHash64(bmp)
                                    bmp.recycle()
                                    entry.iconHash = h
                                    synchronized(lock) {
                                        hashMap[entry.apiName] = java.lang.Long.toUnsignedString(h, 16)
                                    }
                                }
                            }
                        }
                    } catch (_: Exception) {
                    }
                }
            }
            for (f in futures) {
                try { f.get() } catch (_: Exception) {}
            }
            pool.shutdown()
            synchronized(lock) {
                if (hashMap.isNotEmpty()) writeMapToFile(hashCacheFile, hashMap)
            }
            iconWarmRunning.set(false)
        }.start()
    }

    fun computeDHash64(src: Bitmap): Long {
        val w = src.width
        val h = src.height
        val side = (min(w, h) * 0.72f).toInt().coerceAtLeast(16)
        val left = ((w - side) / 2).coerceIn(0, (w - side).coerceAtLeast(0))
        val top = ((h - side) / 2).coerceIn(0, (h - side).coerceAtLeast(0))
        val inner = Bitmap.createBitmap(src, left, top, side.coerceAtMost(w), side.coerceAtMost(h))
        val tiny = Bitmap.createScaledBitmap(inner, 9, 8, true)
        if (inner !== src) inner.recycle()

        var hash = 0L
        var bit = 0
        for (y in 0 until 8) {
            for (x in 0 until 8) {
                val p1 = tiny.getPixel(x, y)
                val p2 = tiny.getPixel(x + 1, y)
                val l1 = 0.299f * ((p1 shr 16) and 0xFF) + 0.587f * ((p1 shr 8) and 0xFF) + 0.114f * (p1 and 0xFF)
                val l2 = 0.299f * ((p2 shr 16) and 0xFF) + 0.587f * ((p2 shr 8) and 0xFF) + 0.114f * (p2 and 0xFF)
                if (l1 > l2) {
                    hash = hash or (1L shl bit)
                }
                bit++
            }
        }
        tiny.recycle()
        return hash
    }

    fun matchByIconHash(iconCrop: Bitmap): Pair<AugmentEntry, Float>? {
        val list = entries
        if (list.isEmpty()) return null
        val qHash = computeDHash64(iconCrop)
        var best: AugmentEntry? = null
        var bestDist = 65
        for (e in list) {
            val eh = e.iconHash ?: continue
            val dist = java.lang.Long.bitCount(qHash xor eh)
            if (dist < bestDist) {
                bestDist = dist
                best = e
            }
        }
        return if (best != null && bestDist <= 12) {
            val score = (1f - bestDist / 64f).coerceIn(0.75f, 0.99f)
            Pair(best, score)
        } else {
            null
        }
    }

    fun matchByText(ocrRaw: String): Pair<AugmentEntry, Float>? {
        val list = entries
        if (list.isEmpty()) return null
        val q = normText(ocrRaw)
        if (q.length < 3 || q.length > 64) return null

        synchronized(ocrCacheLock) {
            if (ocrCache.containsKey(q)) return ocrCache[q]
        }

        for (e in list) {
            for (al in e.aliases) {
                if (al.normName == q) {
                    val hit = Pair(e, 1.0f)
                    synchronized(ocrCacheLock) { ocrCache[q] = hit }
                    return hit
                }
            }
        }

        val qWords = splitNormWords(ocrRaw)
        val qLen = q.length
        var best: AugmentEntry? = null
        var bestScore = 0f

        for (e in list) {
            for (al in e.aliases) {
                val tLen = al.normName.length
                val s = when {
                    q.contains(al.normName) && tLen >= 6 -> 0.94f
                    al.normName.contains(q) && qLen >= 6 -> 0.88f
                    abs(qLen - tLen) > maxOf(4, maxOf(qLen, tLen) / 2) -> 0f
                    else -> {
                        val lev = similarity(q, al.normName)
                        val tok = if (qWords.size > 1 && al.words.size > 1) tokenScore(qWords, al.words) else 0f
                        maxOf(lev, tok * 0.95f)
                    }
                }
                if (s > bestScore) {
                    bestScore = s
                    best = e
                }
            }
        }

        val result = if (best != null && bestScore >= 0.72f) Pair(best, bestScore) else null
        synchronized(ocrCacheLock) { ocrCache[q] = result }
        return result
    }

    private fun tokenScore(qWords: List<String>, targetWords: List<String>): Float {
        if (qWords.isEmpty() || targetWords.isEmpty()) return 0f
        var matched = 0f
        for (tw in targetWords) {
            var bestW = 0f
            for (qw in qWords) {
                val sim = if (qw == tw) 1f else if (abs(qw.length - tw.length) > 3) 0f else similarity(qw, tw)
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
