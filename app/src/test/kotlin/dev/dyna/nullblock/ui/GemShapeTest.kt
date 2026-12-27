package dev.dyna.nullblock.ui

import dev.dyna.nullblock.data.GemShape
import dev.dyna.nullblock.ui.crystal.loops
import dev.dyna.nullblock.ui.crystal.pixels
import dev.dyna.nullblock.ui.crystal.softLoops
import org.junit.Assert.*
import org.junit.Test

/** The silhouettes as numbers: they fit their cell, they are solid, and no two could be taken for each other. */
class GemShapeTest {
    /** Which of [n] by [n] sample points lie inside, by winding, as the canvas fills them. */
    private fun fill(loops: List<FloatArray>, n: Int) = BooleanArray(n * n) { i ->
        val x = (i % n + .5f) / n - .5f
        val y = (i / n + .5f) / n - .5f
        loops.sumOf { p ->
            var winding = 0
            for (a in p.indices step 2) {
                val b = (a + 2) % p.size
                if ((p[a + 1] <= y) != (p[b + 1] <= y)) {
                    val cross = p[a] + (y - p[a + 1]) / (p[b + 1] - p[a + 1]) * (p[b] - p[a])
                    if (cross > x) winding += if (p[b + 1] > p[a + 1]) 1 else -1
                }
            }
            winding
        } != 0
    }

    private fun overlap(a: BooleanArray, b: BooleanArray) =
        a.indices.count { a[it] && b[it] }.toDouble() / a.indices.count { a[it] || b[it] }

    @Test fun everySilhouetteFillsItsCellAndStaysInIt() {
        for (shape in GemShape.entries) for (loops in listOf(shape.loops(), shape.softLoops())) {
            val all = loops.flatMap { it.toList() }
            assertTrue("$shape reaches ${all.min()}..${all.max()}", all.min() >= -.56f && all.max() <= .56f)
            val covered = fill(loops, 48).count { it } / 2304.0
            assertTrue("$shape covers $covered", covered in .24..<.9)
        }
    }

    @Test fun noTwoSilhouettesLookAlike() {
        val filled = GemShape.entries.associateWith { fill(it.loops(), 32) }
        val pairs = GemShape.entries.flatMap { a -> GemShape.entries.filter { it > a }.map { b -> Triple(a, b, overlap(filled[a]!!, filled[b]!!)) } }
            .sortedByDescending { it.third }
        println("AUDIT closest silhouettes: " + pairs.take(6).joinToString { (a, b, o) -> "$a/$b ${"%.2f".format(o)}" })
        for ((a, b, o) in pairs) assertTrue("$a and $b overlap by $o", o < .9)
    }

    @Test fun pixelGemsAreTwelveByTwelveAndMatchTheirSilhouette() {
        for (shape in GemShape.entries) {
            val rows = shape.pixels
            assertEquals("$shape", 12, rows.size)
            for (row in rows) {
                assertEquals("$shape $row", 12, row.length)
                assertTrue("$shape $row", row.all { it in ".#o*" })
            }
            // Drawn by hand, but after the same shape.
            val art = BooleanArray(144) { rows[it / 12][it % 12] != '.' }
            val match = overlap(art, fill(shape.loops(), 12))
            assertTrue("$shape matches its outline by only $match", match > .6)
        }
        assertEquals("no two the same", 16, GemShape.entries.map { it.pixels.joinToString("") { row -> row.replace('o', '#').replace('*', '#') } }.toSet().size)
    }
}
