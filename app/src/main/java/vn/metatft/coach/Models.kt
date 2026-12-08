package vn.metatft.coach

data class TftUnit(
    val apiName: String,
    val name: String,
    val cost: Int,
    val row: Int,
    val col: Int,
    val items: List<String> = emptyList(),
    val stars: Int = 2,
    val carry: Boolean = false
)

data class TraitCount(
    val apiName: String,
    val name: String,
    val count: Int,
    val style: Int = 1
)

data class StageTip(
    val stage: String,
    val text: String
)

data class AugmentStat(
    val apiName: String,
    val name: String,
    val tier: String,
    val avgPlace: Double,
    val winRate: Double,
    val pickRate: Double,
    val iconUrl: String
)

data class EarlyBoard(
    val level: Int,
    val units: List<String>,
    val avgPlace: Double
)

data class Comp(
    val id: String,
    val name: String,
    val tier: String,
    val style: String,
    val difficulty: String,
    val avgPlace: Double,
    val winRate: Double,
    val top4Rate: Double,
    val pickRate: Double,
    val units: List<TftUnit>,
    val traits: List<TraitCount>,
    val carryItems: List<String>,
    val stages: List<StageTip>,
    val earlyBoards: List<EarlyBoard> = emptyList(),
    val recommendedAugments: List<String> = emptyList(),
    val patch: String,
    val setNumber: Int
) {
    val carry: TftUnit?
        get() = units.firstOrNull { it.carry } ?: units.maxByOrNull { it.items.size * 10 + it.cost }
}

data class LookupEntry(
    val apiName: String,
    val name: String,
    val cost: Int = 1,
    val iconUrl: String = "",
    val tier: Int = 1
)

data class MetaSnapshot(
    val comps: List<Comp>,
    val augments: List<AugmentStat>,
    val patch: String,
    val setNumber: Int,
    val source: String,
    val warning: String = ""
)
