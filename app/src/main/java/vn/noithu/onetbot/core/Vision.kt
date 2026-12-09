package vn.noithu.onetbot.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Lưới bàn cờ trong toạ độ pixel màn hình. */
data class Grid(
    val left: Float, val top: Float, val right: Float, val bottom: Float,
    val rows: Int, val cols: Int,
) {
    val cellW get() = (right - left) / cols
    val cellH get() = (bottom - top) / rows
    fun centerX(i: Int) = left + (i % cols + 0.5f) * cellW
    fun centerY(i: Int) = top + (i / cols + 0.5f) * cellH
}

class BoardRead(
    /** 0 = trống, >0 = loại hình (nhãn chỉ có nghĩa trong 1 lần đọc). */
    val cells: IntArray,
    /** Số ô có mặt gạch sáng bình thường (thấp = đang có hộp thoại / màn tối). */
    val brightTiles: Int,
    val tiles: Int,
    /** Các nhóm có số lượng lẻ → nhận diện có thể sai. */
    val oddGroups: Int,
)

/**
 * Nhận diện bàn Pikachu / Onet: nền đen, mặt gạch xám sáng, đường lưới xanh.
 * Ảnh vào: mảng ARGB (Bitmap.getPixels), w × h.
 */
object Vision {

    private fun r(p: Int) = (p shr 16) and 0xff
    private fun g(p: Int) = (p shr 8) and 0xff
    private fun b(p: Int) = p and 0xff

    /** Pixel "mặt gạch": sáng, ít bão hoà (xám/xám xanh nhạt). */
    fun isFace(p: Int): Boolean {
        val r = r(p); val g = g(p); val b = b(p)
        val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
        return mn >= 175 && mx - mn <= 45
    }

    private fun lum(p: Int) = (r(p) * 3 + g(p) * 6 + b(p)) / 10

    // ------------------------------------------------------------ dò lưới tự động

    /**
     * Dò lưới: hộp bao các pixel mặt gạch + chu kỳ ô theo tự tương quan của profile.
     * Nên chạy khi bàn còn đầy (đầu màn). [skipTopFrac] bỏ qua thanh điểm/thời gian.
     */
    fun detectGrid(px: IntArray, w: Int, h: Int, skipTopFrac: Float = 0.04f): Grid? {
        val y0 = (h * skipTopFrac).toInt()
        // đường kẻ lưới chỉ rộng 1–3 px → đếm đủ độ phân giải theo trục cần đo
        val colCnt = IntArray(w)
        val rowCnt = IntArray(h)
        var y = y0
        while (y < h) {
            val base = y * w
            for (x in 0 until w) if (isFace(px[base + x])) colCnt[x]++
            y += 2
        }
        for (yy in y0 until h) {
            val base = yy * w
            var x = 0
            var c = 0
            while (x < w) { if (isFace(px[base + x])) c++; x += 2 }
            rowCnt[yy] = c
        }
        val maxC = colCnt.maxOrNull() ?: 0
        val maxR = rowCnt.maxOrNull() ?: 0
        if (maxC < 10 || maxR < 10) return null
        val (l, rgt) = span(colCnt, maxC * 0.12f) ?: return null
        val (t, btm) = span(rowCnt, maxR * 0.12f) ?: return null
        val bw = rgt - l + 1
        val bh = btm - t + 1
        if (bw < w / 8 || bh < h / 8) return null

        val px1 = period(colCnt, l, rgt)
        val py1 = period(rowCnt, t, btm)
        // ô thường gần vuông → dùng chéo để kiểm tra
        val pitchX: Float
        val pitchY: Float
        when {
            px1 != null && py1 != null -> { pitchX = px1; pitchY = py1 }
            px1 != null -> { pitchX = px1; pitchY = px1 * 1.15f }
            py1 != null -> { pitchY = py1; pitchX = py1 / 1.15f }
            else -> return null
        }
        val cols = max(2, (bw / pitchX).roundToInt())
        val rows = max(2, (bh / pitchY).roundToInt())
        // chặn kết quả vô lý (đang ở màn hình khác không phải bàn cờ)
        if (rows > MAX_DIM || cols > MAX_DIM || rows < 3 || cols < 3 || bw / cols < 16 || bh / rows < 16) return null
        return Grid(l.toFloat(), t.toFloat(), (rgt + 1).toFloat(), (btm + 1).toFloat(), rows, cols)
    }

    private fun span(a: IntArray, thr: Float): Pair<Int, Int>? {
        var s = -1; var e = -1
        for (i in a.indices) if (a[i] > thr) { if (s < 0) s = i; e = i }
        return if (s < 0) null else s to e
    }

    /**
     * Chu kỳ ô: tìm các "khe" (đường kẻ lưới giữa 2 ô) — nơi profile tụt sâu so với lân cận,
     * rồi lấy khoảng cách phổ biến giữa các khe liên tiếp.
     */
    private fun period(a: IntArray, s: Int, e: Int): Float? {
        val n = e - s + 1
        if (n < 40) return null
        // profile lấy mẫu bước 2 → gộp cặp
        val v = FloatArray(n) { a[s + it].toFloat() }
        val win = max(6, n / 30)
        val dips = ArrayList<Float>()
        var i = 0
        while (i < n) {
            val lo = max(0, i - win); val hi = min(n - 1, i + win)
            var localMax = 0f
            for (j in lo..hi) localMax = max(localMax, v[j])
            if (localMax > 0 && v[i] < localMax * 0.2f) {
                // gom một dải khe liên tiếp
                val st = i
                while (i + 1 < n && v[i + 1] < localMax * 0.2f) i++
                dips.add((st + i) / 2f)
            }
            i++
        }
        if (dips.size < 2) return null
        val diffs = ArrayList<Float>()
        for (k in 1 until dips.size) {
            val d = dips[k] - dips[k - 1]
            if (d >= max(8f, n / 40f)) diffs.add(d)
        }
        if (diffs.isEmpty()) return null
        // lấy khoảng cách nhỏ nhất "phổ biến" (ô trống có thể làm khe dài gấp đôi)
        diffs.sort()
        val med = diffs[diffs.size / 2]
        val base = diffs.filter { it <= med * 1.25f }
        val cand = if (base.isNotEmpty()) base else diffs
        val unit = cand[cand.size / 2]
        // tinh chỉnh: trung bình các khoảng ≈ unit
        val close = diffs.filter { abs(it - unit) < unit * 0.15f }
        return if (close.isNotEmpty()) close.average().toFloat() else unit
    }

    // ------------------------------------------------------------ đọc bàn cờ

    private const val FEAT = 8
    const val MAX_DIM = 30

    /**
     * Đọc từng ô. [matchThreshold]: sai khác trung bình (0..255) tối đa để coi 2 ô cùng hình.
     */
    fun readBoard(px: IntArray, w: Int, h: Int, grid: Grid, matchThreshold: Float = 15f, maxGroup: Int = 4): BoardRead {
        val n = grid.rows * grid.cols
        if (grid.rows < 1 || grid.cols < 1 || n > MAX_DIM * MAX_DIM || grid.cellW < 4f || grid.cellH < 4f)
            return BoardRead(IntArray(maxOf(0, n).coerceAtMost(MAX_DIM * MAX_DIM)), 0, 0, 0)
        val occupied = BooleanArray(n)
        val feats = arrayOfNulls<FloatArray>(n)
        var bright = 0
        for (i in 0 until n) {
            val cx0 = grid.left + (i % grid.cols) * grid.cellW
            val cy0 = grid.top + (i / grid.cols) * grid.cellH
            val stat = cellStats(px, w, h, cx0, cy0, grid.cellW, grid.cellH)
            if (stat.meanLum < 40f && stat.faceFrac < 0.05f) continue
            occupied[i] = true
            if (stat.faceFrac > 0.3f) bright++
            feats[i] = feature(px, w, h, cx0, cy0, grid.cellW, grid.cellH, stat.bg)
        }

        val labels = cluster(feats, matchThreshold, maxGroup)
        val sizes = labels.filter { it > 0 }.groupingBy { it }.eachCount().values
        val tiles = occupied.count { it }
        return BoardRead(labels, bright, tiles, sizes.count { it % 2 == 1 })
    }

    /**
     * Gom nhóm kiểu "average linkage": luôn gộp 2 nhóm gần nhau nhất (khoảng cách trung bình),
     * dừng khi khoảng cách vượt ngưỡng. Không gộp nếu nhóm mới vượt [maxGroup] ô
     * (Pikachu cổ điển: mỗi hình đúng 4 ô) → hai hình na ná nhau không bị nhập làm một.
     */
    fun cluster(feats: Array<FloatArray?>, threshold: Float, maxGroup: Int): IntArray {
        val idx = feats.indices.filter { feats[it] != null }
        val m = idx.size
        val labels = IntArray(feats.size)
        if (m == 0) return labels
        val d = Array(m) { FloatArray(m) }
        val big = threshold * 4
        for (a in 0 until m) for (b in a + 1 until m) {
            val v = dist(feats[idx[a]]!!, feats[idx[b]]!!, big).let { if (it == Float.MAX_VALUE) 1e6f else it }
            d[a][b] = v; d[b][a] = v
        }
        val members = Array(m) { mutableListOf(it) }
        val alive = BooleanArray(m) { true }
        val cap = if (maxGroup <= 0) Int.MAX_VALUE else maxGroup
        while (true) {
            var bi = -1; var bj = -1; var bd = Float.MAX_VALUE
            for (a in 0 until m) {
                if (!alive[a]) continue
                val ra = d[a]
                for (b in a + 1 until m) {
                    if (!alive[b] || ra[b] >= bd) continue
                    if (members[a].size + members[b].size > cap) continue
                    bd = ra[b]; bi = a; bj = b
                }
            }
            if (bi < 0 || bd > threshold) break
            // cập nhật khoảng cách trung bình
            val na = members[bi].size.toFloat(); val nb = members[bj].size.toFloat()
            for (k in 0 until m) {
                if (!alive[k] || k == bi || k == bj) continue
                val v = (d[bi][k] * na + d[bj][k] * nb) / (na + nb)
                d[bi][k] = v; d[k][bi] = v
            }
            members[bi].addAll(members[bj])
            alive[bj] = false
        }
        var label = 0
        for (a in 0 until m) if (alive[a]) {
            label++
            for (k in members[a]) labels[idx[k]] = label
        }
        return labels
    }

    class CellStat(val meanLum: Float, val faceFrac: Float, val bg: Int)

    fun cellStats(px: IntArray, w: Int, h: Int, x0: Float, y0: Float, cw: Float, ch: Float): CellStat {
        var lumSum = 0L; var cnt = 0; var face = 0
        var fr = 0L; var fg = 0L; var fb = 0L
        val samples = 16
        for (sy in 0 until samples) for (sx in 0 until samples) {
            val x = (x0 + cw * (0.1f + 0.8f * (sx + 0.5f) / samples)).toInt().coerceIn(0, w - 1)
            val y = (y0 + ch * (0.1f + 0.8f * (sy + 0.5f) / samples)).toInt().coerceIn(0, h - 1)
            val p = px[y * w + x]
            lumSum += lum(p); cnt++
            // vành ngoài: dùng để ước lượng màu nền của gạch (kể cả khi đang được chọn/tô sáng)
            val ring = sx == 0 || sy == 0 || sx == samples - 1 || sy == samples - 1
            if (isFace(p)) face++
            if (ring) { fr += r(p); fg += g(p); fb += b(p) }
        }
        val ringN = samples * 4 - 4
        val bg = (0xff shl 24) or ((fr / ringN).toInt() shl 16) or ((fg / ringN).toInt() shl 8) or (fb / ringN).toInt()
        return CellStat(lumSum.toFloat() / cnt, face.toFloat() / cnt, bg)
    }

    /**
     * Đặc trưng hình: lưới FEAT×FEAT, mỗi ô là trung bình màu của các pixel *không phải nền gạch*.
     * Pixel giống màu nền được thay bằng màu trung tính → ô đang được chọn (nền đổi màu)
     * vẫn khớp với ô cùng hình.
     */
    fun feature(px: IntArray, w: Int, h: Int, x0: Float, y0: Float, cw: Float, ch: Float, bg: Int): FloatArray {
        val f = FloatArray(FEAT * FEAT * 3)
        val inset = 0.13f
        val br = r(bg); val bgg = g(bg); val bb = b(bg)
        val ix0 = x0 + cw * inset; val iy0 = y0 + ch * inset
        val iw = cw * (1 - 2 * inset); val ih = ch * (1 - 2 * inset)
        val xs = max(0, ix0.toInt()); val xe = min(w - 1, (ix0 + iw).toInt())
        val ys = max(0, iy0.toInt()); val ye = min(h - 1, (iy0 + ih).toInt())
        val cnt = FloatArray(FEAT * FEAT)
        // trung bình toàn bộ pixel trong mỗi khối (chống răng cưa với hình pixel-art)
        for (y in ys..ye) {
            val gy = (((y + 0.5f) - iy0) / ih * FEAT).toInt().coerceIn(0, FEAT - 1)
            val base = y * w
            for (x in xs..xe) {
                val gx = (((x + 0.5f) - ix0) / iw * FEAT).toInt().coerceIn(0, FEAT - 1)
                val p = px[base + x]
                val pr = r(p); val pg = g(p); val pb = b(p)
                val k = gy * FEAT + gx
                val o = k * 3
                if (abs(pr - br) + abs(pg - bgg) + abs(pb - bb) < 60 || isFace(p)) {
                    f[o] += 128f; f[o + 1] += 128f; f[o + 2] += 128f
                } else {
                    f[o] += pr.toFloat(); f[o + 1] += pg.toFloat(); f[o + 2] += pb.toFloat()
                }
                cnt[k] += 1f
            }
        }
        for (k in 0 until FEAT * FEAT) {
            val c = if (cnt[k] > 0) cnt[k] else 1f
            f[k * 3] /= c; f[k * 3 + 1] /= c; f[k * 3 + 2] /= c
        }
        return f
    }

    fun dist(a: FloatArray, b: FloatArray, cutoff: Float): Float {
        var s = 0f
        val lim = cutoff * a.size
        for (i in a.indices) {
            s += abs(a[i] - b[i])
            if (s > lim) return Float.MAX_VALUE
        }
        return s / a.size
    }
}
