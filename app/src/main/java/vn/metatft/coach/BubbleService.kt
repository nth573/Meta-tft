package vn.metatft.coach

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Build
import android.os.IBinder
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs

class BubbleService : Service() {
    companion object {
        private const val CHANNEL_ID = "metatft_overlay"
        private const val NOTIF_ID = 1001
    }

    private lateinit var wm: WindowManager
    private var bubbleView: View? = null
    private var panelView: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        startForeground(NOTIF_ID, buildNotification())
        showBubble()
    }

    override fun onDestroy() {
        super.onDestroy()
        bubbleView?.let { wm.removeView(it) }
        panelView?.let { wm.removeView(it) }
        bubbleView = null
        panelView = null
    }

    private fun buildNotification(): Notification {
        val mgr = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(CHANNEL_ID, "MetaTFT Overlay", NotificationManager.IMPORTANCE_LOW)
        mgr.createNotificationChannel(channel)

        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MetaCompsActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("MetaTFT Coach Overlay")
            .setContentText("Bong bóng đội hình MetaTFT đang chạy")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(openApp)
            .build()
    }

    private fun showBubble() {
        val size = dp(48)
        val view = TextView(this).apply {
            text = "MT"
            setTextColor(Color.BLACK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = roundedBg(Palette.gold, dpF(24f), Color.WHITE, dp(2))
        }

        val params = WindowManager.LayoutParams(
            size,
            size,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(140)
        }

        var downX = 0f
        var downY = 0f
        var initX = 0
        var initY = 0
        var moved = false

        view.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    initX = params.x
                    initY = params.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - downX).toInt()
                    val dy = (ev.rawY - downY).toInt()
                    if (abs(dx) > 8 || abs(dy) > 8) moved = true
                    params.x = initX + dx
                    params.y = initY + dy
                    wm.updateViewLayout(view, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) togglePanel()
                    true
                }
                else -> false
            }
        }

        bubbleView = view
        bubbleParams = params
        wm.addView(view, params)
    }

    private fun togglePanel() {
        if (panelView != null) {
            wm.removeView(panelView)
            panelView = null
            return
        }

        val all = MetaTftRepository.currentSnapshot()?.comps.orEmpty()
        val pinnedIds = AppPrefs.getPinnedIds(this)
        val compsToShow = all.filter { pinnedIds.contains(it.id) }.ifEmpty { all.take(5) }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(12))
            background = roundedBg(Color.parseColor("#EE070C18"), dpF(14f), Palette.gold, dp(1))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topBar.addView(TextView(this).apply {
            text = if (pinnedIds.isNotEmpty()) "★ Đội Hình Đã Ghim (MetaTFT)" else "Top MetaTFT Comps"
            setTextColor(Palette.gold)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        topBar.addView(TextView(this).apply {
            text = "✕"
            setTextColor(Palette.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setPadding(dp(8), dp(2), dp(8), dp(2))
            setOnClickListener { togglePanel() }
        })
        container.addView(topBar)
        container.addSpacer(heightDp = 8)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(340)
            )
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        if (compsToShow.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "Mở app MetaTFT Coach để tải dữ liệu đội hình trước."
                setTextColor(Palette.textDim)
                setPadding(dp(8), dp(16), dp(8), dp(16))
            })
        } else {
            for (c in compsToShow) {
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    background = roundedBg(Palette.card, dpF(10f), Palette.line, dp(1))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(8) }
                }
                card.addView(TextView(this).apply {
                    text = "[${c.tier}] ${c.name} • Avg #${String.format("%.2f", c.avgPlace)}"
                    setTextColor(Palette.text)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = Typeface.DEFAULT_BOLD
                })
                card.addSpacer(heightDp = 6)

                val board = HexBoardView(this, dp(34)).apply { bindUnits(c.units) }
                card.addView(HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(board)
                })
                list.addView(card)
            }
        }

        scroll.addView(list)
        container.addView(scroll)

        val panelW = (resources.displayMetrics.widthPixels * 0.88f).toInt()
        val params = WindowManager.LayoutParams(
            panelW,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        panelView = container
        wm.addView(container, params)
    }
}
