package vn.metatft.coach

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import java.util.zip.GZIPInputStream

object MetaTftRepository {
    private const val CACHE_TTL_MS = 30 * 60 * 1000L // Tự động làm mới mỗi 30 phút
    private const val LOOKUP_TTL_MS = 6 * 60 * 60 * 1000L
    private const val DEFAULT_BASE = "https://api-hc.metatft.com"
    private const val FALLBACK_BASE = "https://api.metatft.com"
    private const val LOOKUP_BASE = "https://data.metatft.com/lookups"
    private const val CDN_BASE = "https://cdn.metatft.com/file/metatft"

    private val pool = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var championsMap: Map<String, LookupEntry> = emptyMap()

    @Volatile
    private var itemsMap: Map<String, LookupEntry> = emptyMap()

    @Volatile
    private var traitsMap: Map<String, LookupEntry> = emptyMap()

    @Volatile
    private var augmentsMap: Map<String, LookupEntry> = emptyMap()

    @Volatile
    private var lastSnapshot: MetaSnapshot? = null

    fun currentSnapshot(): MetaSnapshot? = lastSnapshot

    fun loadAll(context: Context, force: Boolean, onResult: (Result<MetaSnapshot>) -> Unit) {
        val appCtx = context.applicationContext
        pool.execute {
            try {
                val snap = loadBlocking(appCtx, force)
                lastSnapshot = snap
                main.post { onResult(Result.success(snap)) }
            } catch (e: Exception) {
                main.post { onResult(Result.failure(e)) }
            }
        }
    }

    fun loadCompDetail(
        context: Context,
        comp: Comp,
        onResult: (Result<Comp>) -> Unit
    ) {
        val appCtx = context.applicationContext
        pool.execute {
            try {
                val base = resolveApiBase(appCtx)
                val url = "$base/tft-comps-api/comp_details?comp=${comp.id}&queue=${AppPrefs.getQueue(appCtx)}"
                val jsonStr = cachedFetch(appCtx, url, "comp_detail_${comp.id}.json", CACHE_TTL_MS, false)
                val detailed = mergeCompDetails(comp, JSONObject(jsonStr))
                main.post { onResult(Result.success(detailed)) }
            } catch (e: Exception) {
                main.post { onResult(Result.failure(e)) }
            }
        }
    }

    fun championIconUrl(apiName: String): String {
        championsMap[apiName]?.iconUrl?.takeIf { it.isNotBlank() }?.let { return it }
        val clean = apiName.lowercase(Locale.US).replace("'", "").replace(" ", "")
        return "$CDN_BASE/champions/$clean.png"
    }

    fun itemIconUrl(apiName: String): String {
        itemsMap[apiName]?.iconUrl?.takeIf { it.isNotBlank() }?.let { return it }
        val clean = apiName.lowercase(Locale.US).replace("'", "").replace(" ", "")
        return "$CDN_BASE/items/$clean.png"
    }

    fun augmentIconUrl(apiName: String): String {
        augmentsMap[apiName]?.iconUrl?.takeIf { it.isNotBlank() }?.let { return it }
        val clean = apiName.lowercase(Locale.US).replace("'", "").replace(" ", "")
        return "$CDN_BASE/augments/$clean.png"
    }

    fun championDisplayName(apiName: String): String =
        championsMap[apiName]?.name ?: prettifyApiName(apiName)

    fun itemDisplayName(apiName: String): String =
        itemsMap[apiName]?.name ?: prettifyApiName(apiName)

    fun traitDisplayName(apiName: String): String =
        traitsMap[apiName]?.name ?: prettifyApiName(apiName)

    fun augmentDisplayName(apiName: String): String =
        augmentsMap[apiName]?.name ?: prettifyApiName(apiName)

    fun clearCache(context: Context) {
        context.cacheDir.listFiles()?.forEach { file ->
            if (file.name.endsWith(".json")) file.delete()
        }
        championsMap = emptyMap()
        itemsMap = emptyMap()
        traitsMap = emptyMap()
        augmentsMap = emptyMap()
        lastSnapshot = null
    }

    private fun resolveApiBase(context: Context): String {
        val custom = AppPrefs.getCustomApiBase(context)
        return if (custom.isNotBlank()) custom.trimEnd('/') else DEFAULT_BASE
    }

    private fun loadBlocking(context: Context, force: Boolean): MetaSnapshot {
        val queue = AppPrefs.getQueue(context)
        val base = resolveApiBase(context)
        val path = "/tft-comps-api/comps_data?queue=$queue"
        val rawJson = try {
            cachedFetch(context, "$base$path", "metatft_comps_$queue.json", CACHE_TTL_MS, force)
        } catch (e: Exception) {
            if (base == DEFAULT_BASE) {
                cachedFetch(context, "$FALLBACK_BASE$path", "metatft_comps_$queue.json", CACHE_TTL_MS, force)
            } else {
                throw e
            }
        }

        val root = JSONObject(rawJson)
        val detectedSet = detectSetNumber(context, root)
        ensureLookups(context, detectedSet, force)

        val patch = root.optString("patch").ifBlank {
            root.optJSONObject("meta")?.optString("patch") ?: "Set $detectedSet"
        }

        val comps = parseCompsRoot(root, patch, detectedSet)
        if (comps.isEmpty()) {
            val topKeys = root.keys().asSequence().toList().joinToString(", ")
            val resKeys = root.optJSONObject("results")?.keys()?.asSequence()?.toList()?.take(8)?.joinToString(", ") ?: "none"
            throw IllegalStateException("Không parse được dữ liệu (top=[$topKeys], results=[$resKeys])")
        }

        val augments = loadAugmentsBlocking(context, queue, base, force)

        return MetaSnapshot(
            comps = comps,
            augments = augments,
            patch = patch,
            setNumber = detectedSet,
            source = "MetaTFT"
        )
    }

    private fun loadAugmentsBlocking(context: Context, queue: String, base: String, force: Boolean): List<AugmentStat> {
        val endpoints = listOf(
            "$base/tft-comps-api/augments_data?queue=$queue",
            "$base/tft-comps-api/augment_stats?queue=$queue"
        )
        for (url in endpoints) {
            try {
                val raw = cachedFetch(context, url, "metatft_augments_$queue.json", CACHE_TTL_MS, force)
                val parsed = parseAugments(JSONObject(raw))
                if (parsed.isNotEmpty()) return parsed
            } catch (_: Exception) {
            }
        }
        return emptyList()
    }

    private fun parseAugments(root: JSONObject): List<AugmentStat> {
        val out = ArrayList<AugmentStat>()
        val results = root.optJSONObject("results") ?: root
        val keys = results.keys()
        while (keys.hasNext()) {
            val api = keys.next()
            val obj = results.optJSONObject(api) ?: continue
            val places = obj.optJSONArray("places")
            var total = 0.0
            var sum = 0.0
            var wins = 0.0
            if (places != null && places.length() == 8) {
                for (i in 0 until 8) {
                    val c = places.optDouble(i, 0.0)
                    total += c
                    sum += c * (i + 1)
                    if (i == 0) wins += c
                }
            }
            val avg = if (total > 0) sum / total else obj.optDouble("avg", 4.5)
            val win = if (total > 0) (wins / total) * 100.0 else obj.optDouble("win", 12.0)
            val pick = obj.optDouble("pick", if (total > 0) total / 10000.0 else 0.5)
            val tier = obj.optString("tier").ifBlank {
                when {
                    avg <= 4.10 -> "S"
                    avg <= 4.35 -> "A"
                    avg <= 4.60 -> "B"
                    else -> "C"
                }
            }
            out.add(
                AugmentStat(
                    apiName = api,
                    name = augmentDisplayName(api),
                    tier = tier.uppercase(Locale.US),
                    avgPlace = avg,
                    winRate = win,
                    pickRate = pick,
                    iconUrl = augmentIconUrl(api)
                )
            )
        }
        return out.sortedBy { it.avgPlace }
    }

    private fun detectSetNumber(context: Context, root: JSONObject): Int {
        val override = AppPrefs.getSetOverride(context)
        if (override > 0) return override

        val raw = root.toString()
        val match = Regex("TFT(\\d{2})_").find(raw)
        if (match != null) {
            match.groupValues[1].toIntOrNull()?.let { return it }
        }
        return 19
    }

    private fun ensureLookups(context: Context, setNum: Int, force: Boolean) {
        if (!force && championsMap.isNotEmpty() && itemsMap.isNotEmpty()) return
        val lang = AppPrefs.getLanguage(context)
        val candidates = listOf(
            "$LOOKUP_BASE/Set${setNum}_latest_${lang}.json",
            "$LOOKUP_BASE/Set${setNum}_latest_en_us.json",
            "https://raw.communitydragon.org/latest/cdragon/tft/${lang}.json",
            "https://raw.communitydragon.org/latest/cdragon/tft/en_us.json"
        )
        for (url in candidates) {
            try {
                val cacheName = "lookup_set${setNum}_${lang}_${url.hashCode()}.json"
                val json = cachedFetch(context, url, cacheName, LOOKUP_TTL_MS, force)
                parseLookups(JSONObject(json))
                if (championsMap.isNotEmpty()) return
            } catch (_: Exception) {
            }
        }
    }

    private fun parseLookups(obj: JSONObject) {
        val champs = HashMap<String, LookupEntry>()
        val items = HashMap<String, LookupEntry>()
        val traits = HashMap<String, LookupEntry>()
        val augs = HashMap<String, LookupEntry>()

        obj.optJSONArray("units")?.let { arr ->
            for (i in 0 until arr.length()) {
                val u = arr.optJSONObject(i) ?: continue
                val api = u.optString("apiName")
                if (api.isNotBlank()) {
                    champs[api] = LookupEntry(
                        apiName = api,
                        name = u.optString("name", prettifyApiName(api)),
                        cost = u.optInt("cost", 1),
                        iconUrl = normalizeIconUrl(u.optString("icon"))
                    )
                }
            }
        }

        obj.optJSONArray("items")?.let { arr ->
            for (i in 0 until arr.length()) {
                val itObj = arr.optJSONObject(i) ?: continue
                val api = itObj.optString("apiName")
                if (api.isNotBlank()) {
                    items[api] = LookupEntry(
                        apiName = api,
                        name = itObj.optString("name", prettifyApiName(api)),
                        iconUrl = normalizeIconUrl(itObj.optString("icon"))
                    )
                }
            }
        }

        obj.optJSONArray("traits")?.let { arr ->
            for (i in 0 until arr.length()) {
                val tObj = arr.optJSONObject(i) ?: continue
                val api = tObj.optString("apiName")
                if (api.isNotBlank()) {
                    traits[api] = LookupEntry(
                        apiName = api,
                        name = tObj.optString("name", prettifyApiName(api)),
                        iconUrl = normalizeIconUrl(tObj.optString("icon"))
                    )
                }
            }
        }

        obj.optJSONArray("augments")?.let { arr ->
            for (i in 0 until arr.length()) {
                val aObj = arr.optJSONObject(i) ?: continue
                val api = aObj.optString("apiName")
                if (api.isNotBlank()) {
                    augs[api] = LookupEntry(
                        apiName = api,
                        name = aObj.optString("name", prettifyApiName(api)),
                        iconUrl = normalizeIconUrl(aObj.optString("icon"))
                    )
                }
            }
        }

        if (champs.isNotEmpty()) championsMap = champs
        if (items.isNotEmpty()) itemsMap = items
        if (traits.isNotEmpty()) traitsMap = traits
        if (augs.isNotEmpty()) augmentsMap = augs
    }

    private fun normalizeIconUrl(raw: String): String {
        if (raw.isBlank()) return ""
        if (raw.startsWith("http://") || raw.startsWith("https://")) return raw
        val cleaned = raw.lowercase(Locale.US)
            .replace(".tex", ".png")
            .replace(".dds", ".png")
            .trimStart('/')
        return "https://raw.communitydragon.org/latest/game/$cleaned"
    }

    private fun findClusterDetails(obj: JSONObject?, depth: Int = 0): JSONObject? {
        if (obj == null || depth > 3) return null
        obj.optJSONObject("cluster_details")?.let { return it }
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val child = obj.optJSONObject(k)
            if (child != null) {
                if (child.has("units_string") || child.has("units") || child.has("builds")) {
                    return obj
                }
                findClusterDetails(child, depth + 1)?.let { return it }
            }
        }
        return null
    }

    private fun parseCompsRoot(root: JSONObject, patch: String, setNum: Int): List<Comp> {
        val out = ArrayList<Comp>()
        val clusterDetails = findClusterDetails(root)

        if (clusterDetails != null) {
            val keys = clusterDetails.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val row = clusterDetails.optJSONObject(id) ?: continue
                parseClusterComp(id, row, patch, setNum)?.let { out.add(it) }
            }
        }
        if (out.isEmpty()) {
            val arr = root.optJSONArray("results")
                ?: root.optJSONArray("comps")
                ?: root.optJSONObject("results")?.optJSONArray("data")
                ?: root.optJSONArray("data")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val row = arr.optJSONObject(i) ?: continue
                    val id = row.optString("cluster_id", row.optString("id", i.toString()))
                    parseClusterComp(id, row, patch, setNum)?.let { out.add(it) }
                }
            }
        }

        return out.sortedWith(compareBy<Comp> { tierRank(it.tier) }.thenBy { it.avgPlace })
    }

    private fun parseClusterComp(id: String, row: JSONObject, patch: String, setNum: Int): Comp? {
        val unitsStr = row.optString("units_string")
            .ifBlank { row.optString("unit_string") }
            .ifBlank { row.optString("final_comp") }
        val traitsStr = row.optString("traits_string")
            .ifBlank { row.optString("trait_string") }
        val buildsArr = row.optJSONArray("builds")
        val positionsObj = row.optJSONObject("positions")

        val unitItemMap = HashMap<String, List<String>>()
        if (buildsArr != null) {
            for (i in 0 until buildsArr.length()) {
                val b = buildsArr.optJSONObject(i) ?: continue
                val unitApi = b.optString("unit")
                val buildItems = b.optJSONArray("buildName")
                if (unitApi.isNotBlank() && buildItems != null && !unitItemMap.containsKey(unitApi)) {
                    val list = ArrayList<String>()
                    for (j in 0 until buildItems.length()) {
                        val itemApi = buildItems.optString(j)
                        if (itemApi.isNotBlank()) list.add(itemApi)
                    }
                    unitItemMap[unitApi] = list
                }
            }
        }

        val unitApis = if (unitsStr.isNotBlank()) {
            unitsStr.split(",").map { it.trim() }.filter { it.isNotBlank() }
        } else {
            val arr = row.optJSONArray("units") ?: row.optJSONArray("champions")
            val list = ArrayList<String>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val item = arr.opt(i)
                    when (item) {
                        is String -> if (item.isNotBlank()) list.add(item)
                        is JSONObject -> {
                            val api = item.optString("character_id").ifBlank {
                                item.optString("apiName").ifBlank { item.optString("unit") }
                            }
                            if (api.isNotBlank()) list.add(api)
                        }
                    }
                }
            }
            list
        }
        val units = ArrayList<TftUnit>()
        unitApis.forEachIndexed { idx, api ->
            val lookup = championsMap[api]
            val posArr = positionsObj?.optJSONArray(api)
            val cell = posArr?.optJSONObject(0)?.optInt("cell", -1) ?: -1
            val (r, c) = if (cell in 0..27) {
                Pair(3 - (cell / 7), cell % 7)
            } else {
                Pair(if (idx < 4) 0 else 3, idx % 7)
            }
            val items = unitItemMap[api] ?: emptyList()
            units.add(
                TftUnit(
                    apiName = api,
                    name = lookup?.name ?: prettifyApiName(api),
                    cost = lookup?.cost ?: 1,
                    row = r.coerceIn(0, 3),
                    col = c.coerceIn(0, 6),
                    items = items,
                    stars = if ((lookup?.cost ?: 1) <= 2 && items.isNotEmpty()) 3 else 2,
                    carry = items.size >= 2
                )
            )
        }

        if (units.isEmpty()) return null

        val traits = traitsStr.split(",").mapNotNull { token ->
            val parts = token.trim().split("_")
            if (parts.size >= 2) {
                val cnt = parts.last().toIntOrNull() ?: return@mapNotNull null
                val api = parts.dropLast(1).joinToString("_")
                TraitCount(api, traitDisplayName(api), cnt)
            } else null
        }.sortedByDescending { it.count }

        val places = row.optJSONArray("places")
        var totalGames = 0.0
        var sumPlace = 0.0
        var top4 = 0.0
        var wins = 0.0
        if (places != null && places.length() == 8) {
            for (p in 0 until 8) {
                val count = places.optDouble(p, 0.0)
                totalGames += count
                sumPlace += count * (p + 1)
                if (p < 4) top4 += count
                if (p == 0) wins += count
            }
        }

        val avgPlace = if (totalGames > 0) sumPlace / totalGames else row.optDouble("avg", 4.5)
        val winRate = if (totalGames > 0) (wins / totalGames) * 100.0 else row.optDouble("win", 12.0)
        val top4Rate = if (totalGames > 0) (top4 / totalGames) * 100.0 else row.optDouble("top4", 52.0)
        val pickRate = row.optDouble("pick", if (totalGames > 0) (totalGames / 100000.0).coerceAtLeast(0.1) else 0.5)

        val tier = row.optString("tier").ifBlank {
            when {
                avgPlace <= 4.15 -> "S"
                avgPlace <= 4.40 -> "A"
                avgPlace <= 4.65 -> "B"
                else -> "C"
            }
        }

        val rawName = buildCompName(row, traits, units)
        val style = row.optString("levelling", row.optString("style", inferPlaystyle(units)))
        val difficulty = row.optString("difficulty", if (style.contains("9")) "Hard" else "Medium")
        val carryItems = units.firstOrNull { it.carry }?.items ?: units.first().items

        return Comp(
            id = id,
            name = rawName,
            tier = tier.uppercase(Locale.US),
            style = style,
            difficulty = difficulty,
            avgPlace = avgPlace,
            winRate = winRate,
            top4Rate = top4Rate,
            pickRate = pickRate,
            units = units,
            traits = traits,
            carryItems = carryItems,
            stages = defaultStages(style),
            patch = patch,
            setNumber = setNum
        )
    }

    private fun mergeCompDetails(comp: Comp, details: JSONObject): Comp {
        val root = details.optJSONObject("results") ?: details
        val posObj = root.optJSONObject("positions")
        val updatedUnits = if (posObj != null) {
            comp.units.map { u ->
                val arr = posObj.optJSONArray(u.apiName)
                val cell = arr?.optJSONObject(0)?.optInt("cell", -1) ?: -1
                if (cell in 0..27) {
                    u.copy(row = (3 - (cell / 7)).coerceIn(0, 3), col = (cell % 7).coerceIn(0, 6))
                } else u
            }
        } else comp.units

        val earlyBoards = ArrayList<EarlyBoard>()
        root.optJSONObject("early_options")?.let { earlyObj ->
            val lvKeys = earlyObj.keys()
            while (lvKeys.hasNext()) {
                val lvKey = lvKeys.next()
                val lv = lvKey.toIntOrNull() ?: continue
                val arr = earlyObj.optJSONArray(lvKey) ?: continue
                val first = arr.optJSONObject(0) ?: continue
                val unitNames = first.optString("units_string")
                    .split(",")
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .map { championDisplayName(it) }
                if (unitNames.isNotEmpty()) {
                    earlyBoards.add(EarlyBoard(lv, unitNames, first.optDouble("avg", 4.5)))
                }
            }
        }

        val recAugments = ArrayList<String>()
        root.optJSONArray("augments")?.let { augArr ->
            for (i in 0 until minOf(6, augArr.length())) {
                val a = augArr.optJSONObject(i) ?: continue
                val api = a.optString("augment", a.optString("name"))
                if (api.isNotBlank()) recAugments.add(augmentDisplayName(api))
            }
        }

        return comp.copy(
            units = updatedUnits,
            earlyBoards = earlyBoards.sortedBy { it.level },
            recommendedAugments = recAugments
        )
    }

    private fun buildCompName(row: JSONObject, traits: List<TraitCount>, units: List<TftUnit>): String {
        val explicit = row.optString("name")
        if (explicit.isNotBlank() && !explicit.startsWith("TFT")) return explicit
        val topTrait = traits.firstOrNull()?.name ?: ""
        val carry = units.maxByOrNull { it.items.size * 10 + it.cost }?.name ?: ""
        return listOf(topTrait, carry).filter { it.isNotBlank() }.joinToString(" ").ifBlank { "MetaTFT Comp" }
    }

    private fun inferPlaystyle(units: List<TftUnit>): String {
        val lowCostCarry = units.any { it.carry && it.cost <= 2 }
        val highCostCount = units.count { it.cost >= 5 }
        return when {
            lowCostCarry -> "Reroll"
            highCostCount >= 2 -> "Fast 9"
            else -> "Fast 8"
        }
    }

    private fun defaultStages(style: String): List<StageTip> = when {
        style.contains("Reroll", ignoreCase = true) -> listOf(
            StageTip("Stage 2", "Giữ vàng lên 50, bắt tướng khung bài 1-2 vàng."),
            StageTip("Stage 3", "Slow roll ở cấp 5-6 để nâng carry lên 3★."),
            StageTip("Stage 4+", "Đẩy cấp hoàn thiện mốc tộc/hệ.")
        )
        style.contains("9", ignoreCase = true) -> listOf(
            StageTip("Stage 2", "Đánh chuỗi thắng hoặc giữ máu, ghép đồ sớm."),
            StageTip("Stage 3", "Lên cấp 6 ở 3-2, giữ kinh tế."),
            StageTip("Stage 4+", "Lên cấp 8 ở 4-2, đẩy 9 tìm tướng 5 vàng.")
        )
        else -> listOf(
            StageTip("Stage 2", "Lên cấp 4 ở 2-1, giữ máu và ghép trang bị linh hoạt."),
            StageTip("Stage 3", "Lên cấp 6 ở 3-2, kẹp tộc/hệ kích hoạt."),
            StageTip("Stage 4+", "Lên cấp 8 ở 4-2, roll tìm carry 4 vàng 2★.")
        )
    }

    private fun tierRank(tier: String): Int = when (tier.uppercase(Locale.US)) {
        "S" -> 0
        "A" -> 1
        "B" -> 2
        "C" -> 3
        else -> 4
    }

    private fun prettifyApiName(raw: String): String =
        raw.replace(Regex("^TFT\\d*_"), "")
            .replace("Item_", "")
            .replace("Augment_", "")
            .replace("_", " ")
            .trim()

    private fun cachedFetch(
        context: Context,
        url: String,
        cacheName: String,
        ttlMs: Long,
        force: Boolean
    ): String {
        val file = File(context.cacheDir, cacheName)
        val fresh = file.exists() && (System.currentTimeMillis() - file.lastModified() < ttlMs)
        if (!force && fresh) {
            return file.readText()
        }
        return try {
            val text = fetchText(url)
            file.writeText(text)
            text
        } catch (e: Exception) {
            if (file.exists()) file.readText() else throw e
        }
    }

    private fun fetchText(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000
            readTimeout = 12000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Accept-Encoding", "gzip")
            setRequestProperty("User-Agent", "Mozilla/5.0 (Android) MetaTFTCoach/1.0")
        }
        val code = conn.responseCode
        if (code !in 200..299) {
            throw IllegalStateException("HTTP $code khi tải $url")
        }
        val stream = if ("gzip".equals(conn.contentEncoding, ignoreCase = true)) {
            GZIPInputStream(conn.inputStream)
        } else {
            conn.inputStream
        }
        return BufferedReader(InputStreamReader(stream)).use { it.readText() }
    }
}
