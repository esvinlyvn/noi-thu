package vn.noithu.onetbot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.Gravity as VGravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import vn.noithu.onetbot.core.Gravity
import vn.noithu.onetbot.core.Grid
import vn.noithu.onetbot.core.Move
import vn.noithu.onetbot.core.Solver
import vn.noithu.onetbot.core.Vision
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Dịch vụ trợ năng: hiện nút nổi, tự chụp màn hình (takeScreenshot), tự tính nước, tự bấm (dispatchGesture).
 */
class BotService : AccessibilityService() {

    class Frame(val px: IntArray, val w: Int, val h: Int)

    private val main = Handler(Looper.getMainLooper())
    private val cbExec = Executors.newSingleThreadExecutor()
    private lateinit var wm: WindowManager
    private lateinit var prefs: Prefs

    private var panel: LinearLayout? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var status: TextView? = null
    private var playBtn: Button? = null
    private var editor: GridEditView? = null

    private val running = AtomicBoolean(false)
    fun isRunning() = running.get()
    private var worker: Thread? = null
    private var lastShotAt = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = Prefs(this)
        Logger.init(this)
        Logger.i("Dịch vụ trợ năng đã kết nối")
        showPanel()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() { stopBot("Bị hệ thống ngắt") }

    override fun onDestroy() {
        running.set(false)
        instance = null
        removeEditor()
        panel?.let { runCatching { wm.removeView(it) } }
        panel = null
        cbExec.shutdownNow()
        super.onDestroy()
    }

    // ================================================================ lớp phủ nút nổi

    /** Chạy trên luồng giao diện, nuốt lỗi (ghi log) để không làm văng dịch vụ. */
    private fun ui(f: () -> Unit) {
        main.post { try { f() } catch (t: Throwable) { Logger.e("Lỗi giao diện", t) } }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun overlayParams(w: Int, h: Int, touchable: Boolean = true) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT,
    ).apply {
        if (Build.VERSION.SDK_INT >= 30) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        else if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }

    /** Kích thước màn hình thật theo hướng hiện tại (chạy được cả Android 7–9). */
    private fun screenSize(): Pair<Int, Int> {
        val dm = android.util.DisplayMetrics()
        @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(dm)
        return dm.widthPixels to dm.heightPixels
    }

    private fun smallButton(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        textSize = 15f
        setTextColor(Color.WHITE)
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        setPadding(dp(8), dp(4), dp(8), dp(4))
        background = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(0xFF1E88E5.toInt()) }
        setOnClickListener {
            try { onClick() } catch (t: Throwable) { Logger.e("Lỗi nút $text", t); setStatus("Lỗi: ${t.message}") }
        }
        layoutParams = LinearLayout.LayoutParams(dp(40), dp(36)).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
    }

    @SuppressLint("ClickableViewAccessibility", "SetTextI18n")
    fun showPanel() {
        if (panel != null) { clampPanel(); return }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(0xCC202020.toInt()) }
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val handle = TextView(this).apply {
            text = "⠿"; textSize = 20f; setTextColor(Color.LTGRAY)
            gravity = VGravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(36))
        }
        playBtn = smallButton("▶") { if (running.get()) stopBot("Đã dừng") else startBot() }
        val gridBtn = smallButton("▦") { openEditor() }
        val hideBtn = smallButton("✕") { stopBot("Đã dừng"); hidePanel() }
        compactViews = listOf(handle, gridBtn, hideBtn)
        row.addView(handle); row.addView(playBtn); row.addView(gridBtn); row.addView(hideBtn)
        status = TextView(this).apply {
            textSize = 11f; setTextColor(Color.WHITE)
            text = "Sẵn sàng. ▦ chỉnh lưới, ▶ chạy"
            maxWidth = dp(190)
        }
        root.addView(row); root.addView(status)

        val lp = overlayParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT).apply {
            gravity = VGravity.TOP or VGravity.START
            x = 0; y = dp(80)
        }
        // kéo thả bằng tay cầm
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0
        handle.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = ox + (e.rawX - sx).toInt(); lp.y = oy + (e.rawY - sy).toInt()
                    runCatching { wm.updateViewLayout(root, lp) }
                }
            }
            true
        }
        wm.addView(root, lp)
        panel = root; panelParams = lp
    }

    private var compactViews: List<View> = emptyList()

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        main.postDelayed({ runCatching { clampPanel() } }, 300)
    }

    /** Giữ nút nổi luôn nằm trong màn hình (sau khi xoay ngang/dọc). */
    private fun clampPanel() {
        val p = panel ?: return
        val lp = panelParams ?: return
        val (sw, sh) = screenSize()
        val pw = if (p.width > 0) p.width else dp(180)
        val ph = if (p.height > 0) p.height else dp(60)
        val nx = lp.x.coerceIn(0, maxOf(0, sw - pw))
        val ny = lp.y.coerceIn(0, maxOf(0, sh - ph))
        if (nx != lp.x || ny != lp.y) {
            lp.x = nx; lp.y = ny
            runCatching { wm.updateViewLayout(p, lp) }
        }
    }

    /** Khi đang chạy chỉ để lại nút ❚❚ nhỏ (để không đè lên bàn cờ / không lọt vào ảnh chụp). */
    private fun setCompact(on: Boolean) {
        ui {
            for (v in compactViews) v.visibility = if (on) View.GONE else View.VISIBLE
            status?.visibility = if (on) View.GONE else View.VISIBLE
        }
    }

    /** Tắt hẳn nút nổi. Mở lại app Onet Bot để hiện lại. */
    fun hidePanel() {
        removeEditor()
        panel?.let { runCatching { wm.removeView(it) } }
        panel = null; panelParams = null; status = null; playBtn = null
        Logger.i("Đã tắt nút nổi")
    }

    fun setStatus(s: String) {
        Logger.i("[trạng thái] " + s.replace("\n", " | "))
        ui { status?.text = s }
    }

    private fun panelRect(): Rect? {
        val p = panel ?: return null
        if (!p.isAttachedToWindow) return null
        val loc = IntArray(2); p.getLocationOnScreen(loc)
        return Rect(loc[0], loc[1], loc[0] + p.width, loc[1] + p.height)
    }

    /** Đưa bảng điều khiển ra góc không đè lên bàn cờ (để không chặn cú bấm / không lọt vào ảnh). */
    private fun movePanelOffBoard(g: Grid, sw: Int, sh: Int) {
        val p = panel ?: return
        val lp = panelParams ?: return
        val pw = p.width; val ph = p.height
        val board = Rect(g.left.toInt(), g.top.toInt(), g.right.toInt(), g.bottom.toInt())
        val corners = listOf(0 to 0, sw - pw to 0, 0 to sh - ph, sw - pw to sh - ph, 0 to (sh - ph) / 2, sw - pw to (sh - ph) / 2)
        var best = corners[0]; var bestArea = Long.MAX_VALUE
        for ((x, y) in corners) {
            val r = Rect(x, y, x + pw, y + ph)
            val area = if (r.intersect(board)) r.width().toLong() * r.height() else 0L
            if (area < bestArea) { bestArea = area; best = x to y }
        }
        val loc = IntArray(2); p.getLocationOnScreen(loc)
        // lp.x/y là toạ độ cửa sổ; bù chênh lệch với toạ độ màn hình
        val dx = loc[0] - lp.x; val dy = loc[1] - lp.y
        lp.x = best.first - dx; lp.y = best.second - dy
        runCatching { wm.updateViewLayout(p, lp) }
    }

    // ================================================================ chỉnh lưới

    private fun openEditor() {
        if (editor != null) return
        stopBot("Đang chụp màn hình để chỉnh lưới…")
        Thread {
            try {
                // ẩn bảng điều khiển để không lọt vào ảnh
                ui { panel?.alpha = 0f }
                Thread.sleep(150)
                val f = capture()
                ui { panel?.alpha = 1f }
                if (f == null) { if (!waitingProjection()) setStatus("Không chụp được màn hình – xem log.txt"); return@Thread }
                val saved = prefs.grid(f.w, f.h)
                val auto = Vision.detectGrid(f.px, f.w, f.h)
                Logger.i("Chỉnh lưới: ảnh ${f.w}x${f.h}, lưới đã lưu=$saved, tự dò=$auto")
                val g = saved ?: auto ?: Grid(f.w * 0.1f, f.h * 0.1f, f.w * 0.9f, f.h * 0.9f, 8, 14)
                val rd = Vision.readBoard(f.px, f.w, f.h, g, prefs.matchThreshold, prefs.maxGroup)
                Logger.saveFrame("chinh_luoi", f.px, f.w, f.h, g, rd.cells)
                if (auto == null && saved == null) setStatus("Không tự dò được bàn cờ – hãy kéo khung xanh trùng bàn cờ")
                ui {
                    try { showEditor(f, g) } catch (t: Throwable) {
                        Logger.e("Mở màn chỉnh lưới lỗi", t); setStatus("Lỗi mở chỉnh lưới: ${t.message}")
                    }
                }
            } catch (t: Throwable) {
                ui { panel?.alpha = 1f }
                Logger.e("Chỉnh lưới lỗi", t)
                setStatus("Lỗi chỉnh lưới: ${t.message}")
            }
        }.start()
    }

    private fun showEditor(f: Frame, g: Grid) {
        val v = GridEditView(this, g,
            onSave = { ng -> prefs.saveGrid(f.w, f.h, ng); Logger.i("Lưu lưới $ng cho ${f.w}x${f.h}"); removeEditor(); setStatus("Đã lưu lưới ${ng.rows}×${ng.cols}") },
            onCancel = { removeEditor() },
            onAuto = { view ->
                val d = runCatching { Vision.detectGrid(f.px, f.w, f.h) }.getOrNull()
                if (d != null) view.grid = d else setStatus("Tự dò thất bại – kéo khung bằng tay")
            },
        )
        val lp = overlayParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        lp.gravity = VGravity.TOP or VGravity.START
        wm.addView(v, lp)
        editor = v
        panel?.visibility = View.GONE
    }

    private fun removeEditor() {
        editor?.let { runCatching { wm.removeView(it) } }
        editor = null
        panel?.visibility = View.VISIBLE
    }

    // ================================================================ chụp & bấm

    @Volatile private var a11yCaptureBroken = false
    @Volatile private var useRoot = false
    @Volatile private var rootChecked = false
    private var blackFrames = 0
    private var projectionAsked = 0L
    /** đang chờ người dùng bấm "Bắt đầu ngay" → không báo lỗi chụp */
    private fun waitingProjection() = ProjectionService.instance == null && projectionAsked != 0L &&
        SystemClock.uptimeMillis() - projectionAsked < 30000

    /**
     * Chụp màn hình: ưu tiên MediaProjection nếu đã cấp; nếu không dùng takeScreenshot của Trợ năng.
     * Trợ năng lỗi liên tục → tự mở hộp thoại xin quyền chụp màn hình (MediaProjection).
     */
    fun capture(): Frame? {
        if (useRoot) {
            RootCapture.grab()?.let { return it }
            Logger.w("screencap root không chụp được, thử cách khác")
        }
        ProjectionService.instance?.let { ps ->
            try {
                val f = ps.grab()
                if (f != null) {
                    if (RootCapture.isBlack(f)) {
                        blackFrames++
                        if (blackFrames == 1 || blackFrames % 20 == 0) Logger.w("MediaProjection trả ảnh ĐEN (lần $blackFrames) – giả lập không cho chụp game")
                        if (!rootChecked) {
                            rootChecked = true
                            if (RootCapture.isAvailable()) {
                                RootCapture.grab()?.let { r ->
                                    useRoot = true
                                    Logger.i("Chuyển sang chụp bằng root (screencap), ảnh ${r.w}x${r.h}, đen=${RootCapture.isBlack(r)}")
                                    return r
                                }
                            }
                        }
                        if (!useRoot) setStatus("Ảnh chụp bị ĐEN – bật Root trong cài đặt LDPlayer rồi khởi động lại giả lập (xem app)")
                    } else blackFrames = 0
                    return f
                }
                Logger.w("MediaProjection chưa có khung hình")
            } catch (t: Throwable) { Logger.e("MediaProjection grab lỗi", t) }
        }
        // chưa có MediaProjection nhưng có root → dùng luôn root, khỏi xin quyền
        if (Build.VERSION.SDK_INT < 30 && !rootChecked) {
            rootChecked = true
            if (RootCapture.isAvailable()) RootCapture.grab()?.let { useRoot = true; Logger.i("Chụp bằng root (screencap)"); return it }
        }
        // takeScreenshot của Trợ năng chỉ có từ Android 11
        if (Build.VERSION.SDK_INT >= 30 && !a11yCaptureBroken) {
            val f = captureA11y()
            if (f != null) return f
            a11yCaptureBroken = true
            Logger.w("takeScreenshot của Trợ năng không dùng được → chuyển sang MediaProjection")
        }
        requestProjection()
        return null
    }

    private fun requestProjection() {
        val now = SystemClock.uptimeMillis()
        if (now - projectionAsked < 15000) return
        projectionAsked = now
        setStatus("Cần cấp quyền chụp màn hình – bấm \"Bắt đầu ngay\" trong hộp thoại")
        try {
            startActivity(android.content.Intent(this, MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_REQ_PROJECTION, true))
        } catch (t: Throwable) { Logger.e("Không mở được hộp thoại xin quyền", t) }
    }

    private fun errName(c: Int) = when (c) {
        ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR -> "INTERNAL_ERROR"
        ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS -> "NO_ACCESSIBILITY_ACCESS"
        ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> "INTERVAL_TIME_SHORT"
        ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY -> "INVALID_DISPLAY"
        ERROR_TAKE_SCREENSHOT_INVALID_WINDOW -> "INVALID_WINDOW"
        ERROR_TAKE_SCREENSHOT_SECURE_WINDOW -> "SECURE_WINDOW"
        -1 -> "hết thời gian chờ"
        -2 -> "chuyển ảnh HardwareBuffer thất bại"
        else -> "code $c"
    }

    @android.annotation.TargetApi(30)
    private fun captureA11y(): Frame? {
        for (attempt in 0 until 4) {
            val wait = 340 - (SystemClock.uptimeMillis() - lastShotAt)
            if (wait > 0) Thread.sleep(wait)
            lastShotAt = SystemClock.uptimeMillis()
            var out: Frame? = null
            var code = -1
            val latch = CountDownLatch(1)
            try {
                takeScreenshot(Display.DEFAULT_DISPLAY, cbExec, object : TakeScreenshotCallback {
                    override fun onSuccess(res: ScreenshotResult) {
                        try {
                            val hb = res.hardwareBuffer
                            val hw = Bitmap.wrapHardwareBuffer(hb, res.colorSpace)
                            val bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
                            hb.close(); hw?.recycle()
                            if (bmp != null) {
                                val px = IntArray(bmp.width * bmp.height)
                                bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                                out = Frame(px, bmp.width, bmp.height)
                                bmp.recycle()
                            } else {
                                code = -2
                                Logger.w("wrapHardwareBuffer=${hw != null}, copy=null, buffer ${hb.width}x${hb.height} fmt=${hb.format}")
                            }
                        } catch (t: Throwable) { code = -2; Logger.e("xử lý ảnh chụp lỗi", t) }
                        latch.countDown()
                    }
                    override fun onFailure(errorCode: Int) { code = errorCode; latch.countDown() }
                })
            } catch (t: Throwable) {
                Logger.e("takeScreenshot ném lỗi", t); return null
            }
            latch.await(3, TimeUnit.SECONDS)
            if (out != null) return out
            Logger.w("takeScreenshot thất bại lần ${attempt + 1}: ${errName(code)}")
            if (code == -1) return null   // treo không trả lời: giả lập thường bị vậy → dùng MediaProjection
            if (code == ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS || code == ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR || code == -2) {
                if (attempt >= 1) return null
            }
            Thread.sleep(250)
        }
        return null
    }

    private fun tap(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gd = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 45))
            .build()
        val latch = CountDownLatch(1)
        var ok = false
        ui {
            val sent = dispatchGesture(gd, object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { ok = true; latch.countDown() }
                override fun onCancelled(g: GestureDescription?) { latch.countDown() }
            }, null)
            if (!sent) latch.countDown()
        }
        latch.await(2, TimeUnit.SECONDS)
        return ok
    }

    /** Ẩn tạm bảng điều khiển nếu nó đè lên bàn cờ để ảnh chụp sạch. */
    private fun captureClean(g: Grid?): Frame? {
        val pr = panelRect()
        val overlaps = g != null && pr != null &&
            Rect.intersects(pr, Rect(g.left.toInt(), g.top.toInt(), g.right.toInt(), g.bottom.toInt()))
        if (overlaps) { ui { panel?.alpha = 0f }; Thread.sleep(120) }
        val f = capture()
        if (overlaps) ui { panel?.alpha = 1f }
        return f
    }

    // ================================================================ vòng chơi

    private fun startBot() {
        if (!running.compareAndSet(false, true)) return
        playBtn?.text = "❚❚"
        setCompact(true)
        worker = Thread({ loop() }, "onet-bot").also { it.start() }
    }

    fun stopBot(msg: String) {
        running.set(false)
        ui { playBtn?.text = "▶" }
        setCompact(false)
        main.postDelayed({ runCatching { clampPanel() } }, 200)
        setStatus(msg)
    }

    private fun loop() {
        val gravityScore = HashMap<Gravity, Int>()
        var gravity = Gravity.NONE
        var lastCells: IntArray? = null
        var lastMove: Move? = null
        val banned = HashSet<Long>()
        var idle = 0
        var movedPanel = false
        var moves = 0
        var scans = 0
        Logger.i("Bắt đầu chơi")

        fun resetLevel() {
            gravityScore.clear(); gravity = Gravity.NONE; banned.clear(); lastCells = null; lastMove = null
        }

        try {
            while (running.get()) {
                val probe = capture() ?: run { if (!waitingProjection()) setStatus("Không chụp được màn hình"); Thread.sleep(800); null } ?: continue
                if (!useRoot && RootCapture.isBlack(probe)) {
                    setStatus("Ảnh chụp bị ĐEN – bật Root trong cài đặt LDPlayer rồi khởi động lại giả lập (xem app)")
                    Thread.sleep(1500); continue
                }
                // dùng lưới đã lưu; chưa có thì tự dò mỗi lần (không tự lưu để tránh lưu nhầm lưới sai)
                val grid = prefs.grid(probe.w, probe.h) ?: Vision.detectGrid(probe.px, probe.w, probe.h)
                if (grid == null) {
                    Logger.saveFrame("khong_thay_ban", probe.px, probe.w, probe.h)
                    setStatus("Không thấy bàn cờ – bấm ▦ để chỉnh lưới"); Thread.sleep(1000); continue
                }
                if (!movedPanel) { Thread.sleep(150); ui { movePanelOffBoard(grid, probe.w, probe.h) }; movedPanel = true; Thread.sleep(250); continue }
                val frame = if (panelRect()?.let { Rect.intersects(it, Rect(grid.left.toInt(), grid.top.toInt(), grid.right.toInt(), grid.bottom.toInt())) } == true)
                    captureClean(grid) ?: continue else probe

                val read = Vision.readBoard(frame.px, frame.w, frame.h, grid, prefs.matchThreshold, prefs.maxGroup)
                val cells = read.cells
                val n = read.tiles
                scans++
                if (scans == 1 || scans % 20 == 0) Logger.saveFrame("quet_gan_nhat", frame.px, frame.w, frame.h, grid, cells)
                Logger.i("Quét #$scans: ảnh ${frame.w}x${frame.h} lưới ${grid.rows}x${grid.cols} ô=$n sáng=${read.brightTiles} lẻ=${read.oddGroups}")
                if (n == 0) {
                    idle++
                    setStatus("Bàn trống – chờ màn mới… (${moves} cặp đã ăn)")
                    resetLevel(); Thread.sleep(900); continue
                }
                // hộp thoại làm tối cả màn → gần như không còn ô nào có mặt gạch sáng
                if (read.brightTiles < n * 0.25) {
                    setStatus("Có hộp thoại/màn tối – tạm chờ"); Thread.sleep(900); continue
                }

                val solver = Solver(grid.rows, grid.cols)

                // ---- học kiểu trọng lực & phát hiện bấm hụt
                val prev = lastCells; val pm = lastMove
                if (prev != null && pm != null) {
                    val prevN = prev.count { it > 0 }
                    when {
                        n == prevN - 2 -> {
                            banned.clear()
                            for (g in solver.gravityCandidates(prev, pm, cells)) gravityScore[g] = (gravityScore[g] ?: 0) + 1
                            val best = gravityScore.maxByOrNull { it.value }
                            if (best != null) {
                                val top = gravityScore.filter { it.value == best.value }.keys
                                gravity = if (gravity in top) gravity else top.first()
                            }
                        }
                        n == prevN -> banned.add(Solver.pairKey(pm.a, pm.b))
                        n > prevN -> resetLevel()   // màn mới / đảo bàn
                        else -> banned.clear()
                    }
                }

                val plan = solver.plan(cells, gravity, prefs.budgetMs.toLong(), banned)
                Logger.i("Kế hoạch: trọng lực=$gravity trọn=${plan.complete} dài=${plan.moves.size} còn=${plan.remainingTiles} cấm=${banned.size}")
                if (plan.moves.isEmpty()) {
                    Logger.saveFrame("het_nuoc", frame.px, frame.w, frame.h, grid, cells)
                    setStatus("Hết nước nối ($n ô) – chờ game đảo bàn…")
                    lastCells = null; lastMove = null
                    banned.clear()
                    Thread.sleep(1200); continue
                }
                idle = 0
                val confident = (gravityScore[gravity] ?: 0) >= 2 &&
                    gravityScore.count { it.value == gravityScore[gravity] } == 1
                val batch = if (confident || gravity == Gravity.NONE && (gravityScore[Gravity.NONE] ?: 0) >= 2)
                    prefs.movesPerScan.coerceIn(1, 5) else 1

                setStatus(
                    "Ô:$n  loại:${cells.filter { it > 0 }.toSet().size}  lẻ:${read.oddGroups}\n" +
                        "Trọng lực:${gravity.vn()}  " +
                        (if (plan.complete) "giải trọn ${plan.moves.size} cặp" else "tốt nhất còn ${plan.remainingTiles} ô") +
                        "\nĐã ăn: $moves cặp"
                )

                var state = cells
                for (k in 0 until minOf(batch, plan.moves.size)) {
                    if (!running.get()) break
                    val m = plan.moves[k]
                    val t1 = tap(grid.centerX(m.a), grid.centerY(m.a))
                    Thread.sleep(prefs.tapGapMs.toLong())
                    val t2 = tap(grid.centerX(m.b), grid.centerY(m.b))
                    Logger.i("Bấm (${m.a / grid.cols},${m.a % grid.cols}) – (${m.b / grid.cols},${m.b % grid.cols}) loại ${state[m.a]} gesture=$t1/$t2")
                    moves++
                    lastCells = state; lastMove = m
                    state = solver.apply(state, m, gravity)
                    Thread.sleep(prefs.afterMoveMs.toLong())
                }
                if (batch > 1) { lastCells = null; lastMove = null } // nhiều nước/lần chụp: bỏ qua bước học
            }
        } catch (t: Throwable) {
            Logger.e("Lỗi vòng chơi", t)
            stopBot("Lỗi: ${t.message}")
        }
    }

    private fun Gravity.vn() = when (this) {
        Gravity.NONE -> "không"
        Gravity.DOWN -> "xuống"
        Gravity.UP -> "lên"
        Gravity.LEFT -> "trái"
        Gravity.RIGHT -> "phải"
        Gravity.SPLIT_V_OUT -> "tách dọc ra"
        Gravity.SPLIT_V_IN -> "dồn dọc vào"
        Gravity.SPLIT_H_OUT -> "tách ngang ra"
        Gravity.SPLIT_H_IN -> "dồn ngang vào"
    }

    companion object {
        const val TAG = "OnetBot"
        @Volatile var instance: BotService? = null
    }
}
