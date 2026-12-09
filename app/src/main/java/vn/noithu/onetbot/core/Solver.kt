package vn.noithu.onetbot.core

/**
 * Luật Onet / Pikachu: nối 2 ô cùng hình bằng đường gấp khúc tối đa 3 đoạn (≤ 2 lần rẽ),
 * đường đi chỉ qua ô trống, được phép đi vòng ra ngoài viền bàn cờ đúng 1 ô.
 *
 * Bàn cờ lưu dạng mảng phẳng rows*cols: 0 = trống, >0 = loại hình.
 */
data class Move(val a: Int, val b: Int)

/** Kiểu "trọng lực" sau khi ăn một cặp (các màn sau của Pikachu có ô dồn về một phía). */
enum class Gravity { NONE, DOWN, UP, LEFT, RIGHT, SPLIT_V_OUT, SPLIT_V_IN, SPLIT_H_OUT, SPLIT_H_IN }

class Solver(val rows: Int, val cols: Int) {
    private val pr = rows + 2
    private val pc = cols + 2
    private val pad = IntArray(pr * pc)
    // tổng tiền tố số ô bị chiếm theo hàng / cột (toạ độ có viền)
    private val rowPre = IntArray(pr * (pc + 1))
    private val colPre = IntArray(pc * (pr + 1))

    private fun load(cells: IntArray) {
        java.util.Arrays.fill(pad, 0)
        for (r in 0 until rows) for (c in 0 until cols) pad[(r + 1) * pc + c + 1] = cells[r * cols + c]
        for (r in 0 until pr) {
            val o = r * (pc + 1)
            rowPre[o] = 0
            for (c in 0 until pc) rowPre[o + c + 1] = rowPre[o + c] + (if (pad[r * pc + c] != 0) 1 else 0)
        }
        for (c in 0 until pc) {
            val o = c * (pr + 1)
            colPre[o] = 0
            for (r in 0 until pr) colPre[o + r + 1] = colPre[o + r] + (if (pad[r * pc + c] != 0) 1 else 0)
        }
    }

    /** Các ô nằm giữa (không tính 2 đầu) trên hàng r từ cột a đến b đều trống. */
    private fun rowClear(r: Int, a: Int, b: Int): Boolean {
        val lo = minOf(a, b); val hi = maxOf(a, b)
        if (hi - lo <= 1) return true
        val o = r * (pc + 1)
        return rowPre[o + hi] - rowPre[o + lo + 1] == 0
    }

    private fun colClear(c: Int, a: Int, b: Int): Boolean {
        val lo = minOf(a, b); val hi = maxOf(a, b)
        if (hi - lo <= 1) return true
        val o = c * (pr + 1)
        return colPre[o + hi] - colPre[o + lo + 1] == 0
    }

    private fun empty(r: Int, c: Int) = pad[r * pc + c] == 0

    /**
     * Kiểm tra đường ≤ 2 lần rẽ giữa (r1,c1) và (r2,c2) (toạ độ có viền) bằng cách thử mọi
     * cột trung gian x (đường ngang–dọc–ngang) và mọi hàng trung gian y (dọc–ngang–dọc).
     * Các trường hợp thẳng / 1 lần rẽ là trường hợp suy biến của hai dạng này.
     */
    private fun pathOk(r1: Int, c1: Int, r2: Int, c2: Int): Boolean {
        for (x in 0 until pc) {
            // A(r1,c1) -> (r1,x) -> (r2,x) -> B(r2,c2)
            if (x != c1 && !empty(r1, x)) continue
            if (x != c2 && !empty(r2, x)) continue
            if (!rowClear(r1, c1, x)) continue
            if (!colClear(x, r1, r2)) continue
            if (!rowClear(r2, x, c2)) continue
            // nếu (r1,x) == B thì đoạn dọc rỗng, ok
            return true
        }
        for (y in 0 until pr) {
            if (y != r1 && !empty(y, c1)) continue
            if (y != r2 && !empty(y, c2)) continue
            if (!colClear(c1, r1, y)) continue
            if (!rowClear(y, c1, c2)) continue
            if (!colClear(c2, y, r2)) continue
            return true
        }
        return false
    }

    private fun connected(a: Int, b: Int): Boolean =
        pathOk(a / cols + 1, a % cols + 1, b / cols + 1, b % cols + 1)

    /** Tất cả các cặp nối được trên bàn hiện tại. */
    fun moves(cells: IntArray): List<Move> {
        load(cells)
        val byType = HashMap<Int, MutableList<Int>>()
        for (i in cells.indices) if (cells[i] > 0) byType.getOrPut(cells[i]) { ArrayList(4) }.add(i)
        val out = ArrayList<Move>()
        for (list in byType.values) {
            for (x in 0 until list.size) for (y in x + 1 until list.size) {
                if (connected(list[x], list[y])) out.add(Move(list[x], list[y]))
            }
        }
        return out
    }

    fun canConnect(cells: IntArray, a: Int, b: Int): Boolean {
        if (a == b || cells[a] <= 0 || cells[a] != cells[b]) return false
        load(cells)
        return connected(a, b)
    }

    // ---------------------------------------------------------------- trọng lực

    fun apply(cells: IntArray, m: Move, g: Gravity): IntArray {
        val out = cells.copyOf()
        out[m.a] = 0
        out[m.b] = 0
        applyGravity(out, g)
        return out
    }

    fun applyGravity(cells: IntArray, g: Gravity) {
        when (g) {
            Gravity.NONE -> {}
            Gravity.DOWN -> for (c in 0 until cols) compactCol(cells, c, 0, rows - 1, toEnd = true)
            Gravity.UP -> for (c in 0 until cols) compactCol(cells, c, 0, rows - 1, toEnd = false)
            Gravity.RIGHT -> for (r in 0 until rows) compactRow(cells, r, 0, cols - 1, toEnd = true)
            Gravity.LEFT -> for (r in 0 until rows) compactRow(cells, r, 0, cols - 1, toEnd = false)
            Gravity.SPLIT_V_OUT -> for (c in 0 until cols) {
                val mid = rows / 2
                compactCol(cells, c, 0, mid - 1, toEnd = false)
                compactCol(cells, c, mid, rows - 1, toEnd = true)
            }
            Gravity.SPLIT_V_IN -> for (c in 0 until cols) {
                val mid = rows / 2
                compactCol(cells, c, 0, mid - 1, toEnd = true)
                compactCol(cells, c, mid, rows - 1, toEnd = false)
            }
            Gravity.SPLIT_H_OUT -> for (r in 0 until rows) {
                val mid = cols / 2
                compactRow(cells, r, 0, mid - 1, toEnd = false)
                compactRow(cells, r, mid, cols - 1, toEnd = true)
            }
            Gravity.SPLIT_H_IN -> for (r in 0 until rows) {
                val mid = cols / 2
                compactRow(cells, r, 0, mid - 1, toEnd = true)
                compactRow(cells, r, mid, cols - 1, toEnd = false)
            }
        }
    }

    private fun compactCol(cells: IntArray, c: Int, r0: Int, r1: Int, toEnd: Boolean) {
        if (r1 < r0) return
        val vals = ArrayList<Int>()
        for (r in r0..r1) { val v = cells[r * cols + c]; if (v != 0) vals.add(v) }
        val n = r1 - r0 + 1
        for (k in 0 until n) {
            val idx = if (toEnd) k - (n - vals.size) else k
            cells[(r0 + k) * cols + c] = if (idx in vals.indices) vals[idx] else 0
        }
    }

    private fun compactRow(cells: IntArray, r: Int, c0: Int, c1: Int, toEnd: Boolean) {
        if (c1 < c0) return
        val vals = ArrayList<Int>()
        for (c in c0..c1) { val v = cells[r * cols + c]; if (v != 0) vals.add(v) }
        val n = c1 - c0 + 1
        for (k in 0 until n) {
            val idx = if (toEnd) k - (n - vals.size) else k
            cells[r * cols + c0 + k] = if (idx in vals.indices) vals[idx] else 0
        }
    }

    // ---------------------------------------------------------------- tìm nước

    class Plan(val moves: List<Move>, val complete: Boolean, val remainingTiles: Int)

    /**
     * Tìm chuỗi nước đi phá hết bàn (DFS có cắt tỉa + ghi nhớ trạng thái chết).
     * Nếu hết thời gian mà chưa phá hết, trả về chuỗi dẫn tới trạng thái tốt nhất
     * (ít ô còn lại nhất, nhiều nước mở nhất).
     */
    fun plan(cells: IntArray, g: Gravity, budgetMs: Long, banned: Set<Long> = emptySet()): Plan {
        val deadline = System.nanoTime() + budgetMs * 1_000_000L
        val dead = HashSet<Long>()
        val path = ArrayList<Move>()
        var best: List<Move> = emptyList()
        var bestScore = Long.MIN_VALUE
        var timedOut = false
        var branchCap = 1000

        fun tiles(c: IntArray) = c.count { it > 0 }

        fun dfs(state: IntArray, depth: Int): Boolean {
            val left = tiles(state)
            if (left == 0) { best = ArrayList(path); return true }
            if (System.nanoTime() > deadline) { timedOut = true; return false }
            val h = hash(state)
            if (h in dead) return false
            var ms = moves(state)
            if (depth == 0 && banned.isNotEmpty()) ms = ms.filter { pairKey(it.a, it.b) !in banned }
            val score = -left.toLong() * 10_000 + ms.size
            if (score > bestScore) { bestScore = score; best = ArrayList(path) }
            if (ms.isEmpty()) { dead.add(h); return false }

            val ordered = orderMoves(state, ms, g)
            for ((k, m) in ordered.withIndex()) {
                if (k >= branchCap) break
                path.add(m)
                val ok = dfs(apply(state, m, g), depth + 1)
                path.removeAt(path.size - 1)
                if (ok) return true
                if (timedOut) return false
            }
            dead.add(h)
            return false
        }

        var solved = false
        for (cap in intArrayOf(2, 4, 8, 1000)) {
            branchCap = cap
            dead.clear()
            solved = dfs(cells, 0)
            if (solved || timedOut) break
        }
        val remaining = if (solved) 0 else run {
            var s = cells
            for (m in best) s = apply(s, m, g)
            tiles(s)
        }
        return Plan(best, solved, remaining)
    }

    /**
     * Thứ tự ưu tiên:
     *  1. Không trọng lực + loại hình chỉ còn đúng 2 ô: ăn ngay là an toàn tuyệt đối
     *     (chỉ làm rộng đường cho các ô khác) → chỉ xét nhánh này.
     *  2. Còn lại: sắp theo số nước mở ra sau khi đi (nhiều hơn = an toàn hơn),
     *     ưu tiên loại hình đang còn ít, ô nằm sâu bên trong (giải phóng chỗ bí).
     */
    private fun orderMoves(state: IntArray, ms: List<Move>, g: Gravity): List<Move> {
        val count = HashMap<Int, Int>()
        for (v in state) if (v > 0) count[v] = (count[v] ?: 0) + 1
        if (g == Gravity.NONE) {
            val forced = ms.firstOrNull { count[state[it.a]] == 2 }
            if (forced != null) return listOf(forced)
        }
        if (ms.size == 1) return ms
        val scored = ms.map { m ->
            val next = apply(state, m, g)
            val mob = moves(next)
            val distinct = HashSet<Int>()
            for (x in mob) { distinct.add(x.a); distinct.add(x.b) }
            val t = state[m.a]
            val scarcity = 10 - (count[t] ?: 2)
            val depthBonus = blockedness(state, m.a) + blockedness(state, m.b)
            val s = mob.size * 100 + distinct.size * 20 + scarcity * 5 + depthBonus
            m to s
        }
        return scored.sortedByDescending { it.second }.map { it.first }
    }

    /** Số hàng xóm đang bị chiếm — ô càng bị vây nhiều thì ăn càng có lợi. */
    private fun blockedness(state: IntArray, i: Int): Int {
        val r = i / cols; val c = i % cols
        var n = 0
        if (r > 0 && state[i - cols] > 0) n++
        if (r < rows - 1 && state[i + cols] > 0) n++
        if (c > 0 && state[i - 1] > 0) n++
        if (c < cols - 1 && state[i + 1] > 0) n++
        return n
    }

    fun hash(state: IntArray): Long {
        var h = -0x340d631b7bdddcdbL
        for (v in state) { h = h xor v.toLong(); h *= 0x100000001b3L }
        return h
    }

    companion object {
        /** Khoá cặp ô (dùng để tạm cấm cặp vừa bấm mà không ăn được). */
        fun pairKey(a: Int, b: Int): Long = minOf(a, b).toLong() * 100_000L + maxOf(a, b)
    }

    /** Đoán kiểu trọng lực từ bàn trước/sau nước đi (chỉ so ô trống/ô có hình). */
    fun gravityCandidates(before: IntArray, m: Move, after: IntArray): List<Gravity> {
        return Gravity.values().filter { g ->
            val pred = apply(before, m, g)
            pred.indices.all { (pred[it] > 0) == (after[it] > 0) }
        }
    }
}
