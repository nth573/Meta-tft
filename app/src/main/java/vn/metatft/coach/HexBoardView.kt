package vn.metatft.coach

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.widget.FrameLayout
import kotlin.math.roundToInt

class HexBoardView(context: Context, private val tileWidthPx: Int) : FrameLayout(context) {
    private val tiles = Array(4) { arrayOfNulls<HexTile>(7) }

    init {
        val tileHeight = (tileWidthPx / 0.866f).roundToInt()
        val gapX = context.dp(3)
        val rowStep = (tileHeight * 0.78f).roundToInt()

        for (r in 0 until 4) {
            val offsetX = if (r % 2 == 1) (tileWidthPx + gapX) / 2 else 0
            for (c in 0 until 7) {
                val tile = HexTile(context, tileWidthPx)
                val lp = LayoutParams(tileWidthPx, tileHeight).apply {
                    gravity = Gravity.TOP or Gravity.START
                    leftMargin = offsetX + c * (tileWidthPx + gapX)
                    topMargin = r * rowStep
                }
                addView(tile, lp)
                tiles[r][c] = tile
            }
        }

        val totalW = 7 * (tileWidthPx + gapX) + (tileWidthPx + gapX) / 2
        val totalH = 3 * rowStep + tileHeight
        minimumWidth = totalW
        minimumHeight = totalH
    }

    fun bindUnits(units: List<TftUnit>) {
        for (r in 0 until 4) {
            for (c in 0 until 7) {
                tiles[r][c]?.apply {
                    portrait = null
                    label = ""
                    stars = 0
                    borderColor = Color.parseColor("#3F4A5A")
                    fillColor = Color.parseColor("#111927")
                    for (i in 0..2) setItemBitmap(i, null)
                }
            }
        }

        for (u in units) {
            val r = u.row.coerceIn(0, 3)
            val c = u.col.coerceIn(0, 6)
            val tile = tiles[r][c] ?: continue
            tile.borderColor = Palette.costColor(u.cost)
            tile.fillColor = Color.parseColor("#CC16233A")
            tile.stars = u.stars
            tile.label = u.name
            ImageStore.load(context, MetaTftRepository.championIconUrl(u.apiName)) { bmp ->
                tile.portrait = bmp
            }
            u.items.take(3).forEachIndexed { idx, itemApi ->
                ImageStore.load(context, MetaTftRepository.itemIconUrl(itemApi)) { bmp ->
                    tile.setItemBitmap(idx, bmp)
                }
            }
        }
    }
}
