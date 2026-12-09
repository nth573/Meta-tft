package vn.metatft.coach

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt

class AugmentScanService : Service() {
    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"
        private const val CHANNEL_ID = "metatft_augment_scan_v2"
        private const val NOTIF_ID = 1002
        private const val ACTION_STOP = "vn.metatft.coach.STOP_SCAN"
        private const val ACTION_CALIBRATE = "vn.metatft.coach.CALIBRATE_SCAN"
        private const val ACTION_TEST_SCAN = "vn.metatft.coach.TEST_SCAN"
        private const val CAL_PREF = "metatft_augment_cal"

        private const val DEFAULT_SLOT_Y = 0.339f
        private const val DEFAULT_BOX_RATIO = 0.143f
    }

    private data class ScanLayout(
        val slotsX: FloatArray,
        val slotsY: FloatArray,
        val boxRatio: Float
    )

    private lateinit var wm: WindowManager
    private val main = Handler(Looper.getMainLooper())
    private var workerThread: HandlerThread? = null
    private var worker: Handler? = null

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var capW = 0
    private var capH = 0

    private val badges = arrayOfNulls<TextView>(3)
    private val calBoxes = arrayOfNulls<TextView>(3)
    private val calParams = arrayOfNulls<WindowManager.LayoutParams>(3)
    private var calBar: View? = null
    private var calBoxPx = 0

    @Volatile private var running = false
    @Volatile private var testScanRequested = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        workerThread = HandlerThread("AugmentScan").apply { start() }
        worker = Handler(workerThread!!.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CALIBRATE -> {
                main.postDelayed({ showCalibrationOverlay() }, 1200L)
                Toast.makeText(this, "Kéo 3 khung vàng vào đúng 3 ảnh Lõi rồi bấm Lưu", Toast.LENGTH_LONG).show()
                return START_NOT_STICKY
            }
            ACTION_TEST_SCAN -> {
                testScanRequested = true
                Toast.makeText(this, "Đóng thanh thông báo để xem kết quả quét thử...", Toast.LENGTH_SHORT).show()
                return START_NOT_STICKY
            }
        }

        val initialNotif = buildNotification("Đang khởi tạo & chuẩn bị tải dữ liệu Lõi...", showProgress = true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, initialNotif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, initialNotif)
        }

        val code = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>(EXTRA_DATA)
        if (code == Activity.RESULT_OK && data != null) {
            startProjection(code, data)
        } else {
            Toast.makeText(this, "Không nhận được quyền ghi màn hình", Toast.LENGTH_SHORT).show()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (running) {
            worker?.post { ensureDisplayMatchesScreen() }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        running = false
        clearBadges()
        clearCalibrationOverlay()
        virtualDisplay?.release()
        imageReader?.close()
        projection?.stop()
        workerThread?.quitSafely()
    }

    private fun updateNotification(bodyText: String, done: Int = 0, total: Int = 0, showProgress: Boolean = false) {
        val mgr = getSystemService(NotificationManager::class.java)
        mgr.notify(NOTIF_ID, buildNotification(bodyText, done, total, showProgress))
    }

    private fun buildNotification(
        bodyText: String,
        done: Int = 0,
        total: Int = 0,
        showProgress: Boolean = false
    ): Notification {
        val mgr = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(
            CHANNEL_ID,
            "Nhận diện Lõi TFT",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            setSound(null, null)
            enableVibration(false)
            description = "Hiển thị trạng thái nhận diện hạng Lõi S/A/B/C trong trận"
        }
        mgr.createNotificationChannel(ch)

        val openApp = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val calIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, AugmentScanService::class.java).setAction(ACTION_CALIBRATE),
            PendingIntent.FLAG_IMMUTABLE
        )
        val testIntent = PendingIntent.getService(
            this,
            3,
            Intent(this, AugmentScanService::class.java).setAction(ACTION_TEST_SCAN),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            0,
            Intent(this, AugmentScanService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )

        val calAction = Notification.Action.Builder(
            android.R.drawable.ic_menu_view,
            "Hiệu chỉnh",
            calIntent
        ).build()
        val testAction = Notification.Action.Builder(
            android.R.drawable.ic_menu_search,
            "Quét thử",
            testIntent
        ).build()
        val stopAction = Notification.Action.Builder(
            android.R.drawable.ic_menu_close_clear_cancel,
            "Tắt",
            stopIntent
        ).build()

        val builder = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Đang nhận diện lõi — Meta TFT by Nth_573")
            .setContentText(bodyText)
            .setStyle(Notification.BigTextStyle().bigText(bodyText))
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp)
            .addAction(calAction)
            .addAction(testAction)
            .addAction(stopAction)

        if (showProgress) {
            builder.setProgress(total, done, total <= 0)
        }
        return builder.build()
    }

    private fun startProjection(resultCode: Int, data: Intent) {
        try {
            val mgr = getSystemService(MediaProjectionManager::class.java)
            projection?.stop()
            projection = mgr.getMediaProjection(resultCode, data)
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    stopSelf()
                }
            }, main)

            running = true
            worker?.post {
                ensureDisplayMatchesScreen()
                scheduleTick()
            }

            Toast.makeText(this, "Đang tải dữ liệu Lõi trong nền (xem tiến trình ở thanh thông báo)...", Toast.LENGTH_LONG).show()
            AugmentCatalog.ensureLoaded(
                context = this,
                onProgress = { done, total, status ->
                    main.post {
                        updateNotification(status, done = done, total = total, showProgress = true)
                    }
                },
                onReady = { count, error ->
                    main.post {
                        if (count > 0) {
                            updateNotification(
                                "Sẵn sàng quét ($count mẫu lõi). Vào màn chọn lõi TFT để xem hạng S/A/B/C.",
                                showProgress = false
                            )
                            Toast.makeText(this, "Sẵn sàng quét Lõi ($count mẫu)!", Toast.LENGTH_SHORT).show()
                        } else {
                            val msg = "Không tải được mẫu Lõi (${error ?: "0 mẫu"}). Kiểm tra mạng rồi bật lại Quét Lõi."
                            updateNotification(msg, showProgress = false)
                            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                        }
                    }
                }
            )
        } catch (e: Exception) {
            Toast.makeText(this, "Lỗi khởi tạo quét màn hình: ${e.message}", Toast.LENGTH_LONG).show()
            stopSelf()
        }
    }

    private fun currentScreenSize(): Pair<Int, Int> {
        val p = Point()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealSize(p)
        return Pair(p.x, p.y)
    }

    private fun layoutKey(width: Int, height: Int): String {
        val maxSide = maxOf(width, height).toFloat()
        val minSide = minOf(width, height).toFloat().coerceAtLeast(1f)
        return "ratio_${((maxSide * 20f) / minSide).roundToInt()}"
    }

    private fun defaultLayout(width: Int, height: Int): ScanLayout {
        val h = height.toFloat()
        val w = width.toFloat().coerceAtLeast(1f)
        val spacing = ((0.458f * h) / w).coerceIn(0.14f, 0.27f)
        val centerX = (((h * 0.126f) / w) + 0.5f).coerceAtMost(0.6f)
        return ScanLayout(
            slotsX = floatArrayOf(centerX - spacing, centerX, centerX + spacing),
            slotsY = floatArrayOf(DEFAULT_SLOT_Y, DEFAULT_SLOT_Y, DEFAULT_SLOT_Y),
            boxRatio = DEFAULT_BOX_RATIO
        )
    }

    private fun loadLayout(width: Int, height: Int): ScanLayout {
        val prefs = getSharedPreferences(CAL_PREF, Context.MODE_PRIVATE)
        val saved = prefs.getString(layoutKey(width, height), null) ?: return defaultLayout(width, height)
        return try {
            val parts = saved.split(",")
            if (parts.size != 7) return defaultLayout(width, height)
            ScanLayout(
                slotsX = floatArrayOf(parts[0].toFloat(), parts[1].toFloat(), parts[2].toFloat()),
                slotsY = floatArrayOf(parts[3].toFloat(), parts[4].toFloat(), parts[5].toFloat()),
                boxRatio = parts[6].toFloat().coerceIn(0.06f, 0.35f)
            )
        } catch (_: Exception) {
            defaultLayout(width, height)
        }
    }

    private fun saveLayout(width: Int, height: Int, layout: ScanLayout) {
        val value = listOf(
            layout.slotsX[0], layout.slotsX[1], layout.slotsX[2],
            layout.slotsY[0], layout.slotsY[1], layout.slotsY[2],
            layout.boxRatio
        ).joinToString(",")
        getSharedPreferences(CAL_PREF, Context.MODE_PRIVATE)
            .edit()
            .putString(layoutKey(width, height), value)
            .apply()
    }

    private fun ensureDisplayMatchesScreen() {
        val (sw, sh) = currentScreenSize()
        val targetW = (sw / 2).coerceAtLeast(320)
        val targetH = (sh / 2).coerceAtLeast(240)
        if (targetW == capW && targetH == capH && virtualDisplay != null) return

        capW = targetW
        capH = targetH
        val dpi = resources.displayMetrics.densityDpi
        val newReader = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2)
        val oldReader = imageReader
        imageReader = newReader

        val vd = virtualDisplay
        if (vd == null) {
            virtualDisplay = projection?.createVirtualDisplay(
                "metatft-augment-scan",
                capW,
                capH,
                dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                newReader.surface,
                null,
                worker
            )
        } else {
            vd.resize(capW, capH, dpi)
            vd.setSurface(newReader.surface)
        }
        oldReader?.close()
    }

    private fun scheduleTick() {
        if (!running) return
        worker?.postDelayed({
            try {
                ensureDisplayMatchesScreen()
                scanFrame()
            } catch (_: Exception) {
            }
            scheduleTick()
        }, 900)
    }

    private fun scanFrame() {
        if (calBar != null) return
        val doTest = testScanRequested
        if (AugmentCatalog.templates.isEmpty()) {
            if (doTest) {
                testScanRequested = false
                main.post { Toast.makeText(this, "Đang tải mẫu ảnh Lõi, vui lòng đợi thêm vài giây...", Toast.LENGTH_LONG).show() }
            }
            return
        }
        val reader = imageReader ?: return
        val image = reader.acquireLatestImage()
        if (image == null) {
            if (doTest) {
                testScanRequested = false
                main.post { Toast.makeText(this, "Không lấy được khung hình (${capW}x${capH})", Toast.LENGTH_LONG).show() }
            }
            return
        }

        try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width
            val full = Bitmap.createBitmap(
                image.width + rowPadding / pixelStride,
                image.height,
                Bitmap.Config.ARGB_8888
            )
            full.copyPixelsFromBuffer(buffer)

            if (image.width > image.height) {
                val layout = loadLayout(image.width, image.height)
                val boxSize = (image.height * layout.boxRatio).toInt().coerceAtLeast(24)
                val matches = arrayOfNulls<AugmentTemplate>(3)
                val debugInfo = ArrayList<String>(3)
                var hitCount = 0

                for (i in 0 until 3) {
                    val cx = (image.width * layout.slotsX[i]).toInt()
                    val cy = (image.height * layout.slotsY[i]).toInt()
                    val best = AugmentCatalog.matchRegionBest(full, cx, cy, boxSize)
                    if (best != null) {
                        debugInfo.add("${i + 1}:${best.first.name.take(8)}(${String.format("%.2f", best.second)})")
                        if (best.second >= 0.38f) {
                            matches[i] = best.first
                            hitCount++
                        }
                    } else {
                        debugInfo.add("${i + 1}:none")
                    }
                }

                if (doTest) {
                    testScanRequested = false
                    val msg = "Ảnh ${image.width}x${image.height} | Mẫu ${AugmentCatalog.templates.size}\n${debugInfo.joinToString(" | ")}"
                    main.post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
                }

                main.post {
                    if (hitCount >= 2) {
                        showBadges(matches, layout)
                    } else {
                        clearBadges()
                    }
                }
            } else {
                if (doTest) {
                    testScanRequested = false
                    main.post {
                        Toast.makeText(this, "Màn hình đang dọc (${image.width}x${image.height}), hãy xoay ngang vào game", Toast.LENGTH_LONG).show()
                    }
                }
                main.post { clearBadges() }
            }
            full.recycle()
        } finally {
            image.close()
        }
    }

    private fun showBadges(matches: Array<AugmentTemplate?>, layout: ScanLayout) {
        val (screenW, screenH) = currentScreenSize()

        for (i in 0 until 3) {
            val m = matches[i]
            if (m == null) {
                badges[i]?.visibility = View.GONE
                continue
            }
            val badge = badges[i] ?: TextView(this).also { tv ->
                tv.setTextColor(Color.BLACK)
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                tv.typeface = Typeface.DEFAULT_BOLD
                tv.gravity = Gravity.CENTER
                tv.setPadding(dp(8), dp(4), dp(8), dp(4))
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    } else {
                        @Suppress("DEPRECATION")
                        WindowManager.LayoutParams.TYPE_PHONE
                    },
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = (screenW * layout.slotsX[i]).toInt() - dp(40)
                    y = (screenH * (layout.slotsY[i] - 0.14f)).toInt().coerceAtLeast(dp(12))
                }
                wm.addView(tv, params)
                badges[i] = tv
            }

            badge.visibility = View.VISIBLE
            badge.text = "[${m.tier}] ${m.name.take(16)}"
            badge.background = roundedBg(tierColor(m.tier), dpF(10f), Color.WHITE, dp(1))
        }
    }

    private fun showCalibrationOverlay() {
        clearCalibrationOverlay()
        clearBadges()
        val (screenW, screenH) = currentScreenSize()
        val layout = loadLayout(screenW, screenH)
        calBoxPx = (minOf(screenW, screenH) * layout.boxRatio).toInt().coerceAtLeast(dp(40))

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        for (i in 0 until 3) {
            val tv = TextView(this).apply {
                text = "Lõi ${i + 1}"
                setTextColor(Palette.gold)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#33FFD25A"))
                    setStroke(dp(2), Palette.gold)
                    cornerRadius = dpF(8f)
                }
            }
            val params = WindowManager.LayoutParams(
                calBoxPx,
                calBoxPx,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = (screenW * layout.slotsX[i]).toInt() - calBoxPx / 2
                y = (screenH * layout.slotsY[i]).toInt() - calBoxPx / 2
            }

            var startX = 0
            var startY = 0
            var downRawX = 0f
            var downRawY = 0f
            tv.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = params.x
                        startY = params.y
                        downRawX = event.rawX
                        downRawY = event.rawY
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        params.x = (startX + (event.rawX - downRawX).toInt()).coerceIn(0, screenW - calBoxPx)
                        params.y = (startY + (event.rawY - downRawY).toInt()).coerceIn(0, screenH - calBoxPx)
                        wm.updateViewLayout(tv, params)
                        true
                    }
                    else -> false
                }
            }
            wm.addView(tv, params)
            calBoxes[i] = tv
            calParams[i] = params
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = roundedBg(Color.parseColor("#EE0B1220"), dpF(16f), Palette.gold, dp(1))
        }

        fun makeBtn(label: String, bgColor: Int, txtColor: Int, onClick: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                setTextColor(txtColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(10), dp(6), dp(10), dp(6))
                background = roundedBg(bgColor, dpF(10f))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(4); marginEnd = dp(4) }
                setOnClickListener { onClick() }
            }
        }

        bar.addView(makeBtn("Nhỏ -", Palette.cardSoft, Palette.text) {
            resizeCalibrationBoxes(-dp(6), screenW, screenH)
        })
        bar.addView(makeBtn("To +", Palette.cardSoft, Palette.text) {
            resizeCalibrationBoxes(dp(6), screenW, screenH)
        })
        bar.addView(makeBtn("Mặc định", Palette.cardSoft, Palette.textDim) {
            val def = defaultLayout(screenW, screenH)
            calBoxPx = (minOf(screenW, screenH) * def.boxRatio).toInt().coerceAtLeast(dp(40))
            for (i in 0 until 3) {
                val p = calParams[i] ?: continue
                val v = calBoxes[i] ?: continue
                p.width = calBoxPx
                p.height = calBoxPx
                p.x = (screenW * def.slotsX[i]).toInt() - calBoxPx / 2
                p.y = (screenH * def.slotsY[i]).toInt() - calBoxPx / 2
                wm.updateViewLayout(v, p)
            }
        })
        bar.addView(makeBtn("Lưu", Palette.gold, Color.BLACK) {
            val sx = FloatArray(3)
            val sy = FloatArray(3)
            for (i in 0 until 3) {
                val p = calParams[i] ?: continue
                sx[i] = ((p.x + calBoxPx / 2f) / screenW.toFloat()).coerceIn(0.05f, 0.95f)
                sy[i] = ((p.y + calBoxPx / 2f) / screenH.toFloat()).coerceIn(0.05f, 0.95f)
            }
            val ratio = (calBoxPx.toFloat() / minOf(screenW, screenH).toFloat()).coerceIn(0.06f, 0.35f)
            saveLayout(screenW, screenH, ScanLayout(sx, sy, ratio))
            clearCalibrationOverlay()
            Toast.makeText(this, "Đã lưu vị trí khung quét Lõi!", Toast.LENGTH_SHORT).show()
        })
        bar.addView(makeBtn("Hủy", Palette.cardSoft, Color.parseColor("#FF5C5C")) {
            clearCalibrationOverlay()
        })

        val barParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(18)
        }
        wm.addView(bar, barParams)
        calBar = bar
    }

    private fun resizeCalibrationBoxes(delta: Int, screenW: Int, screenH: Int) {
        val oldPx = calBoxPx
        val newPx = (calBoxPx + delta).coerceIn(dp(36), minOf(screenW, screenH) / 2)
        if (newPx == oldPx) return
        calBoxPx = newPx
        val shift = (newPx - oldPx) / 2
        for (i in 0 until 3) {
            val p = calParams[i] ?: continue
            val v = calBoxes[i] ?: continue
            p.width = newPx
            p.height = newPx
            p.x = (p.x - shift).coerceIn(0, screenW - newPx)
            p.y = (p.y - shift).coerceIn(0, screenH - newPx)
            wm.updateViewLayout(v, p)
        }
    }

    private fun clearCalibrationOverlay() {
        for (i in 0 until 3) {
            calBoxes[i]?.let {
                try { wm.removeView(it) } catch (_: Exception) {}
                calBoxes[i] = null
                calParams[i] = null
            }
        }
        calBar?.let {
            try { wm.removeView(it) } catch (_: Exception) {}
            calBar = null
        }
    }

    private fun clearBadges() {
        for (i in 0 until 3) {
            badges[i]?.let {
                try { wm.removeView(it) } catch (_: Exception) {}
                badges[i] = null
            }
        }
    }

    private fun tierColor(tier: String): Int = when (tier.uppercase()) {
        "S" -> Color.parseColor("#FF5C5C")
        "A" -> Color.parseColor("#FFA940")
        "B" -> Color.parseColor("#FADB14")
        else -> Color.parseColor("#52C41A")
    }
}
