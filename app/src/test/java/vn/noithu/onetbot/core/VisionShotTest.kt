package vn.noithu.onetbot.core

import org.junit.Test
import java.io.File
import java.io.DataInputStream

/** Chạy với -Dshots=<thư mục ảnh chụp màn hình> để kiểm tra nhận diện trên ảnh thật. */
class VisionShotTest {
    @Test fun shots() {
        val dir = System.getProperty("shots") ?: ""
        if (dir.isEmpty()) return
        for (f in File(dir).listFiles()!!.sorted()) {
            if (!f.name.endsWith(".raw")) continue
            // định dạng: int w, int h (big-endian) + RGB 3 byte/pixel
            val inp = DataInputStream(f.inputStream().buffered())
            val w = inp.readInt(); val h = inp.readInt()
            val bytes = ByteArray(w * h * 3); inp.readFully(bytes); inp.close()
            val px = IntArray(w * h) { i -> (0xff shl 24) or ((bytes[i * 3].toInt() and 0xff) shl 16) or ((bytes[i * 3 + 1].toInt() and 0xff) shl 8) or (bytes[i * 3 + 2].toInt() and 0xff) }
            val grid = Vision.detectGrid(px, w, h)
            println("${f.name}: $grid")
            if (grid == null) continue
            run {
                val n = grid.rows * grid.cols
                val feats = (0 until n).map { i ->
                    val x0 = grid.left + (i % grid.cols) * grid.cellW; val y0 = grid.top + (i / grid.cols) * grid.cellH
                    val st = Vision.cellStats(px, w, h, x0, y0, grid.cellW, grid.cellH)
                    if (st.meanLum < 40f && st.faceFrac < 0.05f) null else Vision.feature(px, w, h, x0, y0, grid.cellW, grid.cellH, st.bg)
                }
                val d = ArrayList<Float>()
                val ds = (0 until n).filter { feats[it] != null }.map { i -> (0 until n).filter { it != i && feats[it] != null }.map { j -> Vision.dist(feats[i]!!, feats[j]!!, 1e9f) }.sorted() }
                println("  nearest1 max=${ds.maxOf { it[0] }}  d3 max=${ds.maxOf { it[2] }}  d4 min=${ds.minOf { it[3] }}  d2 min=${ds.minOf { it[1] }}")
            }
            val rd = Vision.readBoard(px, w, h, grid)
            val groups = rd.cells.filter { it > 0 }.groupingBy { it }.eachCount()
            println("  tiles=${rd.tiles} bright=${rd.brightTiles} groups=${groups.size} odd=${rd.oddGroups} sizes=${groups.values.sorted()}")
            for (r in 0 until grid.rows) println("  " + (0 until grid.cols).joinToString(" ") { c -> "%2d".format(rd.cells[r * grid.cols + c]) })
            val s = Solver(grid.rows, grid.cols)
            val t0 = System.currentTimeMillis()
            val plan = s.plan(rd.cells, Gravity.NONE, 1000)
            println("  moves=${s.moves(rd.cells).size} plan complete=${plan.complete} len=${plan.moves.size} rem=${plan.remainingTiles} in ${System.currentTimeMillis() - t0}ms")
        }
    }
}
