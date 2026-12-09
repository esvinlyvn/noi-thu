package vn.noithu.onetbot

import android.content.Context
import vn.noithu.onetbot.core.Grid

/** Cài đặt + lưới đã hiệu chỉnh (lưu riêng cho từng kích thước màn hình / hướng xoay). */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("bot", Context.MODE_PRIVATE)

    var tapGapMs: Int
        get() = sp.getInt("tapGap", 70)
        set(v) = sp.edit().putInt("tapGap", v).apply()

    /** Chờ hiệu ứng biến mất sau mỗi cặp trước khi chụp lại. */
    var afterMoveMs: Int
        get() = sp.getInt("afterMove", 380)
        set(v) = sp.edit().putInt("afterMove", v).apply()

    var budgetMs: Int
        get() = sp.getInt("budget", 700)
        set(v) = sp.edit().putInt("budget", v).apply()

    /** Ngưỡng giống nhau giữa 2 hình (càng nhỏ càng khắt khe). */
    var matchThreshold: Float
        get() = sp.getFloat("threshold", 15f)
        set(v) = sp.edit().putFloat("threshold", v).apply()

    /** Số ô tối đa của một loại hình (Pikachu cổ điển = 4; 0 = không giới hạn). */
    var maxGroup: Int
        get() = sp.getInt("maxGroup", 4)
        set(v) = sp.edit().putInt("maxGroup", v).apply()

    /** Số cặp bấm liên tiếp mỗi lần chụp khi đã chắc chắn kiểu trọng lực. */
    var movesPerScan: Int
        get() = sp.getInt("movesPerScan", 1)
        set(v) = sp.edit().putInt("movesPerScan", v).apply()

    private fun key(w: Int, h: Int) = "grid_${w}x$h"

    fun grid(w: Int, h: Int): Grid? {
        val s = sp.getString(key(w, h), null) ?: return null
        val p = s.split(",")
        if (p.size != 6) return null
        return try {
            val g = Grid(p[0].toFloat(), p[1].toFloat(), p[2].toFloat(), p[3].toFloat(), p[4].toInt(), p[5].toInt())
            val ok = g.rows in 2..vn.noithu.onetbot.core.Vision.MAX_DIM && g.cols in 2..vn.noithu.onetbot.core.Vision.MAX_DIM &&
                g.right - g.left > 50 && g.bottom - g.top > 50
            if (ok) g else null
        } catch (e: NumberFormatException) { null }
    }

    fun saveGrid(w: Int, h: Int, g: Grid) {
        sp.edit().putString(key(w, h), "${g.left},${g.top},${g.right},${g.bottom},${g.rows},${g.cols}").apply()
    }

    fun clearGrids() {
        val e = sp.edit()
        for (k in sp.all.keys) if (k.startsWith("grid_")) e.remove(k)
        e.apply()
    }
}
