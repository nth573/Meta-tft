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
    private const val CACHE_TTL_MS = 30 * 60 * 1000L
    private const val LOOKUP_TTL_MS = 6 * 60 * 60 * 1000L
    private const val DEFAULT_BASE = "https://api-hc.metatft.com"
    private const val FALLBACK_BASE = "https://api.metatft.com"
    private const val LOOKUP_BASE = "https://data.metatft.com/lookups"
    private const val CDN_BASE = "https://cdn.metatft.com/file/metatft"

    private val pool = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var championsMap: Map<String, LookupEntry> = emptyMap()
    @Volatile private var championsNormMap: Map<String, LookupEntry> = emptyMap()
    @Volatile private var itemsMap: Map<String, LookupEntry> = emptyMap()
    @Volatile private var itemsNormMap: Map<String, LookupEntry> = emptyMap()
    @Volatile private var traitsMap: Map<String, LookupEntry> = emptyMap()
    @Volatile private var traitsNormMap: Map<String, LookupEntry> = emptyMap()
    @Volatile private var augmentsMap: Map<String, LookupEntry> = emptyMap()
    @Volatile private var augmentsNormMap: Map<String, LookupEntry> = emptyMap()

    @Volatile private var lastSnapshot: MetaSnapshot? = null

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

    fun loadCompDetail(context: Context, comp: Comp, onResult: (Result<Comp>) -> Unit) {
        val appCtx = context.applicationContext
        pool.execute {
            try {
                val base = resolveApiBase(appCtx)
                val url = "$base/tft-comps-api/comp_details?comp=${comp.id}&queue=${AppPrefs.getQueue(appCtx)}${rankQuery(appCtx)}"
                val jsonStr = cachedFetch(appCtx, url, "comp_detail_${comp.id}.json", CACHE_TTL_MS, false)
                val detailed = mergeCompDetails(comp, JSONObject(jsonStr))
                main.post { onResult(Result.success(detailed)) }
            } catch (e: Exception) {
                main.post { onResult(Result.failure(e)) }
            }
        }
    }

    private fun lookupChampion(apiName: String): LookupEntry? =
        championsMap[apiName] ?: championsNormMap[normKey(apiName)]

    private fun lookupItem(apiName: String): LookupEntry? =
        itemsMap[apiName] ?: itemsNormMap[normKey(apiName)]

    private fun lookupTrait(apiName: String): LookupEntry? =
        traitsMap[apiName] ?: traitsNormMap[normKey(apiName)]

    private fun lookupAugment(apiName: String): LookupEntry? =
        augmentsMap[apiName] ?: augmentsNormMap[normKey(apiName)]

    fun championIconUrl(apiName: String): String {
        lookupChampion(apiName)?.iconUrl?.takeIf { it.isNotBlank() }?.let { return it }
        val clean = apiName.lowercase(Locale.US).replace("'", "").replace(" ", "")
        return "$CDN_BASE/champions/$clean.png"
    }

    fun itemIconUrl(apiName: String): String {
        lookupItem(apiName)?.iconUrl?.takeIf { it.isNotBlank() }?.let { return it }
        val clean = apiName.lowercase(Locale.US).replace("'", "").replace(" ", "")
        return "$CDN_BASE/items/$clean.png"
    }

    fun augmentIconUrl(apiName: String): String {
        lookupAugment(apiName)?.iconUrl?.takeIf { it.isNotBlank() }?.let { return it }
        val clean = apiName.lowercase(Locale.US).replace("'", "").replace(" ", "")
        return "$CDN_BASE/augments/$clean.png"
    }

    fun championDisplayName(apiName: String): String =
        lookupChampion(apiName)?.name ?: prettifyApiName(apiName)

    fun itemDisplayName(apiName: String): String =
        lookupItem(apiName)?.name ?: prettifyApiName(apiName)

    fun traitDisplayName(apiName: String): String =
        lookupTrait(apiName)?.name ?: prettifyApiName(apiName)

    fun augmentDisplayName(apiName: String): String =
        lookupAugment(apiName)?.name ?: prettifyApiName(apiName)

    fun clearCache(context: Context) {
        context.cacheDir.listFiles()?.forEach { file ->
            if (file.name.endsWith(".json")) file.delete()
        }
        championsMap = emptyMap()
        championsNormMap = emptyMap()
        itemsMap = emptyMap()
        itemsNormMap = emptyMap()
        traitsMap = emptyMap()
        traitsNormMap = emptyMap()
        augmentsMap = emptyMap()
        augmentsNormMap = emptyMap()
        lastSnapshot = null
    }

    private fun rankQuery(context: Context): String {
        return when (AppPrefs.getRank(context)) {
            "ALL", "" -> ""
            "GOLD" -> "&rank=GOLD,PLATINUM,EMERALD,DIAMOND,MASTER,GRANDMASTER,CHALLENGER"
            "PLATINUM" -> "&rank=PLATINUM,EMERALD,DIAMOND,MASTER,GRANDMASTER,CHALLENGER"
            "EMERALD" -> "&rank=EMERALD,DIAMOND,MASTER,GRANDMASTER,CHALLENGER"
            "DIAMOND" -> "&rank=DIAMOND,MASTER,GRANDMASTER,CHALLENGER"
            "MASTER" -> "&rank=MASTER,GRANDMASTER,CHALLENGER"
            else -> "&rank=${AppPrefs.getRank(context)}"
        }
    }

    fun inspectSampleJson(context: Context): String {
        val sb = StringBuilder()
        val files = context.cacheDir.listFiles()?.filter { it.name.endsWith(".json") }?.sortedByDescending { it.lastModified() }.orEmpty()
        for (f in files) {
            if (f.name.startsWith("metatft_comps_")) {
                val raw = f.readText()
                val root = JSONObject(raw)
                sb.append("COMPS_FILE=").append(f.name).append("
")
                sb.append("TOP_KEYS=").append(root.keys().asSequence().toList()).append("
")
                root.optJSONObject("results")?.let { res ->
                    sb.append("RESULTS_KEYS=").append(res.keys().asSequence().toList()).append("
")
                    res.keys().forEach { k ->
                        val sub = res.optJSONObject(k)
                        if (sub != null) {
                            val firstKey = sub.keys().asSequence().firstOrNull()
                            val sample = if (firstKey != null) sub.opt(firstKey)?.toString()?.take(300) else ""
                            sb.append("results.").append(k).append("[").append(firstKey).append("]=").append(sample).append("
")
                        }
                    }
                }
                break
            }
        }
        for (f in files) {
            if (f.name.startsWith("comp_detail_")) {
                sb.append("DETAIL_FILE=").append(f.name).append("
")
                sb.append(f.readText().take(800)).append("
")
                break
            }
        }
        return sb.toString().ifBlank { "Chưa có file cache JSON nào. Hãy tải danh sách đội hình trước." }
    }

    private fun resolveApiBase(context: Context): String {
        val custom = AppPrefs.getCustomApiBase(context)
        return if (custom.isNotBlank()) custom.trimEnd('/') else DEFAULT_BASE
    }

    private fun loadBlocking(context: Context, force: Boolean): MetaSnapshot {
        val queue = AppPrefs.getQueue(context)
        val base = resolveApiBase(context)
        val rParam = rankQuery(context)
        val path = "/tft-comps-api/comps_data?queue=$queue&days=3$rParam"
        val rawJson = try {
            cachedFetch(context, "$base$path", "metatft_comps_v3_${queue}_${AppPrefs.getRank(context)}.json", CACHE_TTL_MS, force)
        } catch (e: Exception) {
            if (base == DEFAULT_BASE) {
                cachedFetch(context, "$FALLBACK_BASE$path", "metatft_comps_v3_${queue}_${AppPrefs.getRank(context)}.json", CACHE_TTL_MS, force)
            } else {
                throw e
            }
        }

        val root = JSONObject(rawJson)
        val detectedSet = detectSetNumber(context, root)
        ensureLookups(context, detectedSet, force)

        val patch = root.optString("patch").ifBlank {
            root.optJSONObject("meta")?.optString("patch")
                ?: root.optJSONObject("results")?.optString("patch")
                ?: "Set $detectedSet"
        }

        val comps = parseCompsRoot(root, patch, detectedSet)
        if (comps.isEmpty()) {
            val topKeys = root.keys().asSequence().toList().joinToString(", ")
            throw IllegalStateException("Không parse được dữ liệu (top=[$topKeys])")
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
            "$base/tft-comps-api/augment_stats?queue=$queue",
            "$base/tft-comps-api/augments?queue=$queue"
        )
        for (url in endpoints) {
            try {
                val raw = cachedFetch(context, url, "metatft_augments_v2_${queue}_${url.hashCode()}.json", CACHE_TTL_MS, force)
                val trimmed = raw.trim()
                val parsed = if (trimmed.startsWith("[")) {
                    parseAugmentsArray(JSONArray(trimmed))
                } else {
                    parseAugmentsObject(JSONObject(trimmed))
                }
                if (parsed.isNotEmpty()) return assignAugmentTiers(parsed)
            } catch (_: Exception) {
            }
        }

        // Fallback to lookup augments if stats endpoint is unavailable
        if (augmentsMap.isNotEmpty()) {
            return augmentsMap.values.distinctBy { it.name }.map { entry ->
                AugmentStat(
                    apiName = entry.apiName,
                    name = entry.name,
                    tier = "A",
                    avgPlace = 4.30,
                    winRate = 12.5,
                    pickRate = 1.0,
                    iconUrl = entry.iconUrl
                )
            }.sortedBy { it.name }
        }
        return emptyList()
    }

    private fun parseAugmentsObject(root: JSONObject): List<AugmentStat> {
        val arr = root.optJSONArray("results") ?: root.optJSONArray("data") ?: root.optJSONArray("augments")
        if (arr != null) return parseAugmentsArray(arr)

        val out = ArrayList<AugmentStat>()
        val results = root.optJSONObject("results") ?: root.optJSONObject("data") ?: root
        val keys = results.keys()
        while (keys.hasNext()) {
            val api = keys.next()
            val obj = results.optJSONObject(api) ?: continue
            parseSingleAugment(api, obj)?.let { out.add(it) }
        }
        return out
    }

    private fun parseAugmentsArray(arr: JSONArray): List<AugmentStat> {
        val out = ArrayList<AugmentStat>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val api = obj.optString("augment").ifBlank {
                obj.optString("apiName").ifBlank { obj.optString("name") }
            }
            if (api.isNotBlank()) {
                parseSingleAugment(api, obj)?.let { out.add(it) }
            }
        }
        return out
    }

    private fun parseSingleAugment(api: String, obj: JSONObject): AugmentStat? {
        val places = obj.optJSONArray("places") ?: obj.optJSONArray("place_counts")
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
        val avg = if (total > 0) sum / total else obj.optDouble("avg", obj.optDouble("avg_place", Double.NaN))
        if (avg.isNaN()) return null
        val win = if (total > 0) (wins / total) * 100.0 else obj.optDouble("win", obj.optDouble("win_rate", 12.0))
        val pick = obj.optDouble("pick", if (total > 0) total / 10000.0 else 0.5)
        return AugmentStat(
            apiName = api,
            name = augmentDisplayName(api),
            tier = obj.optString("tier").uppercase(Locale.US),
            avgPlace = avg,
            winRate = win,
            pickRate = pick,
            iconUrl = augmentIconUrl(api)
        )
    }

    private fun assignAugmentTiers(list: List<AugmentStat>): List<AugmentStat> {
        val sorted = list.sortedBy { it.avgPlace }
        val n = sorted.size.coerceAtLeast(1)
        return sorted.mapIndexed { idx, a ->
            val tier = if (a.tier in listOf("S", "A", "B", "C", "D")) a.tier else {
                val pct = idx.toDouble() / n
                when {
                    pct < 0.15 -> "S"
                    pct < 0.45 -> "A"
                    pct < 0.80 -> "B"
                    else -> "C"
                }
            }
            a.copy(tier = tier)
        }
    }

    private fun detectSetNumber(context: Context, root: JSONObject): Int {
        val override = AppPrefs.getSetOverride(context)
        if (override > 0) return override

        val raw = root.toString()
        Regex("TFT(\\d{2})_").find(raw)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        Regex("DA_[A-Za-z]+(\\d{2})").find(raw)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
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
                val cacheName = "lookup_v3_set${setNum}_${lang}_${url.hashCode()}.json"
                val json = cachedFetch(context, url, cacheName, LOOKUP_TTL_MS, force)
                parseLookups(JSONObject(json), setNum)
            } catch (_: Exception) {
            }
        }
    }

    private fun parseLookups(obj: JSONObject, setNum: Int) {
        val champs = HashMap<String, LookupEntry>(championsMap)
        val champsNorm = HashMap<String, LookupEntry>(championsNormMap)
        val items = HashMap<String, LookupEntry>(itemsMap)
        val itemsNorm = HashMap<String, LookupEntry>(itemsNormMap)
        val traits = HashMap<String, LookupEntry>(traitsMap)
        val traitsNorm = HashMap<String, LookupEntry>(traitsNormMap)
        val augs = HashMap<String, LookupEntry>(augmentsMap)
        val augsNorm = HashMap<String, LookupEntry>(augmentsNormMap)

        fun addUnits(arr: JSONArray?) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val u = arr.optJSONObject(i) ?: continue
                val api = u.optString("apiName").ifBlank { u.optString("character_id") }
                if (api.isNotBlank()) {
                    val rawCost = u.optInt("cost", u.optInt("tier", 0)).let { if (it in 1..10) it else 1 }
                    val existing = champsNorm[normKey(api)]
                    val finalCost = if (rawCost > 1) rawCost else (existing?.cost ?: 1)
                    val finalName = u.optString("name").ifBlank { existing?.name ?: prettifyApiName(api) }
                    val finalIcon = normalizeIconUrl(u.optString("icon").ifBlank { u.optString("tileIcon") }).ifBlank { existing?.iconUrl ?: "" }
                    val entry = LookupEntry(
                        apiName = api,
                        name = finalName,
                        cost = finalCost,
                        iconUrl = finalIcon
                    )
                    champs[api] = entry
                    champsNorm[normKey(api)] = entry
                }
            }
        }

        fun addTraits(arr: JSONArray?) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val tObj = arr.optJSONObject(i) ?: continue
                val api = tObj.optString("apiName")
                if (api.isNotBlank()) {
                    val entry = LookupEntry(
                        apiName = api,
                        name = tObj.optString("name").ifBlank { prettifyApiName(api) },
                        iconUrl = normalizeIconUrl(tObj.optString("icon"))
                    )
                    traits[api] = entry
                    traitsNorm[normKey(api)] = entry
                }
            }
        }

        // MetaTFT lookup format
        addUnits(obj.optJSONArray("units") ?: obj.optJSONArray("champions"))
        addTraits(obj.optJSONArray("traits"))

        // CommunityDragon sets format
        obj.optJSONObject("sets")?.let { setsObj ->
            val setObj = setsObj.optJSONObject(setNum.toString())
                ?: setsObj.keys().asSequence().mapNotNull { setsObj.optJSONObject(it) }.lastOrNull()
            if (setObj != null) {
                addUnits(setObj.optJSONArray("champions"))
                addTraits(setObj.optJSONArray("traits"))
            }
        }

        obj.optJSONArray("items")?.let { arr ->
            for (i in 0 until arr.length()) {
                val itObj = arr.optJSONObject(i) ?: continue
                val api = itObj.optString("apiName")
                if (api.isNotBlank()) {
                    val entry = LookupEntry(
                        apiName = api,
                        name = itObj.optString("name").ifBlank { prettifyApiName(api) },
                        iconUrl = normalizeIconUrl(itObj.optString("icon"))
                    )
                    items[api] = entry
                    itemsNorm[normKey(api)] = entry
                }
            }
        }

        obj.optJSONArray("augments")?.let { arr ->
            for (i in 0 until arr.length()) {
                val aObj = arr.optJSONObject(i) ?: continue
                val api = aObj.optString("apiName")
                if (api.isNotBlank()) {
                    val entry = LookupEntry(
                        apiName = api,
                        name = aObj.optString("name").ifBlank { prettifyApiName(api) },
                        iconUrl = normalizeIconUrl(aObj.optString("icon"))
                    )
                    augs[api] = entry
                    augsNorm[normKey(api)] = entry
                }
            }
        }

        championsMap = champs
        championsNormMap = champsNorm
        itemsMap = items
        itemsNormMap = itemsNorm
        traitsMap = traits
        traitsNormMap = traitsNorm
        augmentsMap = augs
        augmentsNormMap = augsNorm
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
        val resultsObj = root.optJSONObject("results")
        val statsMap = buildClusterStatsMap(root, resultsObj)
        val totalGamesAll = statsMap.values.sumOf { sumPlaces(it.optJSONArray("places") ?: it.optJSONArray("place_counts")) }.coerceAtLeast(1.0)
        val clusterDetails = findClusterDetails(root)

        if (clusterDetails != null) {
            val keys = clusterDetails.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val row = clusterDetails.optJSONObject(id) ?: continue
                val statRow = statsMap[id]
                parseClusterComp(id, row, statRow, totalGamesAll, patch, setNum)?.let { out.add(it) }
            }
        }
        if (out.isEmpty()) {
            val arr = root.optJSONArray("results")
                ?: root.optJSONArray("comps")
                ?: resultsObj?.optJSONArray("data")
                ?: root.optJSONArray("data")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val row = arr.optJSONObject(i) ?: continue
                    val id = row.optString("cluster_id", row.optString("id", i.toString()))
                    parseClusterComp(id, row, statsMap[id], totalGamesAll, patch, setNum)?.let { out.add(it) }
                }
            }
        }

        // Sort by avgPlace and assign S/A/B/C tiers dynamically if MetaTFT didn't provide explicit tiers
        val sorted = out.sortedBy { it.avgPlace }
        val total = sorted.size.coerceAtLeast(1)
        return sorted.mapIndexed { idx, comp ->
            val finalTier = if (comp.tier in listOf("S", "A", "B", "C", "D")) {
                comp.tier
            } else {
                val pct = idx.toDouble() / total
                when {
                    pct < 0.15 -> "S"
                    pct < 0.45 -> "A"
                    pct < 0.80 -> "B"
                    else -> "C"
                }
            }
            comp.copy(tier = finalTier)
        }.sortedWith(compareBy<Comp> { tierRank(it.tier) }.thenBy { it.avgPlace })
    }

    private fun sumPlaces(places: JSONArray?): Double {
        if (places == null) return 0.0
        var sum = 0.0
        for (i in 0 until places.length()) sum += places.optDouble(i, 0.0)
        return sum
    }

    private fun buildClusterStatsMap(root: JSONObject, resultsObj: JSONObject?): Map<String, JSONObject> {
        val map = HashMap<String, JSONObject>()
        val containers = listOfNotNull(resultsObj, root)
        for (container in containers) {
            val keys = container.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (k == "cluster_details") continue
                val obj = container.optJSONObject(k)
                if (obj != null) {
                    val subKeys = obj.keys()
                    while (subKeys.hasNext()) {
                        val id = subKeys.next()
                        val entry = obj.optJSONObject(id) ?: continue
                        if (entry.has("places") || entry.has("place_counts") || entry.has("avg") || entry.has("avg_place") || entry.has("count")) {
                            map.putIfAbsent(id, entry)
                        }
                    }
                }
                val arr = container.optJSONArray(k)
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val entry = arr.optJSONObject(i) ?: continue
                        val id = entry.optString("cluster_id").ifBlank { entry.optString("cluster").ifBlank { entry.optString("id") } }
                        if (id.isNotBlank() && (entry.has("places") || entry.has("avg") || entry.has("count"))) {
                            map.putIfAbsent(id, entry)
                        }
                    }
                }
            }
        }
        return map
    }

    private fun parseClusterComp(
        id: String,
        row: JSONObject,
        statRow: JSONObject?,
        totalGamesAll: Double,
        patch: String,
        setNum: Int
    ): Comp? {
        val unitsStr = row.optString("units_string")
            .ifBlank { row.optString("unit_string") }
            .ifBlank { row.optString("final_comp") }
        val traitsStr = row.optString("traits_string")
            .ifBlank { row.optString("trait_string") }
        val buildsArr = row.optJSONArray("builds")
        val positionsObj = row.optJSONObject("positions")
            ?: row.optJSONObject("positioning")
            ?: row.optJSONObject("unit_positions")

        val unitItemMap = HashMap<String, List<String>>()
        if (buildsArr != null) {
            for (i in 0 until buildsArr.length()) {
                val b = buildsArr.optJSONObject(i) ?: continue
                val unitApi = b.optString("unit")
                val buildItems = b.optJSONArray("buildName") ?: b.optJSONArray("items")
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
                    when (val item = arr.opt(i)) {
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
            val lookup = lookupChampion(api)
            val (r, c) = extractPosition(positionsObj, api, idx, unitApis.size)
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

        val statsSrc = statRow ?: row.optJSONObject("stats") ?: row
        val places = statsSrc.optJSONArray("places")
            ?: statsSrc.optJSONArray("place_counts")
            ?: row.optJSONArray("places")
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

        val avgPlace = if (totalGames > 0) sumPlace / totalGames else {
            firstDouble(statsSrc, row, listOf("avg", "avg_place", "avgPlace", "mean_place"), 4.5)
        }
        val winRate = if (totalGames > 0) (wins / totalGames) * 100.0 else {
            val w = firstDouble(statsSrc, row, listOf("win", "win_rate", "winRate"), 12.0)
            if (w <= 1.0) w * 100.0 else w
        }
        val top4Rate = if (totalGames > 0) (top4 / totalGames) * 100.0 else {
            val t = firstDouble(statsSrc, row, listOf("top4", "top4_rate", "top4Rate"), 52.0)
            if (t <= 1.0) t * 100.0 else t
        }
        val pickRate = firstDouble(
            statsSrc,
            row,
            listOf("pick", "pick_rate", "pickRate"),
            if (totalGames > 0 && totalGamesAll > 1.0) (totalGames / totalGamesAll) * 8.0 else 0.5
        )

        val explicitTier = statsSrc.optString("tier").ifBlank { row.optString("tier") }.uppercase(Locale.US)
        val rawName = buildCompName(row, traits, units)
        val style = row.optString("levelling").ifBlank { row.optString("style", inferPlaystyle(units)) }
        val rawDiff = row.optString("difficulty")
        val diffNum = rawDiff.toDoubleOrNull()
        val difficulty = when {
            diffNum != null && diffNum < 0.0 -> "Dễ"
            diffNum != null && diffNum <= 0.05 -> "Trung bình"
            diffNum != null -> "Khó"
            rawDiff.isNotBlank() -> rawDiff
            style.contains("9") -> "Khó"
            else -> "Trung bình"
        }
        val carryItems = units.firstOrNull { it.carry }?.items ?: units.first().items

        return Comp(
            id = id,
            name = rawName,
            tier = explicitTier,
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

    private fun extractPosition(
        positionsObj: JSONObject?,
        api: String,
        idx: Int,
        totalUnits: Int
    ): Pair<Int, Int> {
        if (positionsObj != null) {
            val raw = positionsObj.opt(api) ?: positionsObj.opt(normKey(api))
            when (raw) {
                is JSONArray -> {
                    val first = raw.optJSONObject(0)
                    if (first != null) {
                        val cell = first.optInt("cell", -1)
                        if (cell in 0..27) return Pair(cell / 7, cell % 7)
                        if (first.has("row") && first.has("col")) {
                            return Pair(first.optInt("row"), first.optInt("col"))
                        }
                    } else if (raw.length() > 0) {
                        val cell = raw.optInt(0, -1)
                        if (cell in 0..27) return Pair(cell / 7, cell % 7)
                    }
                }
                is JSONObject -> {
                    val cell = raw.optInt("cell", -1)
                    if (cell in 0..27) return Pair(cell / 7, cell % 7)
                    if (raw.has("row") && raw.has("col")) {
                        return Pair(raw.optInt("row"), raw.optInt("col"))
                    }
                    // Frequency map {"0": 100, "27": 850, ...}
                    var bestCell = -1
                    var bestWeight = -1.0
                    val cellKeys = raw.keys()
                    while (cellKeys.hasNext()) {
                        val ck = cellKeys.next()
                        val cIdx = ck.toIntOrNull() ?: continue
                        if (cIdx in 0..27) {
                            val w = raw.optDouble(ck, 0.0)
                            if (w > bestWeight) {
                                bestWeight = w
                                bestCell = cIdx
                            }
                        }
                    }
                    if (bestCell in 0..27) return Pair(bestCell / 7, bestCell % 7)
                }
                is Number -> {
                    val cell = raw.toInt()
                    if (cell in 0..27) return Pair(cell / 7, cell % 7)
                }
            }
        }
        // Fallback: frontline tanks row 0, backline carries row 3
        val half = (totalUnits / 2).coerceAtLeast(1)
        return if (idx < half) Pair(0, (idx + 1).coerceAtMost(6)) else Pair(3, (idx - half).coerceAtMost(6))
    }

    private fun firstDouble(primary: JSONObject, secondary: JSONObject, keys: List<String>, fallback: Double): Double {
        for (k in keys) {
            if (primary.has(k) && !primary.isNull(k)) {
                val v = primary.optDouble(k, Double.NaN)
                if (!v.isNaN()) return v
            }
            if (secondary.has(k) && !secondary.isNull(k)) {
                val v = secondary.optDouble(k, Double.NaN)
                if (!v.isNaN()) return v
            }
        }
        return fallback
    }

    private fun mergeCompDetails(comp: Comp, details: JSONObject): Comp {
        val root = details.optJSONObject("results") ?: details
        val posObj = root.optJSONObject("positions")
            ?: root.optJSONObject("positioning")
            ?: root.optJSONObject("unit_positions")

        val updatedUnits = if (posObj != null) {
            comp.units.mapIndexed { idx, u ->
                val (r, c) = extractPosition(posObj, u.apiName, idx, comp.units.size)
                u.copy(row = r.coerceIn(0, 3), col = c.coerceIn(0, 6))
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
        val nameArr = row.optJSONArray("name")
        if (nameArr != null && nameArr.length() > 0) {
            val parts = ArrayList<String>()
            for (i in 0 until nameArr.length()) {
                val item = nameArr.optJSONObject(i) ?: continue
                val api = item.optString("name")
                val type = item.optString("type")
                if (api.isNotBlank()) {
                    val label = if (type == "trait") traitDisplayName(api) else championDisplayName(api)
                    if (label.isNotBlank()) parts.add(label)
                }
            }
            if (parts.isNotEmpty()) return parts.joinToString(" ")
        }

        val explicit = row.optString("name")
        if (explicit.isNotBlank() && !explicit.startsWith("[") && !explicit.startsWith("{") && !explicit.startsWith("TFT") && !explicit.startsWith("DA_")) {
            return explicit
        }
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

    private fun normKey(raw: String): String =
        raw.replace(Regex("^(DA_|TFT\\d+_|Set\\d+_)"), "")
            .replace(Regex("^\\d+_"), "")
            .replace("Item_", "")
            .replace("Augment_", "")
            .replace(Regex("(?<=[A-Za-z])\\d+$"), "")
            .replace(Regex("[^A-Za-z0-9]"), "")
            .lowercase(Locale.US)

    private fun prettifyApiName(raw: String): String =
        raw.replace(Regex("^(DA_|TFT\\d+_|Set\\d+_)"), "")
            .replace(Regex("^\\d+_"), "")
            .replace("Item_", "")
            .replace("Augment_", "")
            .replace(Regex("(?<=[A-Za-z])\\d+(?=_|$)"), "")
            .replace("_", " ")
            .replace(Regex("^\\d+\\s+"), "")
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
            readTimeout = 25000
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
