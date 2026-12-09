package vn.noithu.onetbot

import android.content.Context
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Chụp màn hình và chạm bằng root (cần bật Root trong cài đặt giả lập).
 * LDPlayer vẽ game bằng GPU máy thật nên MediaProjection thường thấy màn đen,
 * còn `screencap` (cùng cách LDPlayer/adb chụp) thì thấy game. Chạm bằng `input tap`
 * đi thẳng vào hệ thống như chạm thật.
 * Dùng một phiên `su` chạy suốt để khỏi hỏi quyền/khởi động lại su mỗi lần.
 */
object RootCapture {
    @Volatile private var available: Boolean? = null
    var shellCmd = "su"
    private var proc: Process? = null
    private var stdin: OutputStream? = null
    private val lines = LinkedBlockingQueue<String>()
    private var seq = 0
    /** Các chỗ thử ghi ảnh (root ghi, app đọc); chỗ nào hỏng thì chuyển sang chỗ kế tiếp. */
    private val rawFiles = ArrayList<File>()
    private var fileIdx = 0
    private val rawFile get() = rawFiles[fileIdx % rawFiles.size]
    @Volatile var failures = 0; private set
    private var okCount = 0
    private var diagCount = 0

    fun init(ctx: Context) {
        if (rawFiles.isNotEmpty()) return
        rawFiles += File(ctx.cacheDir, "sc.raw")
        ctx.externalCacheDir?.let { rawFiles += File(it, "sc.raw") }
        rawFiles += File("/sdcard/Download/onetbot_sc.raw")
        rawFiles += File("/data/local/tmp/onetbot_sc.raw")
    }

    fun isAvailable(): Boolean {
        available?.let { return it }
        val ok = try {
            val hasSu = listOf("/system/xbin/su", "/system/bin/su", "/sbin/su", "/su/bin/su", "/system/sbin/su")
                .any { File(it).exists() }
            hasSu && run("id", 20_000)?.contains("uid=0") == true
        } catch (t: Throwable) { Logger.e("kiểm tra su lỗi", t); false }
        Logger.i("Root (su): ${if (ok) "CÓ" else "không có"}")
        available = ok
        return ok
    }

    @Synchronized private fun ensureShell(): Boolean {
        proc?.let { p ->
            try { p.exitValue(); proc = null } catch (_: IllegalThreadStateException) { return true }
        }
        return try {
            val p = ProcessBuilder(shellCmd).redirectErrorStream(true).start()
            proc = p; stdin = p.outputStream; lines.clear()
            Thread({
                try {
                    val r = BufferedReader(InputStreamReader(p.inputStream))
                    while (true) { val l = r.readLine() ?: break; lines.offer(l) }
                } catch (_: Throwable) {}
                lines.offer("\u0000EOF")
            }, "su-reader").apply { isDaemon = true }.start()
            true
        } catch (t: Throwable) { Logger.e("không mở được su", t); proc = null; false }
    }

    /** Chạy lệnh trong phiên su, trả về output (null nếu lỗi/quá giờ). */
    @Synchronized fun run(cmd: String, timeoutMs: Long = 5000): String? {
        if (!ensureShell()) return null
        val n = ++seq
        val marker = "__onet_done_${n}__"
        return try {
            // dấu kết thúc được ghép trong shell để dòng lệnh (nếu bị in lại) không trùng dấu
            stdin!!.write("$cmd\necho __onet_do\"\"ne_${n}__\n".toByteArray())
            stdin!!.flush()
            val sb = StringBuilder()
            val end = System.currentTimeMillis() + timeoutMs
            while (true) {
                val left = end - System.currentTimeMillis()
                if (left <= 0) { Logger.w("su quá giờ: $cmd"); kill(); return null }
                val l = lines.poll(left, TimeUnit.MILLISECONDS) ?: continue
                if (l == "\u0000EOF") { Logger.w("phiên su đã đóng (bị từ chối?) khi chạy: $cmd → $sb"); proc = null; return null }
                if (l.endsWith(marker)) { sb.append(l.removeSuffix(marker)); break }
                sb.append(l).append('\n')
            }
            sb.toString()
        } catch (t: Throwable) { Logger.e("su lỗi: $cmd", t); kill(); null }
    }

    private fun kill() { try { proc?.destroy() } catch (_: Throwable) {}; proc = null }

    /** Chạm bằng `input tap` (chạy tuần tự các điểm). */
    fun tap(points: List<Pair<Float, Float>>): Boolean {
        val cmd = points.joinToString("; ") { "input tap ${it.first.toInt()} ${it.second.toInt()}" }
        return run(cmd, 8000) != null
    }

    /** screencap ra file thô trong cache của app rồi đọc: header (w,h,format[,dataspace]) + RGBA. */
    fun grab(): BotService.Frame? {
        try {
            if (rawFiles.isEmpty()) return null
            val f = rawFile
            val path = f.absolutePath
            val t0 = System.currentTimeMillis()
            val out = run("rm -f $path; screencap $path; chmod 666 $path", 8000) ?: run { failures++; return null }
            if (!f.exists() || f.length() < 16) {
                failures++
                if (diagCount < 4) {
                    diagCount++
                    val diag = run("id; getenforce; ls -lZ ${f.parent}; screencap $path; echo rc=\$?; ls -lZ $path", 10000)
                    Logger.w("screencap không đọc được file $path (lần $failures, app thấy exists=${f.exists()} len=${f.length()}), " +
                        "output='${out.take(200)}', chẩn đoán:\n$diag")
                } else if (failures % 20 == 0) Logger.w("screencap vẫn lỗi (lần $failures) $path")
                // đổi chỗ ghi file cho lần sau
                fileIdx++
                Logger.i("Thử chỗ ghi ảnh khác: ${rawFile.absolutePath}")
                return null
            }
            val buf = rawFile.readBytes()
            fun le(o: Int) = (buf[o].toInt() and 255) or ((buf[o + 1].toInt() and 255) shl 8) or
                ((buf[o + 2].toInt() and 255) shl 16) or ((buf[o + 3].toInt() and 255) shl 24)
            val w = le(0); val h = le(4); val fmt = le(8)
            if (w <= 0 || h <= 0 || w > 8000 || h > 8000) { failures++; Logger.w("screencap header lạ $w x $h"); return null }
            if (fmt != 1 && fmt != 2 && fmt != 5) { failures++; Logger.w("screencap định dạng $fmt chưa hỗ trợ"); return null }
            val n = w * h * 4
            // Android 9+ có thêm 4 byte dataspace sau header
            val off = when (buf.size - n) { 16 -> 16; 12 -> 12; else -> { failures++; Logger.w("screencap kích thước lạ ${buf.size} cho $w x $h"); return null } }
            val px = IntArray(w * h)
            var j = off
            val bgra = fmt == 5
            for (i in px.indices) {
                val a = buf[j].toInt() and 255; val b = buf[j + 1].toInt() and 255; val c = buf[j + 2].toInt() and 255
                px[i] = if (bgra) (0xFF shl 24) or (c shl 16) or (b shl 8) or a
                else (0xFF shl 24) or (a shl 16) or (b shl 8) or c
                j += 4
            }
            failures = 0
            val fr = BotService.Frame(px, w, h)
            okCount++
            if (okCount <= 2 || okCount % 200 == 0) Logger.i("screencap root OK #$okCount: ${w}x$h fmt=$fmt ${System.currentTimeMillis() - t0}ms, file=$path, đen=${isBlack(fr)}")
            return fr
        } catch (t: Throwable) {
            failures++
            Logger.e("screencap root lỗi", t)
            return null
        }
    }

    /** Ảnh gần như đen hoàn toàn ở vùng giữa màn hình (MediaProjection không thấy game). */
    fun isBlack(f: BotService.Frame): Boolean {
        var dark = 0; var total = 0
        val x0 = f.w / 10; val x1 = f.w * 9 / 10; val y0 = f.h / 5; val y1 = f.h * 9 / 10
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                val c = f.px[y * f.w + x]
                val m = maxOf((c shr 16) and 255, (c shr 8) and 255, c and 255)
                if (m < 20) dark++
                total++
                x += 23
            }
            y += 23
        }
        return total > 0 && dark > total * 0.97
    }
}
