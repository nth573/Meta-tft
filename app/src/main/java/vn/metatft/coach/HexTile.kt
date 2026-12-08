package vn.metatft.coach

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import kotlin.math.roundToInt

class HexTile(context: Context, private val tileWidth: Int) : View(context) {
    private val tileHeight: Int = (tileWidth / 0.866f).roundToInt()

    var borderColor: Int = Color.parseColor("#3F4A5A")
    var fillColor: Int = Color.parseColor("#111927")
    var stars: Int = 0
    var label: String = ""
    var portrait: Bitmap? = null
        set(value) {
            field = value
            invalidate()
        }

    private val itemBitmaps = arrayOfNulls<Bitmap>(3)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        setShadowLayer(3f, 0f, 1f, Color.argb(210, 0, 0, 0))
    }
    private val outer = Path()
    private val inner = Path()
    private val srcRect = Rect()
    private val dstRect = RectF()

    fun setItemBitmap(index: Int, bmp: Bitmap?) {
        if (index in 0..2) {
            itemBitmaps[index] = bmp
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(tileWidth, tileHeight)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val pad = w * 0.04f

        hexPath(outer, pad, pad, w - pad, h - pad)
        paint.style = Paint.Style.FILL
        paint.color = fillColor
        canvas.drawPath(outer, paint)

        val bmp = portrait
        if (bmp != null) {
            val inset = w * 0.08f
            hexPath(inner, inset, inset, w - inset, h - inset)
            canvas.save()
            canvas.clipPath(inner)
            srcRect.set(0, 0, bmp.width, bmp.height)
            dstRect.set(inset, inset, w - inset, h - inset)
            canvas.drawBitmap(bmp, srcRect, dstRect, paint)
            canvas.restore()
        }

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (w * 0.055f).coerceAtLeast(2f)
        paint.color = borderColor
        canvas.drawPath(outer, paint)

        if (stars >= 3) {
            textPaint.color = Palette.gold
            textPaint.textSize = w * 0.22f
            canvas.drawText("★★★", w / 2f, h * 0.24f, textPaint)
        }

        if (label.isNotBlank()) {
            textPaint.color = Color.WHITE
            textPaint.textSize = w * 0.20f
            canvas.drawText(label.take(8), w / 2f, h * 0.78f, textPaint)
        }

        val itemSize = w * 0.26f
        val activeItems = itemBitmaps.filterNotNull()
        if (activeItems.isNotEmpty()) {
            val totalW = activeItems.size * itemSize + (activeItems.size - 1) * 2f
            var startX = (w - totalW) / 2f
            val y = h - itemSize - 2f
            for (ib in activeItems) {
                dstRect.set(startX, y, startX + itemSize, y + itemSize)
                paint.style = Paint.Style.FILL
                paint.color = Color.parseColor("#CC070C18")
                canvas.drawRect(dstRect, paint)
                srcRect.set(0, 0, ib.width, ib.height)
                canvas.drawBitmap(ib, srcRect, dstRect, paint)
                startX += itemSize + 2f
            }
        }
    }

    private fun hexPath(path: Path, left: Float, top: Float, right: Float, bottom: Float) {
        val cx = (left + right) / 2f
        val qH = (bottom - top) * 0.25f
        path.reset()
        path.moveTo(cx, top)
        path.lineTo(right, top + qH)
        path.lineTo(right, bottom - qH)
        path.lineTo(cx, bottom)
        path.lineTo(left, bottom - qH)
        path.lineTo(left, top + qH)
        path.close()
    }
}
