package vn.noithu.onetbot

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.util.Log
import vn.noithu.onetbot.core.Grid
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Ghi log + ảnh debug ra thư mục dễ lấy:
 *  1. /mnt/shared/Pictures/OnetBot  (thư mục chia sẻ của giả lập LDPlayer → ổ D: trên Windows)
 *  2. /sdcard/Pictures/OnetBot
 *  3. thư mục riêng của app (Android/data/vn.noithu.onetbot/files/OnetBot)
 */
object Logger {
    private const val TAG = "OnetBot"
    private val io = Executors.newSingleThreadExecutor()
    @Volatile var dir: File? = null
        private set
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    private var chosen = Int.MAX_VALUE

    /** Gọi lại được nhiều lần: nếu vừa được cấp quyền thì chuyển sang thư mục ưu tiên hơn. */
    @Volatile private var appCtx: Context? = null

    fun lastCrash(ctx: Context): String? = ctx.getSharedPreferences("crash", Context.MODE_PRIVATE).getString("last", null)
    fun clearCrash(ctx: Context) = ctx.getSharedPreferences("crash", Context.MODE_PRIVATE).edit().remove("last").apply()

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        installCrashHandler()
        if (chosen == 0) return
        val candidates = listOfNotNull(
            File("/mnt/shared/Pictures/OnetBot"),
            File("/sdcard/Download/OnetBot"),
            ctx.getExternalFilesDir(null)?.let { File(it, "OnetBot") },
            File(ctx.filesDir, "OnetBot"),
        )
        val before = dir
        for ((idx, d) in candidates.withIndex()) {
            if (idx >= chosen) break
            try {
                d.mkdirs()
                val t = File(d, ".test")
                t.writeText("ok"); t.delete()
                dir = d; chosen = idx
                break
            } catch (e: Throwable) {
                Log.w(TAG, "không ghi được vào $d: ${e.message}")
            }
        }
        if (dir == before) return
        val dm = ctx.resources.displayMetrics
        i("===== Onet Bot khởi động ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())} =====")
        i("Thiết bị: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), " +
            "màn ${dm.widthPixels}x${dm.heightPixels} dpi=${dm.densityDpi}, thư mục log=${dir}")
    }

    private var handlerInstalled = false

    /** Ghi lại mọi lỗi làm văng app vào log.txt (ghi đồng bộ trước khi app đóng). */
    fun installCrashHandler() {
        if (handlerInstalled) return
        handlerInstalled = true
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { th, ex ->
            try {
                appCtx?.getSharedPreferences("crash", Context.MODE_PRIVATE)?.edit()
                    ?.putString("last", "${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())} luồng ${th.name}\n" +
                        "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) ${Build.MODEL}\n" + Log.getStackTraceString(ex).take(6000))
                    ?.commit()
            } catch (_: Throwable) {}
            try {
                val d = dir
                if (d != null) FileOutputStream(File(d, "log.txt"), true).use {
                    it.write("${fmt.format(Date())} CRASH luồng ${th.name}\n${Log.getStackTraceString(ex)}\n".toByteArray())
                }
            } catch (_: Throwable) {}
            prev?.uncaughtException(th, ex)
        }
    }

    fun i(msg: String) = write("I", msg, null)
    fun w(msg: String) = write("W", msg, null)
    fun e(msg: String, t: Throwable? = null) = write("E", msg, t)

    private fun write(level: String, msg: String, t: Throwable?) {
        if (level == "E") Log.e(TAG, msg, t) else Log.i(TAG, msg)
        val line = "${fmt.format(Date())} $level $msg" + (t?.let { "\n" + Log.getStackTraceString(it) } ?: "") + "\n"
        val d = dir ?: return
        io.execute {
            try {
                val f = File(d, "log.txt")
                if (f.length() > 2_000_000) f.renameTo(File(d, "log_old.txt"))
                FileOutputStream(f, true).use { it.write(line.toByteArray()) }
            } catch (_: Throwable) {}
        }
    }

    /** Lưu ảnh chụp kèm lưới + nhãn đã nhận diện (để kiểm tra). */
    private val pending = java.util.concurrent.atomic.AtomicInteger(0)
    private val lastSaved = HashMap<String, Long>()

    /**
     * Lưu ảnh debug. Giới hạn: mỗi tên tối đa 1 lần / 15 giây, chỉ 1 ảnh chờ ghi tại một thời điểm,
     * ảnh được thu nhỏ trước khi giữ lại (tránh tràn bộ nhớ khi chạy lâu).
     */
    fun saveFrame(name: String, px: IntArray, w: Int, h: Int, grid: Grid? = null, cells: IntArray? = null) {
        val d = dir ?: return
        val now = android.os.SystemClock.uptimeMillis()
        synchronized(lastSaved) {
            if (now - (lastSaved[name] ?: -100_000L) < 15_000) return
            if (pending.get() > 0) return
            lastSaved[name] = now
            pending.incrementAndGet()
        }
        val copy: Bitmap
        try {
            val full = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
            val scale = minOf(1f, 1280f / maxOf(w, h))
            copy = if (scale < 1f) Bitmap.createScaledBitmap(full, (w * scale).toInt(), (h * scale).toInt(), true).also { full.recycle() }
            else full.copy(Bitmap.Config.ARGB_8888, true).also { full.recycle() }
        } catch (t: Throwable) { pending.decrementAndGet(); return }
        val sc = copy.width.toFloat() / w
        io.execute {
            try {
                val bmp = copy
                if (grid != null) {
                    val c = Canvas(bmp)
                    c.scale(sc, sc)
                    val line = Paint().apply { color = Color.GREEN; strokeWidth = 2f; style = Paint.Style.STROKE }
                    val txt = Paint().apply { color = Color.RED; textSize = grid.cellH * 0.32f; isFakeBoldText = true }
                    val bg = Paint().apply { color = 0xCCFFFFFF.toInt() }
                    for (i in 0..grid.cols) { val x = grid.left + i * grid.cellW; c.drawLine(x, grid.top, x, grid.bottom, line) }
                    for (i in 0..grid.rows) { val y = grid.top + i * grid.cellH; c.drawLine(grid.left, y, grid.right, y, line) }
                    if (cells != null) for (i in cells.indices) {
                        val t = if (cells[i] == 0) "·" else cells[i].toString()
                        val x = grid.centerX(i) - grid.cellW * 0.4f; val y = grid.top + (i / grid.cols) * grid.cellH + grid.cellH * 0.35f
                        c.drawRect(x - 2, y - txt.textSize, x + txt.measureText(t) + 2, y + 4, bg)
                        c.drawText(t, x, y, txt)
                    }
                }
                FileOutputStream(File(d, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bmp.recycle()
            } catch (t: Throwable) { Log.e(TAG, "saveFrame", t) }
            finally { pending.decrementAndGet() }
        }
    }
}
