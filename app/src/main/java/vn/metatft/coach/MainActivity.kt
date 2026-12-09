package vn.metatft.coach

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.webkit.WebView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.net.URLEncoder

class MainActivity : Activity() {
    companion object {
        private const val PREF = "metatft_player_pref"
        private const val KEY_PLAYER_URL = "player_url"
        private const val KEY_RIOT_ID = "riot_id"
        private const val KEY_REGION = "region"
        private const val REQ_NOTIF_ON_START = 5701
        private const val REQ_NOTIF_FOR_SCAN = 5702
    }

    private lateinit var webView: WebView
    private lateinit var progressBar: ProgressBar
    private val navButtons = LinkedHashMap<String, TextView>()
    private var currentTabKey = "COMPS"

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
            setPadding(dp(10), dp(10), dp(10), dp(10))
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8), 0, dp(6), 0)
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        header.addView(title)

        val bubbleBtn = TextView(this).apply {
            text = "Bong bóng"
            setTextColor(Color.BLACK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = roundedBg(Palette.gold, dpF(10f))
            setOnClickListener { startBubbleOverlay() }
        }
        header.addView(bubbleBtn)

        val scanBtn = TextView(this).apply {
            text = "Quét Lõi"
            setTextColor(Palette.gold)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(9), dp(7), dp(9), dp(7))
            background = roundedBg(Palette.cardSoft, dpF(10f), Palette.gold, dp(1))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
            setOnClickListener { startAugmentScanner() }
        }
        header.addView(scanBtn)

        val reloadBtn = TextView(this).apply {
            text = "↻"
            setTextColor(Palette.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            gravity = Gravity.CENTER
            background = roundedBg(Palette.cardSoft, dpF(10f), Palette.line, dp(1))
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginStart = dp(6) }
            setOnClickListener {
                if (currentTabKey == "PLAYER") {
                    askRiotIdDialog()
                } else {
                    webView.reload()
                }
            }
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
            setPadding(dp(4), dp(8), dp(4), dp(10))
        }
        val tabs = listOf(
            Triple("COMPS", "Đội Hình", "https://www.metatft.com/comps"),
            Triple("AUG", "Lõi", "https://www.metatft.com/augments"),
            Triple("UNITS", "Tướng & Đồ", "https://www.metatft.com/units"),
            Triple("PLAYER", "Bảng Điểm", "PLAYER")
        )
        for ((key, label, target) in tabs) {
            val btn = TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(8), dp(4), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    if (key == "PLAYER") {
                        openPlayerTab()
                    } else {
                        openTab(key, target)
                    }
                }
            }
            navButtons[key] = btn
            bottomBar.addView(btn)
        }
        root.addView(bottomBar)

        setContentView(root)
        openTab("COMPS", "https://www.metatft.com/comps")
        requestNotificationIfNeeded(REQ_NOTIF_ON_START)
    }

    private fun hasNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestNotificationIfNeeded(reqCode: Int): Boolean {
        if (hasNotificationPermission()) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), reqCode)
        }
        return false
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_NOTIF_FOR_SCAN) {
            if (hasNotificationPermission()) {
                startActivity(Intent(this, AugmentPermissionActivity::class.java))
            } else {
                Toast.makeText(
                    this,
                    "Hãy bật quyền Thông báo để thấy thanh trạng thái Quét Lõi",
                    Toast.LENGTH_LONG
                ).show()
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                }
                startActivity(intent)
            }
        }
    }

    private fun openTab(key: String, url: String) {
        currentTabKey = key
        for ((k, btn) in navButtons) {
            val active = k == key
            btn.setTextColor(if (active) Palette.gold else Palette.textDim)
            btn.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            btn.background = if (active) roundedBg(Palette.goldSoft, dpF(10f)) else null
        }
        webView.loadUrl(url)
    }

    private fun openPlayerTab() {
        val prefs = getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val savedUrl = prefs.getString(KEY_PLAYER_URL, "") ?: ""
        if (savedUrl.isBlank()) {
            askRiotIdDialog()
        } else {
            openTab("PLAYER", savedUrl)
        }
    }

    private fun askRiotIdDialog() {
        val prefs = getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val oldId = prefs.getString(KEY_RIOT_ID, "") ?: ""
        val oldRegion = prefs.getString(KEY_REGION, "vn2") ?: "vn2"

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(6))
        }
        val idInput = EditText(this).apply {
            hint = "Nhập Riot ID (vd: TenBan#VN2)"
            setText(oldId)
            isSingleLine = true
        }
        val regionInput = EditText(this).apply {
            hint = "Máy chủ (mặc định: vn2, na1, kr, sea, sg2)"
            setText(oldRegion)
            isSingleLine = true
        }
        box.addView(idInput)
        box.addView(regionInput)

        AlertDialog.Builder(this)
            .setTitle("Theo dõi Bảng Điểm MetaTFT")
            .setMessage("Nhập Riot ID để xem LP, lịch sử đấu & điểm từng trận (bấm nút ↻ khi đang ở tab Bảng Điểm để đổi ID khác):")
            .setView(box)
            .setPositiveButton("Xem Bảng Điểm") { _, _ ->
                val rawId = idInput.text.toString().trim()
                val region = regionInput.text.toString().trim().lowercase().ifBlank { "vn2" }
                val parts = rawId.split("#")
                if (parts.size != 2 || parts[0].isBlank() || parts[1].isBlank()) {
                    Toast.makeText(this, "Vui lòng nhập đúng định dạng Tên#Tag", Toast.LENGTH_SHORT).show()
                    openTab("PLAYER", "https://www.metatft.com/player")
                } else {
                    val encodedName = URLEncoder.encode(parts[0].trim(), "UTF-8").replace("+", "%20")
                    val tag = URLEncoder.encode(parts[1].trim(), "UTF-8").replace("+", "%20")
                    val url = "https://www.metatft.com/player/$region/$encodedName-$tag"
                    prefs.edit()
                        .putString(KEY_RIOT_ID, rawId)
                        .putString(KEY_REGION, region)
                        .putString(KEY_PLAYER_URL, url)
                        .apply()
                    openTab("PLAYER", url)
                }
            }
            .setNegativeButton("Mở trang tìm kiếm") { _, _ ->
                openTab("PLAYER", "https://www.metatft.com/player")
            }
            .show()
    }

    private fun startAugmentScanner() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Vui lòng cấp quyền hiển thị trên ứng dụng khác trước", Toast.LENGTH_LONG).show()
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
            return
        }
        if (!requestNotificationIfNeeded(REQ_NOTIF_FOR_SCAN)) {
            return
        }
        startActivity(Intent(this, AugmentPermissionActivity::class.java))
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
        requestNotificationIfNeeded(REQ_NOTIF_ON_START)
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
