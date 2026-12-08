package vn.metatft.coach

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.webkit.WebView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var webView: WebView
    private lateinit var progressBar: ProgressBar
    private val navButtons = LinkedHashMap<String, TextView>()
    private var currentTabUrl = "https://www.metatft.com/comps"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Palette.bgTop

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.bg)
        }

        // Top Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Palette.bgTop)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        val backBtn = TextView(this).apply {
            text = "←"
            setTextColor(Palette.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            gravity = Gravity.CENTER
            background = roundedBg(Palette.cardSoft, dpF(10f), Palette.line, dp(1))
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            setOnClickListener {
                if (webView.canGoBack()) webView.goBack()
            }
        }
        header.addView(backBtn)

        val title = TextView(this).apply {
            text = "Meta TFT by Nth_573"
            setTextColor(Palette.gold)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        header.addView(title)

        val bubbleBtn = TextView(this).apply {
            text = "Bong bóng"
            setTextColor(Color.BLACK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = roundedBg(Palette.gold, dpF(10f))
            setOnClickListener { startBubbleOverlay() }
        }
        header.addView(bubbleBtn)

        val reloadBtn = TextView(this).apply {
            text = "↻"
            setTextColor(Palette.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            gravity = Gravity.CENTER
            background = roundedBg(Palette.cardSoft, dpF(10f), Palette.line, dp(1))
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginStart = dp(8) }
            setOnClickListener { webView.reload() }
        }
        header.addView(reloadBtn)
        root.addView(header)

        // Progress bar
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(3))
        }
        root.addView(progressBar)

        // WebView
        webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        MetaWebHelper.configure(this, webView, progressBar)
        root.addView(webView)

        // Bottom Navigation
        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Palette.bgTop)
            setPadding(dp(6), dp(8), dp(6), dp(10))
        }
        val tabs = listOf(
            "https://www.metatft.com/comps" to "Đội Hình",
            "https://www.metatft.com/augments" to "Lõi",
            "https://www.metatft.com/units" to "Tướng & Đồ",
            "https://www.metatft.com/explorer" to "Tra Cứu"
        )
        for ((url, label) in tabs) {
            val btn = TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(8), dp(6), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { openTab(url) }
            }
            navButtons[url] = btn
            bottomBar.addView(btn)
        }
        root.addView(bottomBar)

        setContentView(root)
        openTab(currentTabUrl)
    }

    private fun openTab(url: String) {
        currentTabUrl = url
        for ((u, btn) in navButtons) {
            val active = u == url
            btn.setTextColor(if (active) Palette.gold else Palette.textDim)
            btn.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            btn.background = if (active) roundedBg(Palette.goldSoft, dpF(10f)) else null
        }
        webView.loadUrl(url)
    }

    private fun startBubbleOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Vui lòng cấp quyền hiển thị trên ứng dụng khác", Toast.LENGTH_LONG).show()
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
            return
        }
        startForegroundService(Intent(this, BubbleService::class.java))
        Toast.makeText(this, "Đã bật bong bóng MetaTFT", Toast.LENGTH_SHORT).show()
    }

    override fun onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }
}
