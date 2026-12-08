package vn.metatft.coach

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class SettingsActivity : Activity() {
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
            text = "Cài đặt nguồn dữ liệu MetaTFT"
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
            setPadding(dp(14), dp(14), dp(14), dp(24))
        }

        // Language
        body.addView(label("Ngôn ngữ tên tướng / trang bị"))
        val langRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val viBtn = optionChip("Tiếng Việt (vi_vn)", AppPrefs.getLanguage(this) == "vi_vn")
        val enBtn = optionChip("English (en_us)", AppPrefs.getLanguage(this) == "en_us")
        viBtn.setOnClickListener {
            AppPrefs.setLanguage(this, "vi_vn")
            MetaTftRepository.clearCache(this)
            recreate()
        }
        enBtn.setOnClickListener {
            AppPrefs.setLanguage(this, "en_us")
            MetaTftRepository.clearCache(this)
            recreate()
        }
        langRow.addView(viBtn)
        langRow.addSpacer(widthDp = 8)
        langRow.addView(enBtn)
        body.addView(langRow)
        body.addSpacer(heightDp = 16)

        // Queue
        body.addView(label("Chế độ chơi (Queue ID)"))
        val queueRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val rankedBtn = optionChip("Ranked (1100)", AppPrefs.getQueue(this) == "1100")
        val doubleBtn = optionChip("Double Up (1160)", AppPrefs.getQueue(this) == "1160")
        rankedBtn.setOnClickListener {
            AppPrefs.setQueue(this, "1100")
            MetaTftRepository.clearCache(this)
            recreate()
        }
        doubleBtn.setOnClickListener {
            AppPrefs.setQueue(this, "1160")
            MetaTftRepository.clearCache(this)
            recreate()
        }
        queueRow.addView(rankedBtn)
        queueRow.addSpacer(widthDp = 8)
        queueRow.addView(doubleBtn)
        body.addView(queueRow)
        body.addSpacer(heightDp = 16)

        // Rank filter
        body.addView(label("Lọc dữ liệu theo Rank (giống MetaTFT web)"))
        val ranks = listOf(
            "ALL" to "Tất cả",
            "GOLD" to "Vàng+",
            "PLATINUM" to "Bạch Kim+",
            "EMERALD" to "Lục Bảo+",
            "DIAMOND" to "Kim Cương+",
            "MASTER" to "Cao Thủ+"
        )
        val rankScroll = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val rankRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val curRank = AppPrefs.getRank(this)
        for ((rKey, rLabel) in ranks) {
            val btn = optionChip(rLabel, curRank == rKey)
            btn.setOnClickListener {
                AppPrefs.setRank(this, rKey)
                MetaTftRepository.clearCache(this)
                recreate()
            }
            rankRow.addView(btn)
            rankRow.addSpacer(widthDp = 6)
        }
        rankScroll.addView(rankRow)
        body.addView(rankScroll)
        body.addSpacer(heightDp = 16)

        // Custom API Base
        body.addView(label("Custom API Base / Proxy (tùy chọn, để trống nếu dùng mặc định api-hc.metatft.com)"))
        val apiInput = EditText(this).apply {
            setText(AppPrefs.getCustomApiBase(this@SettingsActivity))
            hint = "https://api-hc.metatft.com"
            setHintTextColor(Palette.textDim)
            setTextColor(Palette.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedBg(Palette.cardSoft, dpF(10f), Palette.line, dp(1))
        }
        body.addView(apiInput)
        body.addSpacer(heightDp = 10)

        val saveBtn = TextView(this).apply {
            text = "Lưu cấu hình & Xóa Cache"
            setTextColor(Color.BLACK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(11), dp(12), dp(11))
            background = roundedBg(Palette.gold, dpF(10f))
            setOnClickListener {
                AppPrefs.setCustomApiBase(this@SettingsActivity, apiInput.text.toString())
                MetaTftRepository.clearCache(this@SettingsActivity)
                Toast.makeText(this@SettingsActivity, "Đã lưu & làm mới cache", Toast.LENGTH_SHORT).show()
                startActivity(Intent(this@SettingsActivity, MetaCompsActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_CLEAR_TOP
                })
            }
        }
        body.addView(saveBtn)
        body.addSpacer(heightDp = 12)

        val stopBubbleBtn = TextView(this).apply {
            text = "Tắt Bong Bóng Overlay"
            setTextColor(Palette.red)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedBg(Palette.cardSoft, dpF(10f), Palette.red, dp(1))
            setOnClickListener {
                stopService(Intent(this@SettingsActivity, BubbleService::class.java))
                Toast.makeText(this@SettingsActivity, "Đã tắt bong bóng", Toast.LENGTH_SHORT).show()
            }
        }
        body.addView(stopBubbleBtn)

        scroll.addView(body)
        root.addView(scroll)
        setContentView(root)
    }

    private fun label(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(Palette.textDim)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setPadding(0, 0, 0, dp(6))
    }

    private fun optionChip(text: String, active: Boolean): TextView = TextView(this).apply {
        this.text = text
        setTextColor(if (active) Palette.gold else Palette.textDim)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = roundedBg(
            if (active) Palette.goldSoft else Palette.cardSoft,
            dpF(10f),
            if (active) Palette.gold else Palette.line,
            dp(1)
        )
    }
}
