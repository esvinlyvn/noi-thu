package vn.noithu.onetbot

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import vn.noithu.onetbot.core.Grid
import kotlin.math.hypot
import kotlin.math.max

/**
 * Lớp phủ chỉnh lưới: kéo 4 góc / kéo cả khung, tăng giảm số hàng/cột, tự dò, lưu.
 * Toạ độ vẽ = toạ độ màn hình (cửa sổ phủ toàn màn, LAYOUT_NO_LIMITS).
 */
@SuppressLint("ViewConstructor", "SetTextI18n")
class GridEditView(
    ctx: Context,
    initial: Grid,
    private val onSave: (Grid) -> Unit,
    private val onCancel: () -> Unit,
    private val onAuto: (GridEditView) -> Unit,
) : FrameLayout(ctx) {

    var grid: Grid = initial
        set(v) { field = v; label.text = "${v.rows} hàng × ${v.cols} cột"; invalidate() }

    private val density = resources.displayMetrics.density
    private val line = Paint().apply { color = 0xFF00E676.toInt(); strokeWidth = 2 * density; style = Paint.Style.STROKE }
    private val thin = Paint().apply { color = 0xAA00E676.toInt(); strokeWidth = 1 * density }
    private val knob = Paint().apply { color = 0xFFFFC107.toInt(); style = Paint.Style.FILL }
    private val dot = Paint().apply { color = 0xFFFF1744.toInt(); style = Paint.Style.FILL }
    private val label = TextView(ctx)
    private val offset = IntArray(2)

    init {
        setWillNotDraw(false)
        setBackgroundColor(0x22000000)
        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { cornerRadius = 10 * density; setColor(0xDD202020.toInt()) }
            setPadding(6, 6, 6, 6)
            gravity = Gravity.CENTER_VERTICAL
        }
        fun b(t: String, f: () -> Unit) = Button(ctx).apply {
            text = t; textSize = 13f; setTextColor(Color.WHITE); isAllCaps = false
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            setPadding((8 * density).toInt(), 0, (8 * density).toInt(), 0)
            background = GradientDrawable().apply { cornerRadius = 8 * density; setColor(0xFF1E88E5.toInt()) }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, (36 * density).toInt()).apply { setMargins(3, 0, 3, 0) }
            setOnClickListener { f() }
        }
        label.setTextColor(Color.WHITE); label.textSize = 13f
        label.setPadding((6 * density).toInt(), 0, (6 * density).toInt(), 0)
        val row1 = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val row2 = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, 6, 0, 0) }
        bar.addView(row1); bar.addView(row2)
        row1.addView(b("Hàng−") { grid = grid.copy(rows = max(3, grid.rows - 1)) })
        row1.addView(b("Hàng+") { grid = grid.copy(rows = minOf(vn.noithu.onetbot.core.Vision.MAX_DIM, grid.rows + 1)) })
        row1.addView(b("Cột−") { grid = grid.copy(cols = max(3, grid.cols - 1)) })
        row1.addView(b("Cột+") { grid = grid.copy(cols = minOf(vn.noithu.onetbot.core.Vision.MAX_DIM, grid.cols + 1)) })
        row1.addView(label)
        row2.addView(b("Tự dò") { onAuto(this) })
        row2.addView(b("Lưu") { onSave(grid) })
        row2.addView(b("Huỷ") { onCancel() })
        // nút chuyển thanh công cụ lên/xuống để không che bàn cờ
        row2.addView(b("⇅") {
            val lp = bar.layoutParams as LayoutParams
            lp.gravity = if (lp.gravity and Gravity.BOTTOM == Gravity.BOTTOM) Gravity.TOP or Gravity.CENTER_HORIZONTAL
            else Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            bar.layoutParams = lp
        })
        addView(bar, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = (4 * density).toInt()
        })
        grid = initial
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        getLocationOnScreen(offset)
        val ox = -offset[0].toFloat(); val oy = -offset[1].toFloat()
        val g = grid
        for (i in 1 until g.cols) { val x = g.left + i * g.cellW + ox; c.drawLine(x, g.top + oy, x, g.bottom + oy, thin) }
        for (i in 1 until g.rows) { val y = g.top + i * g.cellH + oy; c.drawLine(g.left + ox, y, g.right + ox, y, thin) }
        c.drawRect(g.left + ox, g.top + oy, g.right + ox, g.bottom + oy, line)
        // tâm ô = chỗ sẽ bấm
        for (i in 0 until g.rows * g.cols) c.drawCircle(g.centerX(i) + ox, g.centerY(i) + oy, 3 * density, dot)
        val r = 11 * density
        for ((x, y) in corners()) c.drawCircle(x + ox, y + oy, r, knob)
    }

    private fun corners() = listOf(grid.left to grid.top, grid.right to grid.top, grid.left to grid.bottom, grid.right to grid.bottom)

    private var mode = -1 // 0..3 góc, 4 = cả khung
    private var lx = 0f; private var ly = 0f

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = e.rawX; val y = e.rawY
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                mode = -1
                val cs = corners()
                var best = 40 * density
                for (k in cs.indices) {
                    val d = hypot(cs[k].first - x, cs[k].second - y)
                    if (d < best) { best = d; mode = k }
                }
                if (mode < 0 && x in grid.left..grid.right && y in grid.top..grid.bottom) mode = 4
                lx = x; ly = y
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = x - lx; val dy = y - ly
                lx = x; ly = y
                val g = grid
                grid = when (mode) {
                    0 -> g.copy(left = minOf(g.left + dx, g.right - 20), top = minOf(g.top + dy, g.bottom - 20))
                    1 -> g.copy(right = max(g.right + dx, g.left + 20), top = minOf(g.top + dy, g.bottom - 20))
                    2 -> g.copy(left = minOf(g.left + dx, g.right - 20), bottom = max(g.bottom + dy, g.top + 20))
                    3 -> g.copy(right = max(g.right + dx, g.left + 20), bottom = max(g.bottom + dy, g.top + 20))
                    4 -> g.copy(left = g.left + dx, right = g.right + dx, top = g.top + dy, bottom = g.bottom + dy)
                    else -> g
                }
            }
            MotionEvent.ACTION_UP -> mode = -1
        }
        return true
    }
}
