package vn.metatft.coach

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.text.Editable
import android.text.TextWatcher

class AugmentsActivity : Activity() {
    private lateinit var listContainer: LinearLayout
    private var allAugments: List<AugmentStat> = emptyList()
    private var query = ""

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
            text = "MetaTFT Augments (Lõi Công Nghệ)"
            setTextColor(Palette.gold)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(header)

        val search = EditText(this).apply {
            hint = "Tìm lõi công nghệ..."
            setHintTextColor(Palette.textDim)
            setTextColor(Palette.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = roundedBg(Palette.cardSoft, dpF(10f), Palette.line, dp(1))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(12), dp(8), dp(12), dp(8)) }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    query = s?.toString()?.trim().orEmpty()
                    render()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        root.addView(search)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(24))
        }
        scroll.addView(listContainer)
        root.addView(scroll)
        setContentView(root)

        allAugments = MetaTftRepository.currentSnapshot()?.augments.orEmpty()
        render()
    }

    private fun render() {
        listContainer.removeAllViews()
        val filtered = allAugments.filter {
            query.isBlank() || it.name.contains(query, ignoreCase = true)
        }
        if (filtered.isEmpty()) {
            listContainer.addView(TextView(this).apply {
                text = "Không có dữ liệu Lõi hoặc đang tải từ MetaTFT."
                setTextColor(Palette.textDim)
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(24), dp(16), dp(24))
            })
            return
        }

        for (aug in filtered.take(150)) {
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
                background = roundedBg(Palette.cardSoft, dpF(8f))
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            }
            ImageStore.load(this, aug.iconUrl) { bmp ->
                if (bmp != null) icon.setImageBitmap(bmp)
            }
            row.addView(icon)
            row.addSpacer(widthDp = 10)

            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            info.addView(TextView(this).apply {
                text = aug.name
                setTextColor(Palette.text)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
            })
            info.addView(TextView(this).apply {
                text = "Avg #${String.format("%.2f", aug.avgPlace)} • Win ${String.format("%.1f%%", aug.winRate)}"
                setTextColor(Palette.textDim)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            })
            row.addView(info)
            row.addView(makePill(this, aug.tier, Palette.tierColor(aug.tier), Color.BLACK))
            listContainer.addView(row)
        }
    }
}
