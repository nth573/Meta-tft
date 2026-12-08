package vn.metatft.coach

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class TierListActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Palette.bgTop

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.bg)
        }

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
            text = "MetaTFT Tier List"
            setTextColor(Palette.gold)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(header)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(24))
        }

        val comps = MetaTftRepository.currentSnapshot()?.comps.orEmpty()
        for (tier in listOf("S", "A", "B", "C")) {
            val group = comps.filter { it.tier.equals(tier, ignoreCase = true) }
            if (group.isEmpty()) continue

            val tierHeader = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            tierHeader.addView(makePill(this, "Tier $tier", Palette.tierColor(tier), Color.BLACK))
            tierHeader.addSpacer(widthDp = 8)
            tierHeader.addView(TextView(this).apply {
                text = "${group.size} đội hình"
                setTextColor(Palette.textDim)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            })
            body.addView(tierHeader)

            for (comp in group) {
                body.addView(
                    CompCardView(
                        context = this,
                        comp = comp,
                        onOpenDetail = { selected ->
                            startActivity(Intent(this, CompDetailActivity::class.java).putExtra(CompDetailActivity.EXTRA_COMP_ID, selected.id))
                        },
                        onPinChanged = { _, _ -> }
                    )
                )
            }
        }

        if (comps.isEmpty()) {
            body.addView(TextView(this).apply {
                text = "Chưa có dữ liệu. Hãy quay lại màn hình Meta Comps để tải dữ liệu."
                setTextColor(Palette.textDim)
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(32), dp(16), dp(32))
            })
        }

        scroll.addView(body)
        root.addView(scroll)
        setContentView(root)
    }
}
