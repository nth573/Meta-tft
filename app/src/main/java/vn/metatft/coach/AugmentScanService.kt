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
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.TimeUnit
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
        private const val CAL_PREF = "metatft_augment_cal_text_v2"

        private const val DEFAULT_TEXT_Y = 0.482f
        private const val DEFAULT_BOX_W_RATIO = 0.30f
        private const val DEFAULT_BOX_H_RATIO = 0.105f
        private const val ACTIVE_INTERVAL_MS = 300L
        private const val IDLE_INTERVAL_MS = 550L
        private const val HIDE_AFTER_MISSES = 2
    }

    private data class ScanLayout(
        val slotsX: FloatArray,
        val slotsY: FloatArray,
        val boxWRatio: Float,
        val boxHRatio: Float
    )

    private lateinit var wm: WindowManager
    private val main = Handler(Looper.getMainLooper())
    private var workerThread: HandlerThread? = null
    private var worker: Handler? = null

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var capW = 0
    private var capH = 0

    private val badges = arrayOfNulls<TextView>(3)
    private val currentMatches = arrayOfNulls<AugmentEntry>(3)
    private val currentScores = FloatArray(3)
    private val slotMissCount = IntArray(3)
    private var badgesVisible = false
    private var missCount = 0
    private var frameIndex = 0

    private val calBoxes = arrayOfNulls<TextView>(3)
    private val calParams = arrayOfNulls<WindowManager.LayoutParams>(3)
    private var calBar: View? = null
    private var calBoxW = 0
    private var calBoxH = 0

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
                Toast.makeText(this, "Kéo 3 khung chữ vào đúng dòng Tên Lõi rồi bấm Lưu", Toast.LENGTH_LONG).show()
                return START_NOT_STICKY
            }
            ACTION_TEST_SCAN -> {
                testScanRequested = true
                Toast.makeText(this, "Đóng thanh thông báo để xem kết quả đọc chữ...", Toast.LENGTH_SHORT).show()
                return START_NOT_STICKY
            }
        }

        val initialNotif = buildNotification("Đang tải full danh sách Lõi từ MetaTFT API...", showProgress = true)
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
        try { recognizer.close() } catch (_: Exception) {}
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
            description = "Tự nhận diện Chọn một, lọc chữ trắng + Icon Hash 2 lớp"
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
            .setContentTitle("Quét Lõi 2 lớp (OCR + Icon) — Meta TFT by Nth_573")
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
                scheduleTick(ACTIVE_INTERVAL_MS)
            }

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
                                "Sẵn sàng ($count Lõi). Tự bật quét khi thấy bảng Chọn một.",
                                showProgress = false
                            )
                            Toast.makeText(this, "Sẵn sàng quét Lõi ($count Lõi)!", Toast.LENGTH_SHORT).show()
                        } else {
                            val msg = "Không tải được dữ liệu Lõi (${error ?: "0 mẫu"}). Kiểm tra mạng rồi bật lại Quét Lõi."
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
        val spacing = ((0.42f * h) / w).coerceIn(0.15f, 0.25f)
        val centerX = 0.50f
        return ScanLayout(
            slotsX = floatArrayOf(centerX - spacing, centerX, centerX + spacing),
            slotsY = floatArrayOf(DEFAULT_TEXT_Y, DEFAULT_TEXT_Y, DEFAULT_TEXT_Y),
            boxWRatio = DEFAULT_BOX_W_RATIO,
            boxHRatio = DEFAULT_BOX_H_RATIO
        )
    }

    private fun loadLayout(width: Int, height: Int): ScanLayout {
        val prefs = getSharedPreferences(CAL_PREF, Context.MODE_PRIVATE)
        val saved = prefs.getString(layoutKey(width, height), null) ?: return defaultLayout(width, height)
        return try {
            val parts = saved.split(",")
            if (parts.size != 8) return defaultLayout(width, height)
            ScanLayout(
                slotsX = floatArrayOf(parts[0].toFloat(), parts[1].toFloat(), parts[2].toFloat()),
                slotsY = floatArrayOf(parts[3].toFloat(), parts[4].toFloat(), parts[5].toFloat()),
                boxWRatio = parts[6].toFloat().coerceIn(0.12f, 0.50f),
                boxHRatio = parts[7].toFloat().coerceIn(0.05f, 0.25f)
            )
        } catch (_: Exception) {
            defaultLayout(width, height)
        }
    }

    private fun saveLayout(width: Int, height: Int, layout: ScanLayout) {
        val value = listOf(
            layout.slotsX[0], layout.slotsX[1], layout.slotsX[2],
            layout.slotsY[0], layout.slotsY[1], layout.slotsY[2],
            layout.boxWRatio, layout.boxHRatio
        ).joinToString(",")
        getSharedPreferences(CAL_PREF, Context.MODE_PRIVATE)
            .edit()
            .putString(layoutKey(width, height), value)
            .apply()
    }

    private fun ensureDisplayMatchesScreen() {
        val (sw, sh) = currentScreenSize()
        val targetW = ((sw * 3) / 4).coerceAtLeast(640)
        val targetH = ((sh * 3) / 4).coerceAtLeast(360)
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

    private fun scheduleTick(delayMs: Long) {
        if (!running) return
        worker?.postDelayed({
            val nextDelay = try {
                ensureDisplayMatchesScreen()
                scanFrame()
            } catch (_: Exception) {
                IDLE_INTERVAL_MS
            }
            scheduleTick(nextDelay)
        }, delayMs)
    }

    // Pure white text filter: removes bright colored prismatic/gold glow (high saturation),
    // keeping only low-saturation bright white TFT text as crisp black on pure white paper.
    private fun toWhiteTextOnPaper(src: Bitmap, minVal: Int, maxSat: Float): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val edgeVal = (minVal - 35).coerceAtLeast(110)
        val edgeSat = (maxSat + 0.08f).coerceAtMost(0.48f)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val maxC = maxOf(r, g, b)
            val minC = minOf(r, g, b)
            val sat = if (maxC == 0) 1f else (maxC - minC).toFloat() / maxC.toFloat()
            val out = when {
                maxC >= minVal && sat <= maxSat -> 0
                maxC >= edgeVal && sat <= edgeSat -> {
                    val t = ((maxC - edgeVal).toFloat() / (minVal - edgeVal).coerceAtLeast(1)).coerceIn(0f, 1f)
                    (255f * (1f - t)).toInt().coerceIn(0, 255)
                }
                else -> 255
            }
            pixels[i] = (0xFF shl 24) or (out shl 16) or (out shl 8) or out
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun detectChooseOneHeader(full: Bitmap): Boolean {
        val w = full.width
        val h = full.height
        val cropW = (w * 0.24f).toInt().coerceIn(80, w)
        val cropH = (h * 0.075f).toInt().coerceIn(30, h)
        val left = ((w - cropW) / 2).coerceIn(0, w - cropW)
        val top = (h * 0.055f).toInt().coerceIn(0, h - cropH)

        val crop = Bitmap.createBitmap(full, left, top, cropW, cropH)
        val clean = toWhiteTextOnPaper(crop, 170, 0.30f)
        crop.recycle()
        return try {
            val res = Tasks.await(
                recognizer.process(InputImage.fromBitmap(clean, 0)),
                350,
                TimeUnit.MILLISECONDS
            )
            val norm = AugmentCatalog.normText(res.text)
            norm.contains("chonmot") || norm.contains("chon1") ||
                norm.contains("chooseone") || norm.contains("chonloi")
        } catch (_: Exception) {
            false
        } finally {
            clean.recycle()
        }
    }

    private fun extractCandidates(result: Text?): List<String> {
        if (result == null) return emptyList()
        val lines = result.textBlocks
            .flatMap { it.lines }
            .map { it.text.trim().trim { ch -> !ch.isLetterOrDigit() && ch != '+' && ch != '-' } }
            .filter { it.length >= 3 }

        val candidates = LinkedHashSet<String>(4)
        if (lines.isNotEmpty()) {
            candidates.add(lines[0])
            if (lines.size >= 2) {
                candidates.add("${lines[0]} ${lines[1]}")
                candidates.add(lines[1])
            }
        }
        val whole = result.text.replace("\n", " ").trim()
        if (whole.length in 3..50) candidates.add(whole)
        return candidates.toList()
    }

    private fun prepareSlotBitmap(full: Bitmap, cx: Int, cy: Int, boxW: Int, boxH: Int, mode: Int): Bitmap {
        val w = full.width
        val h = full.height
        val cropW = boxW.coerceIn(60, w)
        val cropH = boxH.coerceIn(32, h)
        val left = (cx - cropW / 2).coerceIn(0, w - cropW)
        val top = (cy - cropH / 2).coerceIn(0, h - cropH)

        val crop = Bitmap.createBitmap(full, left, top, cropW, cropH)
        val scaled2x = Bitmap.createScaledBitmap(crop, cropW * 2, cropH * 2, true)
        crop.recycle()

        return when (mode) {
            0 -> {
                val crisp = toWhiteTextOnPaper(scaled2x, 185, 0.28f)
                scaled2x.recycle()
                crisp
            }
            1 -> {
                val soft = toWhiteTextOnPaper(scaled2x, 155, 0.36f)
                scaled2x.recycle()
                soft
            }
            else -> scaled2x
        }
    }

    private fun cropIconForSlot(full: Bitmap, slotX: Float, slotY: Float): Bitmap {
        val w = full.width
        val h = full.height
        val size = (h * 0.135f).toInt().coerceIn(48, minOf(w, h) / 2)
        val cx = (w * slotX).toInt()
        val cy = (h * (slotY - 0.145f).coerceAtLeast(0.14f)).toInt()
        val left = (cx - size / 2).coerceIn(0, w - size)
        val top = (cy - size / 2).coerceIn(0, h - size)
        return Bitmap.createBitmap(full, left, top, size, size)
    }

    private fun scanFrame(): Long {
        if (calBar != null) return IDLE_INTERVAL_MS
        val doTest = testScanRequested
        if (AugmentCatalog.entries.isEmpty()) {
            if (doTest) {
                testScanRequested = false
                main.post { Toast.makeText(this, "Đang tải dữ liệu Lõi, vui lòng đợi vài giây...", Toast.LENGTH_LONG).show() }
            }
            return IDLE_INTERVAL_MS
        }
        val reader = imageReader ?: return IDLE_INTERVAL_MS
        val image = reader.acquireLatestImage()
        if (image == null) {
            if (doTest) {
                testScanRequested = false
                main.post { Toast.makeText(this, "Màn hình chưa có khung hình mới (${capW}x${capH})", Toast.LENGTH_SHORT).show() }
            }
            return IDLE_INTERVAL_MS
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

            if (image.width <= image.height) {
                full.recycle()
                if (doTest) {
                    testScanRequested = false
                    main.post {
                        Toast.makeText(this, "Màn hình đang dọc (${image.width}x${image.height}), hãy xoay ngang vào game", Toast.LENGTH_LONG).show()
                    }
                }
                main.post { clearBadges() }
                return IDLE_INTERVAL_MS
            }

            // Step 1: Ultra-fast header check ("Chọn một")
            val hasChooseOne = detectChooseOneHeader(full)
            if (!hasChooseOne && !doTest) {
                full.recycle()
                if (badgesVisible) {
                    main.post {
                        missCount++
                        if (missCount >= HIDE_AFTER_MISSES) clearBadges()
                    }
                    return ACTIVE_INTERVAL_MS
                }
                return IDLE_INTERVAL_MS
            }

            // Step 2: Parallel 3-slot OCR (+ Icon Hash crops ready if needed)
            val layout = loadLayout(image.width, image.height)
            val minSide = minOf(image.width, image.height).toFloat()
            val boxW = (minSide * layout.boxWRatio).toInt()
            val boxH = (minSide * layout.boxHRatio).toInt()

            val curMode = frameIndex % 3
            frameIndex++

            val bitmaps = arrayOfNulls<Bitmap>(3)
            val iconCrops = arrayOfNulls<Bitmap>(3)
            val tasks = ArrayList<Task<Text>>(3)
            for (i in 0 until 3) {
                val cx = (image.width * layout.slotsX[i]).toInt()
                val cy = (image.height * layout.slotsY[i]).toInt()
                val slotMode = if (currentMatches[i] != null && currentScores[i] >= 0.85f) 0 else curMode
                val bmp = prepareSlotBitmap(full, cx, cy, boxW, boxH, slotMode)
                bitmaps[i] = bmp
                iconCrops[i] = cropIconForSlot(full, layout.slotsX[i], layout.slotsY[i])
                tasks.add(recognizer.process(InputImage.fromBitmap(bmp, 0)))
            }
            full.recycle()

            try {
                Tasks.await(Tasks.whenAllComplete(tasks), 700, TimeUnit.MILLISECONDS)
            } catch (_: Exception) {
            }

            for (i in 0 until 3) {
                bitmaps[i]?.recycle()
            }

            val matches = arrayOfNulls<AugmentEntry>(3)
            val scores = FloatArray(3)
            val debugInfo = ArrayList<String>(3)
            var hitCount = 0

            for (i in 0 until 3) {
                val textRes = if (tasks[i].isSuccessful) tasks[i].result else null
                val candidates = extractCandidates(textRes)
                var bestEntry: AugmentEntry? = null
                var bestScore = 0f
                var bestRaw = candidates.firstOrNull() ?: ""
                var sourceTag = "OCR"

                for (c in candidates) {
                    val m = AugmentCatalog.matchByText(c)
                    if (m != null && m.second > bestScore) {
                        bestScore = m.second
                        bestEntry = m.first
                        bestRaw = c
                    }
                }

                // Layer 2: Icon dHash fallback if OCR missed or low confidence
                val iconCrop = iconCrops[i]
                if ((bestEntry == null || bestScore < 0.78f) && iconCrop != null) {
                    val iconHit = AugmentCatalog.matchByIconHash(iconCrop)
                    if (iconHit != null && iconHit.second > bestScore) {
                        bestEntry = iconHit.first
                        bestScore = iconHit.second
                        sourceTag = "Icon"
                    }
                }
                iconCrop?.recycle()

                if (bestEntry != null) {
                    matches[i] = bestEntry
                    scores[i] = bestScore
                    hitCount++
                    debugInfo.add("${i + 1}[$sourceTag]:\"$bestRaw\"->${bestEntry.name}[${bestEntry.tier}] (${(bestScore * 100).toInt()}%)")
                } else {
                    debugInfo.add("${i + 1}:\"${bestRaw.ifBlank { "?" }}\"")
                }
            }

            if (doTest) {
                testScanRequested = false
                val hdr = if (hasChooseOne) "Chọn một=OK" else "Chọn một=Không"
                val msg = "$hdr (${image.width}x${image.height}):\n${debugInfo.joinToString("\n")}"
                main.post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
            }

            main.post {
                if (hitCount >= 1) {
                    missCount = 0
                    for (i in 0 until 3) {
                        val newEntry = matches[i]
                        val oldEntry = currentMatches[i]
                        if (newEntry != null) {
                            // Immediately replace on Reroll (different augment with solid score) or higher confidence
                            if (oldEntry == null ||
                                (newEntry.apiName != oldEntry.apiName && scores[i] >= 0.78f) ||
                                scores[i] >= currentScores[i]
                            ) {
                                currentMatches[i] = newEntry
                                currentScores[i] = scores[i]
                            }
                            slotMissCount[i] = 0
                        } else if (oldEntry != null) {
                            slotMissCount[i]++
                            if (slotMissCount[i] >= 2) {
                                currentMatches[i] = null
                                currentScores[i] = 0f
                            }
                        }
                    }
                    badgesVisible = true
                    showBadges(currentMatches, layout)
                } else {
                    missCount++
                    if (badgesVisible && missCount >= HIDE_AFTER_MISSES) {
                        clearBadges()
                    }
                }
            }
            return ACTIVE_INTERVAL_MS
        } finally {
            image.close()
        }
    }

    private fun showBadges(matches: Array<AugmentEntry?>, layout: ScanLayout) {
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
                    y = (screenH * (layout.slotsY[i] - 0.28f)).toInt().coerceAtLeast(dp(12))
                }
                wm.addView(tv, params)
                badges[i] = tv
            }

            badge.visibility = View.VISIBLE
            badge.text = "[${m.tier}] ${m.name.take(18)}"
            badge.background = roundedBg(tierColor(m.tier), dpF(10f), Color.WHITE, dp(1))
        }
    }

    private fun showCalibrationOverlay() {
        clearCalibrationOverlay()
        clearBadges()
        val (screenW, screenH) = currentScreenSize()
        val layout = loadLayout(screenW, screenH)
        val minSide = minOf(screenW, screenH).toFloat()
        calBoxW = (minSide * layout.boxWRatio).toInt().coerceAtLeast(dp(80))
        calBoxH = (minSide * layout.boxHRatio).toInt().coerceAtLeast(dp(34))

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        for (i in 0 until 3) {
            val tv = TextView(this).apply {
                text = "Chữ Lõi ${i + 1}"
                setTextColor(Palette.gold)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#33FFD25A"))
                    setStroke(dp(2), Palette.gold)
                    cornerRadius = dpF(8f)
                }
            }
            val params = WindowManager.LayoutParams(
                calBoxW,
                calBoxH,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = (screenW * layout.slotsX[i]).toInt() - calBoxW / 2
                y = (screenH * layout.slotsY[i]).toInt() - calBoxH / 2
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
                        params.x = (startX + (event.rawX - downRawX).toInt()).coerceIn(0, screenW - calBoxW)
                        params.y = (startY + (event.rawY - downRawY).toInt()).coerceIn(0, screenH - calBoxH)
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
            resizeCalibrationBoxes(-dp(12), -dp(5), screenW, screenH)
        })
        bar.addView(makeBtn("To +", Palette.cardSoft, Palette.text) {
            resizeCalibrationBoxes(dp(12), dp(5), screenW, screenH)
        })
        bar.addView(makeBtn("Mặc định", Palette.cardSoft, Palette.textDim) {
            val def = defaultLayout(screenW, screenH)
            calBoxW = (minSide * def.boxWRatio).toInt().coerceAtLeast(dp(80))
            calBoxH = (minSide * def.boxHRatio).toInt().coerceAtLeast(dp(34))
            for (i in 0 until 3) {
                val p = calParams[i] ?: continue
                val v = calBoxes[i] ?: continue
                p.width = calBoxW
                p.height = calBoxH
                p.x = (screenW * def.slotsX[i]).toInt() - calBoxW / 2
                p.y = (screenH * def.slotsY[i]).toInt() - calBoxH / 2
                wm.updateViewLayout(v, p)
            }
        })
        bar.addView(makeBtn("Lưu", Palette.gold, Color.BLACK) {
            val sx = FloatArray(3)
            val sy = FloatArray(3)
            for (i in 0 until 3) {
                val p = calParams[i] ?: continue
                sx[i] = ((p.x + calBoxW / 2f) / screenW.toFloat()).coerceIn(0.05f, 0.95f)
                sy[i] = ((p.y + calBoxH / 2f) / screenH.toFloat()).coerceIn(0.05f, 0.95f)
            }
            val wRatio = (calBoxW.toFloat() / minSide).coerceIn(0.12f, 0.50f)
            val hRatio = (calBoxH.toFloat() / minSide).coerceIn(0.05f, 0.25f)
            saveLayout(screenW, screenH, ScanLayout(sx, sy, wRatio, hRatio))
            clearCalibrationOverlay()
            Toast.makeText(this, "Đã lưu vị trí khung chữ Lõi!", Toast.LENGTH_SHORT).show()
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

    private fun resizeCalibrationBoxes(dw: Int, dh: Int, screenW: Int, screenH: Int) {
        val oldW = calBoxW
        val oldH = calBoxH
        val newW = (calBoxW + dw).coerceIn(dp(70), screenW / 2)
        val newH = (calBoxH + dh).coerceIn(dp(30), screenH / 3)
        if (newW == oldW && newH == oldH) return
        calBoxW = newW
        calBoxH = newH
        val shiftX = (newW - oldW) / 2
        val shiftY = (newH - oldH) / 2
        for (i in 0 until 3) {
            val p = calParams[i] ?: continue
            val v = calBoxes[i] ?: continue
            p.width = newW
            p.height = newH
            p.x = (p.x - shiftX).coerceIn(0, screenW - newW)
            p.y = (p.y - shiftY).coerceIn(0, screenH - newH)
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
        badgesVisible = false
        missCount = 0
        for (i in 0 until 3) {
            currentMatches[i] = null
            currentScores[i] = 0f
            slotMissCount[i] = 0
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
        "C" -> Color.parseColor("#52C41A")
        else -> Color.parseColor("#94A3B8")
    }
}
