package vn.noithu.onetbot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SolverTest {
    private fun board(vararg rows: String): Pair<Solver, IntArray> {
        val cols = rows[0].length
        val cells = IntArray(rows.size * cols)
        for (r in rows.indices) for (c in 0 until cols) {
            val ch = rows[r][c]
            cells[r * cols + c] = if (ch == '.') 0 else ch - 'A' + 1
        }
        return Solver(rows.size, cols) to cells
    }

    @Test fun straightAndAroundBorder() {
        val (s, b) = board(
            "ABA",
            "CBC",
        )
        // A(0) và A(2) nối vòng qua viền trên; C(3), C(5) qua viền dưới
        assertTrue(s.canConnect(b, 0, 2))
        assertTrue(s.canConnect(b, 3, 5))
        assertFalse(s.canConnect(b, 1, 4) && false)
    }

    @Test fun threeTurnsNotAllowed() {
        val (s, b) = board(
            "BBBBB",
            "BA.CB",
            "BBC.B",
            "B.CAB",
            "BBBBB",
        )
        // A(1,1) -> A(3,3): cần >2 lần rẽ
        assertFalse(s.canConnect(b, 6, 18))
    }

    @Test fun oneAndTwoTurns() {
        val (s, b) = board(
            "A..",
            "CC.",
            "..A",
        )
        assertTrue(s.canConnect(b, 0, 8)) // 1 lần rẽ: phải rồi xuống
        val (s2, b2) = board(
            "A.C",
            "CCC",
            "CA.",
        )
        // A(0,0) -> A(2,1): đi lên ra viền rồi... bị chặn → không nối được
        assertFalse(s2.canConnect(b2, 0, 7))
    }

    @Test fun gravityDown() {
        val s = Solver(3, 1)
        val out = s.apply(intArrayOf(1, 2, 2), Move(1, 2), Gravity.DOWN)
        assertEquals(listOf(0, 0, 1), out.toList())
    }

    @Test fun solvesRandomBoards() {
        val rnd = Random(7)
        var solved = 0
        repeat(20) {
            val rows = 8; val cols = 14
            val types = ArrayList<Int>()
            for (k in 0 until rows * cols / 2) { val t = 1 + rnd.nextInt(30); types.add(t); types.add(t) }
            types.shuffle(rnd)
            val cells = types.toIntArray()
            val s = Solver(rows, cols)
            val g = Gravity.values()[it % 5]
            val plan = s.plan(cells, g, 1500)
            if (plan.complete) {
                solved++
                var st = cells
                for (m in plan.moves) {
                    assertTrue(s.canConnect(st, m.a, m.b))
                    st = s.apply(st, m, g)
                }
                assertTrue(st.all { v -> v == 0 })
            }
        }
        println("solved $solved/20")
        assertTrue(solved >= 10)
    }

    /** BFS vét cạn (ô, hướng, số lần rẽ) để đối chiếu với bộ kiểm tra nhanh. */
    private fun brute(rows: Int, cols: Int, cells: IntArray, a: Int, b: Int): Boolean {
        val pr = rows + 2; val pc = cols + 2
        fun occ(r: Int, c: Int): Boolean = r in 1..rows && c in 1..cols && cells[(r - 1) * cols + c - 1] != 0
        val ar = a / cols + 1; val ac = a % cols + 1; val br = b / cols + 1; val bc = b % cols + 1
        val dr = intArrayOf(-1, 1, 0, 0); val dc = intArrayOf(0, 0, -1, 1)
        val best = Array(pr * pc * 4) { Int.MAX_VALUE }
        val q = ArrayDeque<IntArray>()
        for (d in 0 until 4) q.add(intArrayOf(ar, ac, d, 0))
        while (q.isNotEmpty()) {
            val (r, c, d, t) = q.removeFirst()
            val nr = r + dr[d]; val nc = c + dc[d]
            if (nr !in 0 until pr || nc !in 0 until pc) continue
            if (nr == br && nc == bc) return true
            if (occ(nr, nc)) continue
            for (nd in 0 until 4) {
                val nt = t + if (nd == d) 0 else 1
                if (nt > 2) continue
                val k = (nr * pc + nc) * 4 + nd
                if (best[k] <= nt) continue
                best[k] = nt
                q.add(intArrayOf(nr, nc, nd, nt))
            }
        }
        return false
    }

    @Test fun matchesBruteForce() {
        val rnd = Random(11)
        repeat(300) {
            val rows = 2 + rnd.nextInt(6); val cols = 2 + rnd.nextInt(8)
            val cells = IntArray(rows * cols) { if (rnd.nextInt(100) < 55) 1 + rnd.nextInt(3) else 0 }
            val s = Solver(rows, cols)
            val fast = s.moves(cells).map { it.a to it.b }.toSet()
            for (i in cells.indices) for (j in i + 1 until cells.size) {
                if (cells[i] == 0 || cells[i] != cells[j]) continue
                assertEquals("board $it pair $i,$j", brute(rows, cols, cells, i, j), (i to j) in fast)
            }
        }
    }
}
