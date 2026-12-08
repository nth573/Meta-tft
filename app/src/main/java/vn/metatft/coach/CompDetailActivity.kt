package vn.metatft.coach

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class CompDetailActivity : Activity() {
    companion object {
        const val EXTRA_COMP_ID = "comp_id"
    }

    private lateinit var boardContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Palette.bgTop

        val compId = intent.getStringExtra(EXTRA_COMP_ID).orEmpty()
        val comp = MetaTftRepository.currentSnapshot()?.comps?.firstOrNull { it.id == compId }

        if (comp == null) {
            Toast.makeText(this, "Không tìm thấy đội hình", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.bg)
        }

        // Top Bar
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Palette.bgTop)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        header.addView(TextView(this).apply {
            text = "←"
            setTextColor(Palette.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setPadding(dp(8), dp(4), dp(12), dp(4))
            setOnClickListener { finish() }
        })
        header.addView(TextView(this).apply {
            text = comp.name
            setTextColor(Palette.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(makePill(this, "Tier ${comp.tier}", Palette.tierColor(comp.tier), Color.BLACK))
        root.addView(header)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(24))
        }

        // Stats Card
        val statsCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedBg(Palette.card, dpF(12f), Palette.line, dp(1))
        }
        statsCard.addView(metricCol("Avg Place", "#${String.format("%.2f", comp.avgPlace)}", Palette.gold))
        statsCard.addView(metricCol("Top 4", "${String.format("%.1f%%", comp.top4Rate)}", Palette.green))
        statsCard.addView(metricCol("Win Rate", "${String.format("%.1f%%", comp.winRate)}", Palette.blue))
        statsCard.addView(metricCol("Lối chơi", comp.style, Palette.text))
        body.addView(statsCard)
        body.addSpacer(heightDp = 12)

        // Action Buttons (Copy Team Code + Pin to Bubble)
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val copyBtn = TextView(this).apply {
            text = "Copy Mã Đội Hình"
            setTextColor(Color.BLACK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedBg(Palette.gold, dpF(10f))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                TeamCode.build(this@CompDetailActivity, comp) { code ->
                    if (code.isNotBlank()) {
                        copyToClipboard(this@CompDetailActivity, "TFT Code", code, "Đã copy mã: $code")
                    } else {
                        Toast.makeText(this@CompDetailActivity, "Chưa có mã cho mùa này", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        actions.addView(copyBtn)
        actions.addSpacer(widthDp = 8)

        var pinned = AppPrefs.getPinnedIds(this).contains(comp.id)
        val pinBtn = TextView(this).apply {
            text = if (pinned) "★ Đã ghim Overlay" else "☆ Ghim Overlay"
            setTextColor(if (pinned) Palette.gold else Palette.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedBg(Palette.cardSoft, dpF(10f), Palette.line, dp(1))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                pinned = AppPrefs.togglePinned(this@CompDetailActivity, comp.id)
                text = if (pinned) "★ Đã ghim Overlay" else "☆ Ghim Overlay"
                setTextColor(if (pinned) Palette.gold else Palette.text)
            }
        }
        actions.addView(pinBtn)
        body.addView(actions)
        body.addSpacer(heightDp = 14)

        // Positioning Hex Board
        body.addView(sectionTitle("Vị Trí Xếp Bài (MetaTFT)"))
        boardContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(10), dp(8), dp(10))
            background = roundedBg(Palette.card, dpF(12f), Palette.line, dp(1))
        }
        val tileW = ((resources.displayMetrics.widthPixels - dp(56)) / 7.8f).toInt().coerceIn(dp(34), dp(52))
        val hexBoard = HexBoardView(this, tileW).apply { bindUnits(comp.units) }
        val boardScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(hexBoard)
        }
        boardContainer.addView(boardScroll)
        body.addView(boardContainer)
        body.addSpacer(heightDp = 14)

        // Traits
        if (comp.traits.isNotEmpty()) {
            body.addView(sectionTitle("Tộc / Hệ Kích Hoạt"))
            val traitScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val traitRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (t in comp.traits) {
                traitRow.addView(makePill(this, "${t.count} ${t.name}", Palette.cardSoft, Palette.text, Palette.line))
                traitRow.addSpacer(widthDp = 6)
            }
            traitScroll.addView(traitRow)
            body.addView(traitScroll)
            body.addSpacer(heightDp = 14)
        }

        // Carry & Units Items
        body.addView(sectionTitle("Trang Bị Chuẩn Từng Tướng"))
        for (u in comp.units.sortedByDescending { it.items.size * 10 + it.cost }) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = roundedBg(Palette.card, dpF(10f), Palette.line, dp(1))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
            }
            val icon = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = roundedBg(Palette.cardSoft, dpF(8f), Palette.costColor(u.cost), dp(2))
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
            }
            ImageStore.load(this, MetaTftRepository.championIconUrl(u.apiName)) { bmp ->
                if (bmp != null) icon.setImageBitmap(bmp)
            }
            row.addView(icon)
            row.addSpacer(widthDp = 10)

            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            info.addView(TextView(this).apply {
                text = "${u.name} (${u.cost} vàng)"
                setTextColor(if (u.carry) Palette.gold else Palette.text)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
            })
            if (u.items.isNotEmpty()) {
                info.addView(TextView(this).apply {
                    text = u.items.joinToString(" + ") { MetaTftRepository.itemDisplayName(it) }
                    setTextColor(Palette.textDim)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                })
            }
            row.addView(info)

            for (itemApi in u.items.take(3)) {
                val iv = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginStart = dp(4) }
                }
                ImageStore.load(this, MetaTftRepository.itemIconUrl(itemApi)) { bmp ->
                    if (bmp != null) iv.setImageBitmap(bmp)
                }
                row.addView(iv)
            }
            body.addView(row)
        }
        body.addSpacer(heightDp = 10)

        // Stage guide
        body.addView(sectionTitle("Hướng Dẫn Lên Cấp & Vận Hành"))
        for (s in comp.stages) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = roundedBg(Palette.card, dpF(10f), Palette.line, dp(1))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
            }
            card.addView(TextView(this).apply {
                text = s.stage
                setTextColor(Palette.gold)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
            })
            card.addView(TextView(this).apply {
                text = s.text
                setTextColor(Palette.text)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            })
            body.addView(card)
        }

        scroll.addView(body)
        root.addView(scroll)
        setContentView(root)

        // Fetch fresh positioning if available
        MetaTftRepository.loadCompDetail(this, comp) { res ->
            res.onSuccess { detailed ->
                hexBoard.bindUnits(detailed.units)
            }
        }
    }

    private fun metricCol(label: String, value: String, color: Int): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(context).apply {
                text = value
                setTextColor(color)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.DEFAULT_BOLD
            })
            addView(TextView(context).apply {
                text = label
                setTextColor(Palette.textDim)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            })
        }

    private fun sectionTitle(title: String): TextView = TextView(this).apply {
        text = title
        setTextColor(Palette.text)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = Typeface.DEFAULT_BOLD
        setPadding(0, 0, 0, dp(6))
    }
}
