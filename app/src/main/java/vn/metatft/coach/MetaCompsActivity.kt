package vn.metatft.coach

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MetaCompsActivity : Activity() {
    private lateinit var patchBadge: TextView
    private lateinit var statusText: TextView
    private lateinit var listContainer: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var filterRow: LinearLayout

    private var allComps: List<Comp> = emptyList()
    private var selectedTier: String = "ALL"
    private var sortBy: String = "AVG" // AVG, TOP4, WIN, PICK
    private var searchQuery: String = ""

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
            setPadding(dp(14), dp(12), dp(14), dp(10))
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(this).apply {
            text = "Meta TFT by Nth_573"
            setTextColor(Palette.gold)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = Typeface.DEFAULT_BOLD
        })
        patchBadge = TextView(this).apply {
            text = "Đang kết nối MetaTFT..."
            setTextColor(Palette.textDim)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        }
        titleCol.addView(patchBadge)
        header.addView(titleCol)

        val bubbleBtn = TextView(this).apply {
            text = "Bong bóng"
            setTextColor(Color.BLACK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = roundedBg(Palette.gold, dpF(10f))
            setOnClickListener { startBubbleOverlay() }
        }
        header.addView(bubbleBtn)
        header.addSpacer(widthDp = 8)

        val refreshBtn = TextView(this).apply {
            text = "↻"
            setTextColor(Palette.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            gravity = Gravity.CENTER
            background = roundedBg(Palette.cardSoft, dpF(10f), Palette.line, dp(1))
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            setOnClickListener { loadData(force = true) }
        }
        header.addView(refreshBtn)
        root.addView(header)

        // Search bar
        searchInput = EditText(this).apply {
            hint = "Tìm đội hình, tướng, tộc/hệ..."
            isSingleLine = true
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            setHintTextColor(Palette.textDim)
            setTextColor(Palette.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = roundedBg(Palette.cardSoft, dpF(10f), Palette.line, dp(1))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(12), dp(8), dp(12), dp(6))
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    searchQuery = s?.toString()?.trim().orEmpty()
                    renderComps()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        root.addView(searchInput)

        // Filter & Sort chips
        val filterScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(dp(12), dp(2), dp(12), dp(6))
        }
        filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        filterScroll.addView(filterRow)
        root.addView(filterScroll)
        rebuildFilterChips()

        statusText = TextView(this).apply {
            setTextColor(Palette.textDim)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(14), dp(4), dp(14), dp(6))
            visibility = View.GONE
        }
        root.addView(statusText)

        // Comps ScrollView
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(16))
        }
        scroll.addView(listContainer)
        root.addView(scroll)

        // Bottom Navigation
        root.addView(buildBottomBar("COMPS"))
        setContentView(root)
        loadData(force = false)
    }

    private fun rebuildFilterChips() {
        filterRow.removeAllViews()
        val tiers = listOf("ALL" to "Tất cả", "S" to "Tier S", "A" to "Tier A", "B" to "Tier B", "PINNED" to "★ Đã ghim")
        for ((key, label) in tiers) {
            val active = selectedTier == key
            val chip = makePill(
                this,
                label,
                if (active) Palette.goldSoft else Palette.cardSoft,
                if (active) Palette.gold else Palette.textDim,
                if (active) Palette.gold else Palette.line
            ).apply {
                setOnClickListener {
                    selectedTier = key
                    rebuildFilterChips()
                    renderComps()
                }
            }
            filterRow.addView(chip)
            filterRow.addSpacer(widthDp = 6)
        }

        val sorts = listOf("AVG" to "Top Avg", "TOP4" to "Top 4%", "WIN" to "Win%", "PICK" to "Pick%")
        for ((key, label) in sorts) {
            val active = sortBy == key
            val chip = makePill(
                this,
                label,
                if (active) Palette.blue else Palette.card,
                if (active) Color.WHITE else Palette.textDim,
                Palette.line
            ).apply {
                setOnClickListener {
                    sortBy = key
                    rebuildFilterChips()
                    renderComps()
                }
            }
            filterRow.addView(chip)
            filterRow.addSpacer(widthDp = 6)
        }
    }

    private fun loadData(force: Boolean) {
        statusText.visibility = View.VISIBLE
        statusText.text = "Đang tải dữ liệu đội hình từ MetaTFT..."
        MetaTftRepository.loadAll(this, force) { result ->
            result.onSuccess { snap ->
                allComps = snap.comps
                patchBadge.text = "MetaTFT (${AppPrefs.getRank(this)}) • ${snap.patch} • ${snap.comps.size} đội hình"
                statusText.visibility = View.GONE
                renderComps()
            }.onFailure { err ->
                statusText.visibility = View.VISIBLE
                statusText.text = "Lỗi tải MetaTFT: ${err.message ?: "Kiểm tra kết nối mạng"}"
            }
        }
    }

    private fun renderComps() {
        listContainer.removeAllViews()
        val pinnedIds = AppPrefs.getPinnedIds(this)
        val filtered = allComps.filter { comp ->
            val tierOk = when (selectedTier) {
                "ALL" -> true
                "PINNED" -> pinnedIds.contains(comp.id)
                else -> comp.tier.equals(selectedTier, ignoreCase = true)
            }
            val q = foldText(searchQuery)
            val searchOk = q.isBlank() ||
                foldText(comp.name).contains(q) ||
                comp.units.any { foldText(it.name).contains(q) || foldText(it.apiName).contains(q) } ||
                comp.traits.any { foldText(it.name).contains(q) }
            tierOk && searchOk
        }

        val sorted = when (sortBy) {
            "TOP4" -> filtered.sortedByDescending { it.top4Rate }
            "WIN" -> filtered.sortedByDescending { it.winRate }
            "PICK" -> filtered.sortedByDescending { it.pickRate }
            else -> filtered.sortedBy { it.avgPlace }
        }

        if (sorted.isEmpty()) {
            listContainer.addView(TextView(this).apply {
                text = "Không có đội hình nào phù hợp bộ lọc."
                setTextColor(Palette.textDim)
                setPadding(dp(16), dp(24), dp(16), dp(24))
                gravity = Gravity.CENTER
            })
            return
        }

        for (comp in sorted) {
            listContainer.addView(
                CompCardView(
                    context = this,
                    comp = comp,
                    onOpenDetail = { selected ->
                        val intent = Intent(this, CompDetailActivity::class.java)
                        intent.putExtra(CompDetailActivity.EXTRA_COMP_ID, selected.id)
                        startActivity(intent)
                    },
                    onPinChanged = { _, _ ->
                        if (selectedTier == "PINNED") renderComps()
                    }
                )
            )
        }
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
        val svc = Intent(this, BubbleService::class.java)
        startForegroundService(svc)
        Toast.makeText(this, "Đã bật bong bóng MetaTFT", Toast.LENGTH_SHORT).show()
    }

    private fun foldText(input: String): String {
        val norm = java.text.Normalizer.normalize(input, java.text.Normalizer.Form.NFD)
        return norm.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace("đ", "d")
            .replace("Đ", "D")
            .lowercase()
            .trim()
    }

    private fun buildBottomBar(activeTab: String): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Palette.bgTop)
            setPadding(dp(8), dp(8), dp(8), dp(10))
        }
        val tabs = listOf(
            Triple("COMPS", "Meta Comps", MetaCompsActivity::class.java),
            Triple("TIER", "Tier List", TierListActivity::class.java),
            Triple("AUG", "Lõi", AugmentsActivity::class.java),
            Triple("SETTINGS", "Cài đặt", SettingsActivity::class.java)
        )
        for ((key, label, cls) in tabs) {
            val active = activeTab == key
            val btn = TextView(this).apply {
                text = label
                setTextColor(if (active) Palette.gold else Palette.textDim)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = if (active) roundedBg(Palette.goldSoft, dpF(10f)) else null
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    if (!active) {
                        startActivity(Intent(this@MetaCompsActivity, cls))
                    }
                }
            }
            bar.addView(btn)
        }
        return bar
    }
}
