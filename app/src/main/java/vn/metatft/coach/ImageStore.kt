package vn.metatft.coach

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

object ImageStore {
    private val pool = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())
    private val memory = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun load(context: Context, url: String, onLoaded: (Bitmap?) -> Unit) {
        if (url.isBlank()) {
            onLoaded(null)
            return
        }
        memory.get(url)?.let {
            onLoaded(it)
            return
        }
        val appCtx = context.applicationContext
        pool.execute {
            val bmp = loadBlocking(appCtx, url)
            if (bmp != null) {
                memory.put(url, bmp)
            }
            main.post { onLoaded(bmp) }
        }
    }

    private fun loadBlocking(context: Context, url: String): Bitmap? {
        val dir = File(context.cacheDir, "img_cache").apply { mkdirs() }
        val file = File(dir, sha1(url) + ".png")
        if (file.exists() && file.length() > 0) {
            BitmapFactory.decodeFile(file.absolutePath)?.let { return it }
        }
        return try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("User-Agent", "MetaTFTCoach/1.0")
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.use { input ->
                    val bytes = input.readBytes()
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    if (bmp != null) {
                        FileOutputStream(file).use { out -> out.write(bytes) }
                    }
                    bmp
                }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun sha1(input: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(input.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }
}
