package vn.metatft.coach

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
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

class AugmentScanService : Service() {
    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"
        private const val CHANNEL_ID = "metatft_augment_scan"
        private const val NOTIF_ID = 1002

        // 3 Augment icon centers in TFT Mobile landscape (same ratios as CoachingTFT)
        private val SLOT_X = floatArrayOf(0.347f, 0.558f, 0.767f)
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

    private val badges = arrayOfNulls<TextView>(3)
    @Volatile private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        workerThread = HandlerThread("AugmentScan").apply { start() }
        worker = Handler(workerThread!!.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIF_ID, buildNotification())
        val code = intent?.getIntExtra(EXTRA_RESULT_CODE, -1) ?: -1
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>(EXTRA_DATA)
        if (code != -1 && data != null) {
            startProjection(code, data)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        running = false
        clearBadges()
        virtualDisplay?.release()
        imageReader?.close()
        projection?.stop()
        workerThread?.quitSafely()
    }

    private fun buildNotification(): Notification {
        val mgr = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(CHANNEL_ID, "Quét Hạng Lõi TFT", NotificationManager.IMPORTANCE_LOW)
        mgr.createNotificationChannel(ch)
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Meta TFT by Nth_573")
            .setContentText("Đang quét hạng lõi S/A/B/C trong trận")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .build()
    }

    private fun startProjection(resultCode: Int, data: Intent) {
        val mgr = getSystemService(MediaProjectionManager::class.java)
        projection?.stop()
        projection = mgr.getMediaProjection(resultCode, data)
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }, main)

        AugmentCatalog.ensureLoaded(this) {
            main.post {
                setupVirtualDisplay()
                running = true
                scheduleTick()
            }
        }
    }

    private fun setupVirtualDisplay() {
        val dm = resources.displayMetrics
        val w = (dm.widthPixels / 2).coerceAtLeast(320)
        val h = (dm.heightPixels / 2).coerceAtLeast(240)
        imageReader?.close()
        virtualDisplay?.release()

        imageReader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        virtualDisplay = projection?.createVirtualDisplay(
            "metatft-augment-scan",
            w,
            h,
            dm.densityDpi,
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
                scanFrame()
            } catch (_: Exception) {
            }
            scheduleTick()
        }, 1200)
    }

    private fun scanFrame() {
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

            // Only scan when in landscape (TFT game)
            if (image.width > image.height) {
                val boxSize = (image.height * BOX_RATIO).toInt().coerceAtLeast(24)
                val cy = (image.height * SLOT_Y).toInt()
                val matches = arrayOfNulls<AugmentTemplate>(3)
                var hitCount = 0

                for (i in 0 until 3) {
                    val cx = (image.width * SLOT_X[i]).toInt()
                    val left = (cx - boxSize / 2).coerceIn(0, image.width - boxSize)
                    val top = (cy - boxSize / 2).coerceIn(0, image.height - boxSize)
                    val crop = Bitmap.createBitmap(full, left, top, boxSize, boxSize)
                    val m = AugmentCatalog.match(crop)
                    crop.recycle()
                    if (m != null) {
                        matches[i] = m.first
                        hitCount++
                    }
                }

                main.post {
                    if (hitCount >= 2) {
                        showBadges(matches)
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

    private fun showBadges(matches: Array<AugmentTemplate?>) {
        val dm = resources.displayMetrics
        val screenW = dm.widthPixels
        val screenH = dm.heightPixels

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
                    x = (screenW * SLOT_X[i]).toInt() - dp(36)
                    y = (screenH * (SLOT_Y - 0.12f)).toInt().coerceAtLeast(dp(12))
                }
                wm.addView(tv, params)
                badges[i] = tv
            }

            badge.visibility = View.VISIBLE
            badge.text = "[${m.tier}] ${m.name.take(16)}"
            badge.background = roundedBg(tierColor(m.tier), dpF(10f), Color.WHITE, dp(1))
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
