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
import kotlin.math.sqrt

data class AugmentTemplate(
    val apiName: String,
    val name: String,
    val tier: String,
    val avgPlace: Double,
    val features: FloatArray
)

object AugmentCatalog {
    private const val CDRAGON_VI = "https://raw.communitydragon.org/latest/cdragon/tft/vi_vn.json"
    private const val TTL_MS = 24 * 60 * 60 * 1000L
    private val loaderPool = Executors.newSingleThreadExecutor()
    private val iconPool = Executors.newFixedThreadPool(8)

    @Volatile
    var templates: List<AugmentTemplate> = emptyList()
        private set

    private val liveTiers = ConcurrentHashMap<String, Pair<String, Double>>()

    fun updateLiveTiers(entries: List<Triple<String, String, Double>>) {
        for ((name, tier, avg) in entries) {
            liveTiers[norm(name)] = Pair(tier.uppercase(Locale.US), avg)
        }
        if (templates.isNotEmpty()) {
            templates = templates.map { t ->
                val live = liveTiers[norm(t.name)]
                if (live != null) t.copy(tier = live.first, avgPlace = live.second) else t
            }
        }
    }

    fun ensureLoaded(context: Context, onReady: (Int) -> Unit) {
        if (templates.isNotEmpty()) {
            onReady(templates.size)
            return
        }
        val appCtx = context.applicationContext
        loaderPool.execute {
            try {
                loadBlocking(appCtx)
            } catch (_: Exception) {
            }
            onReady(templates.size)
        }
    }

    private fun loadBlocking(context: Context) {
        val cacheFile = File(context.cacheDir, "cdragon_augments_vi.json")
        val raw = if (cacheFile.exists() && System.currentTimeMillis() - cacheFile.lastModified() < TTL_MS) {
            cacheFile.readText()
        } else {
            val conn = (URL(CDRAGON_VI).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 30000
            }
            val text = conn.inputStream.bufferedReader().readText()
            cacheFile.writeText(text)
            text
        }

        val root = JSONObject(raw)
        val arr = root.optJSONArray("augments") ?: return
        val iconDir = File(context.cacheDir, "aug_icons_v3").apply { mkdirs() }

        val candidates = ArrayList<Triple<String, String, String>>()
        val oldSetRegex = Regex("^TFT([1-9]|1[0-5])_")
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val api = obj.optString("apiName")
            val name = obj.optString("name")
            val iconPath = obj.optString("icon")
            if (api.isBlank() || name.isBlank() || iconPath.isBlank()) continue
            if (oldSetRegex.containsMatchIn(api)) continue
            val iconUrl = "https://raw.communitydragon.org/latest/game/" +
                iconPath.lowercase(Locale.US).replace(".tex", ".png").replace(".dds", ".png").trimStart('/')
            candidates.add(Triple(api, name, iconUrl))
        }

        // Prioritize newest sets & live-tiered augments first, cap at 550
        val sorted = candidates.sortedByDescending { (api, name, _) ->
            var score = 0
            if (liveTiers.containsKey(norm(name))) score += 1000
            if (api.startsWith("TFT19_") || api.startsWith("TFT18_") || api.startsWith("DA_")) score += 500
            else if (api.startsWith("TFT17_") || api.startsWith("TFT16_")) score += 200
            else if (api.startsWith("TFT_Augment_")) score += 100
            score
        }.take(550)

        val futures = ArrayList<Future<AugmentTemplate?>>(sorted.size)
        for ((api, name, iconUrl) in sorted) {
            futures.add(iconPool.submit<AugmentTemplate?> {
                val bmp = loadIcon(File(iconDir, "${api.hashCode()}.png"), iconUrl) ?: return@submit null
                val feat = extractFeatures(bmp, compositeDarkBg = true)
                bmp.recycle()
                val live = liveTiers[norm(name)]
                AugmentTemplate(
                    apiName = api,
                    name = name,
                    tier = live?.first ?: "A",
                    avgPlace = live?.second ?: 4.30,
                    features = feat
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
                connectTimeout = 5000
                readTimeout = 5000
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

    // Crop inner 64% to avoid glowing border frame, composite on TFT dark bg if template, then ZNCC 10x10 RGB
    fun extractFeatures(bmp: Bitmap, compositeDarkBg: Boolean = false): FloatArray {
        val w = bmp.width
        val h = bmp.height
        val cropW = (w * 0.64f).toInt().coerceAtLeast(8)
        val cropH = (h * 0.64f).toInt().coerceAtLeast(8)
        val x0 = ((w - cropW) / 2).coerceAtLeast(0)
        val y0 = ((h - cropH) / 2).coerceAtLeast(0)
        val cropped = Bitmap.createBitmap(bmp, x0, y0, cropW, cropH)

        val prepared = if (compositeDarkBg) {
            Bitmap.createBitmap(cropW, cropH, Bitmap.Config.ARGB_8888).also { bg ->
                val c = Canvas(bg)
                c.drawColor(Color.rgb(18, 14, 40))
                c.drawBitmap(cropped, 0f, 0f, null)
            }
        } else {
            cropped
        }

        val scaled = Bitmap.createScaledBitmap(prepared, 10, 10, true)
        if (prepared !== cropped) prepared.recycle()
        cropped.recycle()

        val pixels = IntArray(100)
        scaled.getPixels(pixels, 0, 10, 0, 0, 10, 10)
        scaled.recycle()

        val out = FloatArray(300)
        var mean = 0f
        for (i in 0 until 100) {
            val p = pixels[i]
            val r = ((p shr 16) and 0xFF) / 255f
            val g = ((p shr 8) and 0xFF) / 255f
            val b = (p and 0xFF) / 255f
            out[i * 3] = r
            out[i * 3 + 1] = g
            out[i * 3 + 2] = b
            mean += r + g + b
        }
        mean /= 300f
        var sumSq = 0f
        for (i in out.indices) {
            out[i] -= mean
            sumSq += out[i] * out[i]
        }
        val norm = sqrt(sumSq).coerceAtLeast(1e-5f)
        for (i in out.indices) out[i] /= norm
        return out
    }

    fun match(patchBmp: Bitmap): Pair<AugmentTemplate, Float>? {
        val list = templates
        if (list.isEmpty()) return null
        val feat = extractFeatures(patchBmp, compositeDarkBg = false)
        var best: AugmentTemplate? = null
        var bestScore = -1f
        for (t in list) {
            var dot = 0f
            val tf = t.features
            for (i in feat.indices) dot += feat[i] * tf[i]
            if (dot > bestScore) {
                bestScore = dot
                best = t
            }
        }
        return if (best != null) Pair(best, bestScore) else null
    }

    // Multi-offset & multi-scale search around (cx, cy) for robustness across cutouts/resolutions
    fun matchRegion(full: Bitmap, cx: Int, cy: Int, baseBox: Int): Pair<AugmentTemplate, Float>? {
        if (templates.isEmpty()) return null
        val step = (baseBox * 0.12f).toInt().coerceAtLeast(4)
        val offsets = arrayOf(
            0 to 0,
            -step to 0,
            step to 0,
            0 to -step,
            0 to step
        )
        val scales = floatArrayOf(0.88f, 1.0f, 1.14f)

        var bestTemplate: AugmentTemplate? = null
        var bestScore = -1f

        for (scale in scales) {
            val box = (baseBox * scale).toInt().coerceAtLeast(24)
            if (box >= full.width || box >= full.height) continue
            for ((dx, dy) in offsets) {
                val left = (cx + dx - box / 2).coerceIn(0, full.width - box)
                val top = (cy + dy - box / 2).coerceIn(0, full.height - box)
                val crop = Bitmap.createBitmap(full, left, top, box, box)
                val res = match(crop)
                crop.recycle()
                if (res != null && res.second > bestScore) {
                    bestScore = res.second
                    bestTemplate = res.first
                }
            }
        }

        return if (bestTemplate != null && bestScore >= 0.44f) {
            Pair(bestTemplate, bestScore)
        } else null
    }

    private fun norm(s: String): String =
        s.lowercase(Locale.US).replace(Regex("[^a-z0-9\\p{L}]"), "")
}
