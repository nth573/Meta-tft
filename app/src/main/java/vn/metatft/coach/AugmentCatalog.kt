package vn.metatft.coach

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt

data class AugmentTemplate(
    val apiName: String,
    val name: String,
    val tier: String,
    val avgPlace: Double,
    val gray8: FloatArray,
    val gray16: FloatArray,
    val rgb16: FloatArray
)

object AugmentCatalog {
    private const val METATFT_TIERS_API = "https://api-hc.metatft.com/tft-stat-api/augments_tiers"
    private const val CDRAGON_VI = "https://raw.communitydragon.org/latest/cdragon/tft/vi_vn.json"
    private const val TTL_MS = 6 * 60 * 60 * 1000L
    private val loaderPool = Executors.newSingleThreadExecutor()
    private val iconPool = Executors.newFixedThreadPool(8)

    @Volatile
    var templates: List<AugmentTemplate> = emptyList()
        private set

    private val apiTiers = ConcurrentHashMap<String, String>()
    private val liveTiers = ConcurrentHashMap<String, Pair<String, Double>>()

    fun updateLiveTiers(entries: List<Triple<String, String, Double>>) {
        for ((name, tier, avg) in entries) {
            liveTiers[norm(name)] = Pair(tier.uppercase(Locale.US), avg)
        }
        if (templates.isNotEmpty()) {
            templates = templates.map { t ->
                val apiTier = apiTiers[t.apiName]
                val live = liveTiers[norm(t.name)]
                val resolved = apiTier ?: live?.first ?: t.tier
                t.copy(tier = resolved, avgPlace = live?.second ?: t.avgPlace)
            }
        }
    }

    fun ensureLoaded(
        context: Context,
        onProgress: (done: Int, total: Int, status: String) -> Unit = { _, _, _ -> },
        onReady: (count: Int, error: String?) -> Unit
    ) {
        if (templates.isNotEmpty()) {
            onReady(templates.size, null)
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
            onReady(templates.size, err)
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
                    if (id.isNotBlank()) {
                        out[id] = label
                    }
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
            onProgress(0, 0, "Đang đọc dữ liệu icon Lõi từ bộ nhớ đệm...")
            cacheFile.readText()
        } else {
            onProgress(0, 0, "Đang tải dữ liệu icon Lõi từ CommunityDragon...")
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
        val itemMap = HashMap<String, JSONObject>(itemsArr.length())
        for (i in 0 until itemsArr.length()) {
            val obj = itemsArr.optJSONObject(i) ?: continue
            val api = obj.optString("apiName")
            if (api.isNotBlank()) itemMap[api] = obj
        }

        val candidates = ArrayList<Triple<String, String, String>>()
        val seen = HashSet<String>()
        fun addCandidate(api: String, obj: JSONObject) {
            if (!seen.add(api)) return
            val name = obj.optString("name")
            val iconPath = obj.optString("icon")
            if (name.isBlank() || iconPath.isBlank()) return
            val iconUrl = "https://raw.communitydragon.org/latest/game/" +
                iconPath.lowercase(Locale.US).replace(".tex", ".png").replace(".dds", ".png").trimStart('/')
            candidates.add(Triple(api, name, iconUrl))
        }

        // 1. Primary source: exact augment IDs from MetaTFT augments_tiers API
        for (api in fetchedTiers.keys) {
            itemMap[api]?.let { addCandidate(api, it) }
        }

        // 2. Supplement with latest setData augments (in case API omits brand-new augments)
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
                        if (api.isNotBlank()) itemMap[api]?.let { addCandidate(api, it) }
                    }
                }
            }
        }

        if (candidates.isEmpty()) {
            throw IllegalStateException("Không tìm thấy danh sách Lõi")
        }

        val iconDir = File(context.cacheDir, "aug_icons_v4").apply { mkdirs() }
        val sorted = candidates.take(450)
        val total = sorted.size
        val completed = AtomicInteger(0)
        onProgress(0, total, "Đang tải ảnh Lõi: 0 / $total...")

        val futures = ArrayList<Future<AugmentTemplate?>>(total)
        for ((api, name, iconUrl) in sorted) {
            futures.add(iconPool.submit<AugmentTemplate?> {
                val bmp = loadIcon(File(iconDir, "${api.hashCode()}.png"), iconUrl)
                val doneCount = completed.incrementAndGet()
                if (doneCount % 25 == 0 || doneCount == total) {
                    onProgress(doneCount, total, "Đang tải ảnh Lõi: $doneCount / $total...")
                }
                if (bmp == null) return@submit null
                val (g8, g16, rgb16) = extractFeatures(bmp, isTemplate = true)
                bmp.recycle()
                val live = liveTiers[norm(name)]
                val resolvedTier = apiTiers[api] ?: live?.first ?: "?"
                AugmentTemplate(
                    apiName = api,
                    name = name,
                    tier = resolvedTier,
                    avgPlace = live?.second ?: 4.30,
                    gray8 = g8,
                    gray16 = g16,
                    rgb16 = rgb16
                )
            })
        }

        val list = ArrayList<AugmentTemplate>(futures.size)
        for (f in futures) {
            try {
                f.get()?.let { list.add(it) }
            } catch (_: Exception) {
            }
        }
        if (list.isNotEmpty()) templates = list
    }

    private fun loadIcon(file: File, url: String): Bitmap? {
        if (file.exists() && file.length() > 0) {
            BitmapFactory.decodeFile(file.absolutePath)?.let { return it }
        }
        return try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
            }
            if (conn.responseCode in 200..299) {
                val bytes = conn.inputStream.readBytes()
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bmp != null) file.writeBytes(bytes)
                bmp
            } else null
        } catch (_: Exception) {
            null
        }
    }

    private fun zncc(arr: FloatArray): FloatArray {
        var mean = 0f
        for (v in arr) mean += v
        mean /= arr.size
        var sumSq = 0f
        for (i in arr.indices) {
            arr[i] -= mean
            sumSq += arr[i] * arr[i]
        }
        val norm = sqrt(sumSq).coerceAtLeast(1e-5f)
        for (i in arr.indices) arr[i] /= norm
        return arr
    }

    // Templates crop inner 78% (removing PNG transparent margin) on dark TFT bg; screen patches use full box
    fun extractFeatures(bmp: Bitmap, isTemplate: Boolean): Triple<FloatArray, FloatArray, FloatArray> {
        val w = bmp.width
        val h = bmp.height
        val cropRatio = if (isTemplate) 0.78f else 0.88f
        val cropW = (w * cropRatio).toInt().coerceAtLeast(8)
        val cropH = (h * cropRatio).toInt().coerceAtLeast(8)
        val x0 = ((w - cropW) / 2).coerceAtLeast(0)
        val y0 = ((h - cropH) / 2).coerceAtLeast(0)
        val cropped = Bitmap.createBitmap(bmp, x0, y0, cropW, cropH)

        val prepared = if (isTemplate) {
            Bitmap.createBitmap(cropW, cropH, Bitmap.Config.ARGB_8888).also { bg ->
                val c = Canvas(bg)
                c.drawColor(Color.rgb(18, 14, 40))
                c.drawBitmap(cropped, 0f, 0f, null)
            }
        } else {
            cropped
        }

        val s8 = Bitmap.createScaledBitmap(prepared, 8, 8, true)
        val s16 = Bitmap.createScaledBitmap(prepared, 16, 16, true)
        if (prepared !== cropped) prepared.recycle()
        cropped.recycle()

        val p8 = IntArray(64)
        s8.getPixels(p8, 0, 8, 0, 0, 8, 8)
        s8.recycle()
        val g8 = FloatArray(64)
        for (i in 0 until 64) {
            val p = p8[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            g8[i] = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
        }

        val p16 = IntArray(256)
        s16.getPixels(p16, 0, 16, 0, 0, 16, 16)
        s16.recycle()
        val g16 = FloatArray(256)
        val rgb16 = FloatArray(768)
        for (i in 0 until 256) {
            val p = p16[i]
            val r = ((p shr 16) and 0xFF) / 255f
            val g = ((p shr 8) and 0xFF) / 255f
            val b = (p and 0xFF) / 255f
            g16[i] = 0.299f * r + 0.587f * g + 0.114f * b
            rgb16[i * 3] = r
            rgb16[i * 3 + 1] = g
            rgb16[i * 3 + 2] = b
        }

        return Triple(zncc(g8), zncc(g16), zncc(rgb16))
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in a.indices) s += a[i] * b[i]
        return s
    }

    fun matchRegionBest(full: Bitmap, cx: Int, cy: Int, baseBox: Int): Pair<AugmentTemplate, Float>? {
        val list = templates
        if (list.isEmpty()) return null
        val step = (baseBox * 0.10f).toInt().coerceAtLeast(3)
        val offsets = arrayOf(
            0 to 0,
            -step to 0,
            step to 0,
            0 to -step,
            0 to step
        )
        val scales = floatArrayOf(0.74f, 0.86f, 0.98f, 1.12f)

        var bestTemplate: AugmentTemplate? = null
        var bestScore = -1f

        for (scale in scales) {
            val box = (baseBox * scale).toInt().coerceAtLeast(24)
            if (box >= full.width || box >= full.height) continue
            for ((dx, dy) in offsets) {
                val left = (cx + dx - box / 2).coerceIn(0, full.width - box)
                val top = (cy + dy - box / 2).coerceIn(0, full.height - box)
                val crop = Bitmap.createBitmap(full, left, top, box, box)
                val (g8, g16, rgb16) = extractFeatures(crop, isTemplate = false)
                crop.recycle()

                val topIdx = IntArray(12) { -1 }
                val topVal = FloatArray(12) { -2f }
                for (idx in list.indices) {
                    val s = dot(g8, list[idx].gray8)
                    if (s > topVal[11]) {
                        var pos = 11
                        while (pos > 0 && s > topVal[pos - 1]) {
                            topVal[pos] = topVal[pos - 1]
                            topIdx[pos] = topIdx[pos - 1]
                            pos--
                        }
                        topVal[pos] = s
                        topIdx[pos] = idx
                    }
                }

                for (k in 0 until 12) {
                    val idx = topIdx[k]
                    if (idx < 0) break
                    val t = list[idx]
                    val fineScore = 0.75f * dot(g16, t.gray16) + 0.25f * dot(rgb16, t.rgb16)
                    if (fineScore > bestScore) {
                        bestScore = fineScore
                        bestTemplate = t
                    }
                }
            }
        }
        return if (bestTemplate != null) Pair(bestTemplate, bestScore) else null
    }

    private fun norm(s: String): String =
        s.lowercase(Locale.US).replace(Regex("[^a-z0-9\\p{L}]"), "")
}
