package vn.metatft.coach

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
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
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast

class AugmentScanService : Service() {
    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"
        private const val CHANNEL_ID = "metatft_augment_scan_v2"
        private const val NOTIF_ID = 1002
        private const val ACTION_STOP = "vn.metatft.coach.STOP_SCAN"
        private const val ACTION_CALIBRATE = "vn.metatft.coach.CALIBRATE_SCAN"

        private const val SLOT_Y = 0.339f
        private const val BOX_RATIO = 0.143f
    }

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
    private val calBoxes = arrayOfNulls<View>(3)
    @Volatile private var running = false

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
                main.postDelayed({ showCalibrationBoxes() }, 1500L)
                Toast.makeText(this, "Vuốt đóng thanh thông báo để kiểm tra khung quét Lõi", Toast.LENGTH_SHORT).show()
                return START_NOT_STICKY
            }
        }

        val initialNotif = buildNotification("Đang khởi tạo & tải dữ liệu ảnh Lõi...")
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
        clearCalibrationBoxes()
        virtualDisplay?.release()
        imageReader?.close()
        projection?.stop()
        workerThread?.quitSafely()
    }

    private fun updateNotification(bodyText: String) {
        val mgr = getSystemService(NotificationManager::class.java)
        mgr.notify(NOTIF_ID, buildNotification(bodyText))
    }

    private fun buildNotification(bodyText: String): Notification {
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
        val stopAction = Notification.Action.Builder(
            android.R.drawable.ic_menu_close_clear_cancel,
            "Tắt",
            stopIntent
        ).build()

        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Đang nhận diện lõi — Meta TFT by Nth_573")
            .setContentText(bodyText)
            .setStyle(Notification.BigTextStyle().bigText(bodyText))
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp)
            .addAction(calAction)
            .addAction(stopAction)
            .build()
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

            Toast.makeText(this, "Đang tải dữ liệu ảnh Lõi...", Toast.LENGTH_SHORT).show()
            AugmentCatalog.ensureLoaded(this) { count ->
                main.post {
                    updateNotification("Sẵn sàng quét ($count mẫu lõi). Vào màn chọn lõi TFT để xem hạng S/A/B/C.")
                    Toast.makeText(this, "Sẵn sàng quét Lõi ($count mẫu)!", Toast.LENGTH_SHORT).show()
                }
            }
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

    // Dynamic slot X ratios matching CoachingTFT formula for any aspect ratio (16:9, 20:9, etc.)
    private fun slotXRatios(width: Int, height: Int): FloatArray {
        val h = height.toFloat()
        val w = width.toFloat().coerceAtLeast(1f)
        val spacing = ((0.458f * h) / w).coerceIn(0.14f, 0.27f)
        val centerX = (((h * 0.126f) / w) + 0.5f).coerceAtMost(0.6f)
        return floatArrayOf(centerX - spacing, centerX, centerX + spacing)
    }

    private fun ensureDisplayMatchesScreen() {
        val (sw, sh) = currentScreenSize()
        val targetW = (sw / 2).coerceAtLeast(320)
        val targetH = (sh / 2).coerceAtLeast(240)
        if (targetW == capW && targetH == capH && virtualDisplay != null) return

        capW = targetW
        capH = targetH
        imageReader?.close()
        virtualDisplay?.release()

        val dpi = resources.displayMetrics.densityDpi
        imageReader = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2)
        virtualDisplay = projection?.createVirtualDisplay(
            "metatft-augment-scan",
            capW,
            capH,
            dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader!!.surface,
            null,
            worker
        )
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
        if (AugmentCatalog.templates.isEmpty()) return
        val reader = imageReader ?: return
        val image = reader.acquireLatestImage() ?: return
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
                val slotsX = slotXRatios(image.width, image.height)
                val boxSize = (image.height * BOX_RATIO).toInt().coerceAtLeast(24)
                val cy = (image.height * SLOT_Y).toInt()
                val matches = arrayOfNulls<AugmentTemplate>(3)
                var hitCount = 0

                for (i in 0 until 3) {
                    val cx = (image.width * slotsX[i]).toInt()
                    val m = AugmentCatalog.matchRegion(full, cx, cy, boxSize)
                    if (m != null) {
                        matches[i] = m.first
                        hitCount++
                    }
                }

                main.post {
                    if (hitCount >= 2) {
                        showBadges(matches, slotsX)
                    } else {
                        clearBadges()
                    }
                }
            } else {
                main.post { clearBadges() }
            }
            full.recycle()
        } finally {
            image.close()
        }
    }

    private fun showBadges(matches: Array<AugmentTemplate?>, slotsX: FloatArray) {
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
                    x = (screenW * slotsX[i]).toInt() - dp(40)
                    y = (screenH * (SLOT_Y - 0.14f)).toInt().coerceAtLeast(dp(12))
                }
                wm.addView(tv, params)
                badges[i] = tv
            }

            badge.visibility = View.VISIBLE
            badge.text = "[${m.tier}] ${m.name.take(16)}"
            badge.background = roundedBg(tierColor(m.tier), dpF(10f), Color.WHITE, dp(1))
        }
    }

    private fun showCalibrationBoxes() {
        clearCalibrationBoxes()
        val (screenW, screenH) = currentScreenSize()
        val slotsX = slotXRatios(screenW, screenH)
        val boxPx = (minOf(screenW, screenH) * BOX_RATIO).toInt().coerceAtLeast(dp(36))
        val cy = (screenH * SLOT_Y).toInt()

        for (i in 0 until 3) {
            val v = View(this).apply {
                background = GradientDrawable().apply {
                    setColor(Color.TRANSPARENT)
                    setStroke(dp(2), Palette.gold)
                    cornerRadius = dpF(8f)
                }
            }
            val params = WindowManager.LayoutParams(
                boxPx,
                boxPx,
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
                x = (screenW * slotsX[i]).toInt() - boxPx / 2
                y = cy - boxPx / 2
            }
            wm.addView(v, params)
            calBoxes[i] = v
        }
        main.postDelayed({ clearCalibrationBoxes() }, 4000L)
    }

    private fun clearCalibrationBoxes() {
        for (i in 0 until 3) {
            calBoxes[i]?.let {
                try { wm.removeView(it) } catch (_: Exception) {}
                calBoxes[i] = null
            }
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
