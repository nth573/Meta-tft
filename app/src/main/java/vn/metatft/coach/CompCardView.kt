package vn.metatft.coach

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class CompCardView(
    context: Context,
    private val comp: Comp,
    private val onOpenDetail: (Comp) -> Unit,
    private val onPinChanged: (Comp, Boolean) -> Unit
) : LinearLayout(context) {

    init {
        orientation = VERTICAL
        setPadding(context.dp(12), context.dp(12), context.dp(12), context.dp(12))
        background = roundedBg(Palette.card, context.dpF(14f), Palette.line, context.dp(1))
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = context.dp(10)
        }

        // Top row: Tier badge + Comp Name + Pin button
        val topRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val tierBadge = TextView(context).apply {
            text = comp.tier
            setTextColor(Color.BLACK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = roundedBg(Palette.tierColor(comp.tier), context.dpF(8f))
            layoutParams = LayoutParams(context.dp(28), context.dp(28))
        }
        topRow.addView(tierBadge)
        topRow.addSpacer(widthDp = 10)

        val titleCol = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(context).apply {
            text = comp.name
            setTextColor(Palette.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
        })
        titleCol.addView(TextView(context).apply {
            text = "${comp.style} • ${comp.difficulty}"
            setTextColor(Palette.textDim)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        })
        topRow.addView(titleCol)

        var pinned = AppPrefs.getPinnedIds(context).contains(comp.id)
        val pinBtn = TextView(context).apply {
            text = if (pinned) "★ Đã ghim" else "☆ Ghim"
            setTextColor(if (pinned) Palette.gold else Palette.textDim)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(context.dp(8), context.dp(4), context.dp(8), context.dp(4))
            background = roundedBg(
                if (pinned) Palette.goldSoft else Palette.cardSoft,
                context.dpF(8f),
                if (pinned) Palette.gold else Palette.line,
                context.dp(1)
            )
            setOnClickListener {
                pinned = AppPrefs.togglePinned(context, comp.id)
                text = if (pinned) "★ Đã ghim" else "☆ Ghim"
                setTextColor(if (pinned) Palette.gold else Palette.textDim)
                background = roundedBg(
                    if (pinned) Palette.goldSoft else Palette.cardSoft,
                    context.dpF(8f),
                    if (pinned) Palette.gold else Palette.line,
                    context.dp(1)
                )
                onPinChanged(comp, pinned)
            }
        }
        topRow.addView(pinBtn)
        addView(topRow)
        addSpacer(heightDp = 8)

        // Stats row: Avg Place, Top 4%, Win%, Pick%
        val statsRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statsRow.addView(makeStatChip("Avg #${String.format("%.2f", comp.avgPlace)}", Palette.gold))
        statsRow.addSpacer(widthDp = 6)
        statsRow.addView(makeStatChip("Top4 ${String.format("%.1f%%", comp.top4Rate)}", Palette.green))
        statsRow.addSpacer(widthDp = 6)
        statsRow.addView(makeStatChip("Win ${String.format("%.1f%%", comp.winRate)}", Palette.blue))
        statsRow.addSpacer(widthDp = 6)
        statsRow.addView(makeStatChip("Pick ${String.format("%.2f", comp.pickRate)}", Palette.textDim))
        addView(statsRow)
        addSpacer(heightDp = 8)

        // Units horizontal strip
        val unitScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
        }
        val unitRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for (u in comp.units.take(9)) {
            unitRow.addView(buildUnitBadge(u))
            unitRow.addSpacer(widthDp = 6)
        }
        unitScroll.addView(unitRow)
        addView(unitScroll)
        addSpacer(heightDp = 8)

        // Footer actions: Traits summary + Copy Code
        val bottomRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val traitSummary = TextView(context).apply {
            text = comp.traits.take(4).joinToString(" • ") { "${it.count} ${it.name}" }
            setTextColor(Palette.textDim)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        bottomRow.addView(traitSummary)

        val copyBtn = TextView(context).apply {
            text = "Copy Mã"
            setTextColor(Palette.gold)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(context.dp(10), context.dp(5), context.dp(10), context.dp(5))
            background = roundedBg(Palette.goldSoft, context.dpF(8f), Palette.gold, context.dp(1))
            setOnClickListener {
                TeamCode.build(context, comp) { code ->
                    if (code.isNotBlank()) {
                        copyToClipboard(context, "TFT Team Code", code, "Đã copy mã đội hình: $code")
                    } else {
                        Toast.makeText(context, "Không tạo được mã cho mùa này", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        bottomRow.addView(copyBtn)
        addView(bottomRow)

        setOnClickListener { onOpenDetail(comp) }
    }

    private fun makeStatChip(label: String, color: Int): TextView = TextView(context).apply {
        text = label
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setPadding(context.dp(7), context.dp(3), context.dp(7), context.dp(3))
        background = roundedBg(Palette.cardSoft, context.dpF(6f))
    }

    private fun buildUnitBadge(u: TftUnit): LinearLayout {
        return LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL

            val avatar = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setPadding(context.dp(2), context.dp(2), context.dp(2), context.dp(2))
                background = roundedBg(Palette.cardSoft, context.dpF(8f), Palette.costColor(u.cost), context.dp(2))
                layoutParams = LayoutParams(context.dp(42), context.dp(42))
            }
            ImageStore.load(context, MetaTftRepository.championIconUrl(u.apiName)) { bmp ->
                if (bmp != null) avatar.setImageBitmap(bmp)
            }
            addView(avatar)

            if (u.items.isNotEmpty()) {
                val itemsRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER
                    layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                        topMargin = context.dp(2)
                    }
                }
                for (itemApi in u.items.take(3)) {
                    val iv = ImageView(context).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        layoutParams = LayoutParams(context.dp(13), context.dp(13)).apply {
                            marginEnd = context.dp(1)
                        }
                    }
                    ImageStore.load(context, MetaTftRepository.itemIconUrl(itemApi)) { bmp ->
                        if (bmp != null) iv.setImageBitmap(bmp)
                    }
                    itemsRow.addView(iv)
                }
                addView(itemsRow)
            }

            addView(TextView(context).apply {
                text = u.name.take(7)
                setTextColor(if (u.carry) Palette.gold else Palette.textDim)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                maxLines = 1
            })
        }
    }
}
