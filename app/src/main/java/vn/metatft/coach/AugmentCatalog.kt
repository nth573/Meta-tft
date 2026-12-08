package vn.metatft.coach

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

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
    private val pool = Executors.newSingleThreadExecutor()

    @Volatile
    var templates: List<AugmentTemplate> = emptyList()
        private set

    // Live tiers extracted from metatft.com/augments WebView DOM: normalizedName -> Pair(tier, avgPlace)
    private val liveTiers = ConcurrentHashMap<String, Pair<String, Double>>()

    fun updateLiveTiers(entries: List<Triple<String, String, Double>>) {
        for ((name, tier, avg) in entries) {
            liveTiers[norm(name)] = Pair(tier.uppercase(Locale.US), avg)
        }
        // Refresh existing templates with updated live tiers
        if (templates.isNotEmpty()) {
            templates = templates.map { t ->
                val live = liveTiers[norm(t.name)]
                if (live != null) t.copy(tier = live.first, avgPlace = live.second) else t
            }
        }
    }

    fun ensureLoaded(context: Context, onReady: () -> Unit) {
        if (templates.isNotEmpty()) {
            onReady()
            return
        }
        val appCtx = context.applicationContext
        pool.execute {
            try {
                loadBlocking(appCtx)
            } catch (_: Exception) {
            }
            onReady()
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
        val iconDir = File(context.cacheDir, "aug_icons").apply { mkdirs() }
        val list = ArrayList<AugmentTemplate>()

        // Load up to 220 most recent/relevant augments to keep startup fast
        val start = (arr.length() - 220).coerceAtLeast(0)
        for (i in start until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val api = obj.optString("apiName")
            val name = obj.optString("name")
            val iconPath = obj.optString("icon")
            if (api.isBlank() || name.isBlank() || iconPath.isBlank()) continue

            val iconUrl = "https://raw.communitydragon.org/latest/game/" +
                iconPath.lowercase(Locale.US).replace(".tex", ".png").replace(".dds", ".png").trimStart('/')
            val bmp = loadIcon(File(iconDir, "${api.hashCode()}.png"), iconUrl) ?: continue
            val feat = extractFeatures(bmp)
            val live = liveTiers[norm(name)]
            list.add(
                AugmentTemplate(
                    apiName = api,
                    name = name,
                    tier = live?.first ?: "A",
                    avgPlace = live?.second ?: 4.30,
                    features = feat
                )
            )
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

    // 8x8 normalized RGB feature vector (192 floats)
    fun extractFeatures(bmp: Bitmap): FloatArray {
        val scaled = Bitmap.createScaledBitmap(bmp, 8, 8, true)
        val pixels = IntArray(64)
        scaled.getPixels(pixels, 0, 8, 0, 0, 8, 8)
        val out = FloatArray(192)
        var sumSq = 0f
        for (i in 0 until 64) {
            val p = pixels[i]
            val r = ((p shr 16) and 0xFF) / 255f
            val g = ((p shr 8) and 0xFF) / 255f
            val b = (p and 0xFF) / 255f
            out[i * 3] = r
            out[i * 3 + 1] = g
            out[i * 3 + 2] = b
            sumSq += r * r + g * g + b * b
        }
        val norm = kotlin.math.sqrt(sumSq).coerceAtLeast(1e-5f)
        for (i in out.indices) out[i] /= norm
        return out
    }

    fun match(patchBmp: Bitmap): Pair<AugmentTemplate, Float>? {
        val list = templates
        if (list.isEmpty()) return null
        val feat = extractFeatures(patchBmp)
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
        return if (best != null && bestScore >= 0.78f) Pair(best, bestScore) else null
    }

    private fun norm(s: String): String =
        s.lowercase(Locale.US).replace(Regex("[^a-z0-9\\p{L}]"), "")
}
