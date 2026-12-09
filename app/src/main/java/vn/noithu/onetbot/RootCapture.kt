package vn.noithu.onetbot

import java.io.DataInputStream
import java.io.File

/**
 * Chụp màn hình bằng `su -c screencap` (cần bật Root trong cài đặt giả lập).
 * Dùng khi MediaProjection trả ảnh đen (LDPlayer vẽ game bằng GPU của máy thật nên
 * màn hình ảo của MediaProjection không thấy game, còn screencap thì thấy).
 */
object RootCapture {
    @Volatile private var available: Boolean? = null

    fun isAvailable(): Boolean {
        available?.let { return it }
        val ok = try {
            val hasSu = listOf("/system/xbin/su", "/system/bin/su", "/sbin/su", "/su/bin/su", "/system/sbin/su")
                .any { File(it).exists() }
            if (!hasSu) false else {
                val p = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
                val out = p.inputStream.bufferedReader().readText()
                p.waitFor()
                out.contains("uid=0")
            }
        } catch (t: Throwable) { false }
        Logger.i("Root (su): ${if (ok) "CÓ" else "không có"}")
        available = ok
        return ok
    }

    /** Ảnh thô của screencap: header (w,h,format[,dataspace]) + w*h*4 byte RGBA. */
    fun grab(): BotService.Frame? {
        var p: Process? = null
        try {
            p = ProcessBuilder("su", "-c", "screencap").start()
            val inp = DataInputStream(p.inputStream.buffered(1 shl 16))
            val hdr = ByteArray(12)
            inp.readFully(hdr)
            fun le(o: Int) = (hdr[o].toInt() and 255) or ((hdr[o + 1].toInt() and 255) shl 8) or
                ((hdr[o + 2].toInt() and 255) shl 16) or ((hdr[o + 3].toInt() and 255) shl 24)
            val w = le(0); val h = le(4); val fmt = le(8)
            if (w <= 0 || h <= 0 || w > 8000 || h > 8000) { Logger.w("screencap header lạ $w x $h"); return null }
            if (fmt != 1 && fmt != 2 && fmt != 5) { Logger.w("screencap định dạng $fmt chưa hỗ trợ"); return null }
            val n = w * h * 4
            val buf = ByteArray(n + 4)
            var got = 0
            while (got < buf.size) {
                val r = inp.read(buf, got, buf.size - got)
                if (r < 0) break
                got += r
            }
            // Android 10+ có thêm 4 byte dataspace sau header
            val off = when (got) { n + 4 -> 4; n -> 0; else -> { Logger.w("screencap thiếu dữ liệu $got/$n"); return null } }
            val px = IntArray(w * h)
            var j = off
            val bgra = fmt == 5
            for (i in px.indices) {
                val a = buf[j].toInt() and 255; val b = buf[j + 1].toInt() and 255; val c = buf[j + 2].toInt() and 255
                px[i] = if (bgra) (0xFF shl 24) or (c shl 16) or (b shl 8) or a
                else (0xFF shl 24) or (a shl 16) or (b shl 8) or c
                j += 4
            }
            return BotService.Frame(px, w, h)
        } catch (t: Throwable) {
            Logger.e("screencap root lỗi", t)
            return null
        } finally {
            try { p?.destroy() } catch (_: Throwable) {}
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
