package dev.dyna.nullblock.engine

import dev.dyna.nullblock.telemetry.BoardMetrics
import dev.dyna.nullblock.telemetry.MoveAnalyzer
import java.io.File
import java.util.stream.IntStream
import kotlin.math.exp
import kotlin.math.ln
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Four simulated players on the same seeds under both deals. Writes the table quoted in
 * docs/block-dealing.md to app/build/screenshots/dealing_comparison.txt.
 */
class DealingComparisonTest {
    /** [noise] is how far off a judgment can be. Only a planner looks at the whole tray before moving. */
    private enum class Player(val noise: Double, val plans: Boolean = false) { NOVICE(14.0), CASUAL(5.0), CAREFUL(1.2), PLANNER(4.0, true) }

    private val runs = 200
    private val cap = 1000

    private class Result(val moves: Int, val score: Long, val capped: Boolean, val trays: Int, val impossible: Int, val tight: Int,
        val endedByDeal: Boolean, val shapes: IntArray)

    private val dealt = PieceCatalog.dealt
    private val big = dealt.filter { it.tier == Tier.LARGE }

    /** A tidy board with room for the awkward shapes is worth more. */
    private fun value(bits: ULong): Double {
        val m = BoardMetrics()
        val board = BoardBitmask(bits)
        MoveAnalyzer.analyze(board, board, dealt[0], 0, m)
        var value = -m.occupancyCount - 1.2 * m.surfaceRoughness - 4.0 * m.isolatedHoles
        for (def in big) {
            val open = board.findAllValidPlacements(def).countOneBits()
            value += (if (open > 0) 4 else 0) + minOf(open, 4)
        }
        return value
    }

    private class Line(val bits: ULong, val used: Int, val value: Double, val slot: Int, val at: Int)

    private fun options(game: GameEngine, from: Line, player: Player, random: Random): List<Line> {
        val out = ArrayList<Line>()
        for (slot in 0..2) {
            val def = game.piece(slot)?.def ?: continue
            if (from.used and (1 shl slot) != 0) continue
            var open = BoardBitmask(from.bits).findAllValidPlacements(def)
            while (open != 0uL) {
                val at = open.countTrailingZeroBits()
                open = open and (open - 1uL)
                val filled = BoardBitmask(from.bits or def.maskAt(at))
                val lines = filled.detectCompletedLines()
                val after = filled.bits and lines.cells.inv()
                val misjudged = -ln(-ln(random.nextDouble() + 1e-300)) * player.noise
                val value = if (player == Player.NOVICE) {
                    // Likes clears and neat edges. Does not see the space it is using up.
                    val m = BoardMetrics()
                    MoveAnalyzer.analyze(BoardBitmask(after), BoardBitmask(after), dealt[0], 0, m)
                    10.0 * lines.count - m.surfaceRoughness - 2 * m.isolatedHoles
                } else value(after) + 3 * lines.count
                out += Line(after, from.used or (1 shl slot), value + misjudged, if (from.slot < 0) slot else from.slot,
                    if (from.slot < 0) at else from.at)
            }
        }
        return out
    }

    private fun choose(game: GameEngine, player: Player, random: Random): Line {
        var beam = listOf(Line(game.board.mask.bits, 0, 0.0, -1, 0))
        while (true) {
            val next = beam.flatMap { options(game, it, player, random) }
            if (next.isEmpty()) return beam.first()
            if (!player.plans) return next.maxBy { it.value }
            beam = next.sortedByDescending { it.value }.distinctBy { it.bits to it.used }.take(8)
        }
    }

    private fun run(dealing: BlockDealing, player: Player, seed: Long): Result {
        val game = GameEngine(RunInfo(GameMode.PURE, seed, dealing = dealing, runId = "sim"))
        val random = Random(seed * 31 + player.ordinal)
        val ahead = TrayLookahead()
        val shapes = IntArray(dealt.size)
        var trays = 0
        var impossible = 0
        var tight = 0
        var last = true
        while (true) {
            if ((0..2).all { game.piece(it) != null }) {
                val tray = Array(3) { game.piece(it) }
                trays++
                ahead.load(game.board)
                last = ahead.canFinish(tray, 0b111)
                if (!last) impossible++
                if (tray.any { game.board.findAllValidPlacements(it!!.def).countOneBits() <= 2 }) tight++
                for (piece in tray) shapes[dealt.indexOf(piece!!.def)]++
            }
            if (game.death != null || game.moves >= cap) break
            val move = choose(game, player, random)
            check(game.place(move.slot, move.at / 8, move.at % 8))
        }
        return Result(game.moves, game.score, game.death == null, trays, impossible, tight, game.death != null && !last, shapes)
    }

    private fun <T : Comparable<T>> List<T>.median() = sorted()[size / 2]

    /** How often the first group outscores the second, over every pairing. */
    private fun beats(a: List<Result>, b: List<Result>) =
        a.sumOf { x -> b.sumOf { y -> if (x.score > y.score) 1.0 else if (x.score == y.score) .5 else 0.0 } } / (a.size * b.size)

    @Test fun weightedDealsAreFairerAndSkillStillDecides() {
        val out = StringBuilder("$runs seeds per row, Pure, runs stop at $cap moves\n")
        out.append(String.format("%-9s %-9s %7s %8s %11s %11s %9s %7s %7s%n", "deal", "player", "moves", "score", "impossible",
            "ended by it", "tight", "cells", "shapes"))
        val all = BlockDealing.entries.associateWith { dealing ->
            Player.entries.associateWith { player ->
                val results = arrayOfNulls<Result>(runs)
                IntStream.range(0, runs).parallel().forEach { results[it] = run(dealing, player, 1000L + it) }
                results.map { it!! }
            }
        }
        val ended = { r: List<Result> -> r.filter { !it.capped }.let { lost -> if (lost.isEmpty()) 0.0 else 100.0 * lost.count { it.endedByDeal } / lost.size } }
        val effective = { r: List<Result> ->
            val counts = dealt.indices.map { i -> r.sumOf { it.shapes[i] } }
            val total = counts.sum().toDouble()
            exp(-counts.filter { it > 0 }.sumOf { it / total * ln(it / total) })
        }
        for ((dealing, players) in all) for ((player, r) in players) {
            val trays = r.sumOf { it.trays }.toDouble()
            val moves = r.map { it.moves }.median()
            val cells = dealt.indices.sumOf { i -> r.sumOf { it.shapes[i] } * dealt[i].cellCount } / (3 * trays)
            out.append(String.format("%-9s %-9s %7s %8d %10.2f%% %10.1f%% %8.1f%% %7.2f %7.1f%n", dealing, player,
                if (moves >= cap) "$cap+" else "$moves", r.map { it.score }.median(), 100 * r.sumOf { it.impossible } / trays, ended(r),
                100 * r.sumOf { it.tight } / trays, cells, effective(r)))
        }
        out.append("\nHow often the stronger player outscores the weaker\n")
        for ((dealing, players) in all) out.append(String.format("%-9s ", dealing)).append(Player.entries.zipWithNext { a, b ->
            String.format("%s over %s %.1f%%", b, a, 100 * beats(players.getValue(b), players.getValue(a)))
        }.joinToString("   ")).append('\n')
        println(out)
        File(System.getProperty("screenshots")!!).apply { mkdirs() }.resolve("dealing_comparison.txt").writeText(out.toString())

        val weighted = all.getValue(BlockDealing.WEIGHTED)
        val random = all.getValue(BlockDealing.RANDOM)
        for (player in Player.entries) {
            val (w, r) = weighted.getValue(player) to random.getValue(player)
            assertEquals("$player", 0, w.sumOf { it.impossible })
            assertTrue("$player meets fewer tight shapes", w.sumOf { it.tight }.toDouble() / w.sumOf { it.trays } <=
                r.sumOf { it.tight }.toDouble() / r.sumOf { it.trays } * 1.05)
            assertTrue("$player lasts longer", w.map { it.moves }.median() > r.map { it.moves }.median())
            assertTrue("$player still sees every shape", dealt.indices.all { i -> w.sumOf { it.shapes[i] } > 0 } && effective(w) > 21)
        }
        assertTrue("the original deal does end runs", ended(random.getValue(Player.CASUAL)) > 30)
        for ((weak, strong) in Player.entries.zipWithNext()) {
            val now = beats(weighted.getValue(strong), weighted.getValue(weak))
            assertTrue("$strong over $weak $now", now > .75 && now > beats(random.getValue(strong), random.getValue(weak)) - .06)
        }
        // Weak play is still punished: no bailout keeps a careless run going.
        assertTrue(weighted.getValue(Player.NOVICE).none { it.capped })
        assertTrue(weighted.getValue(Player.CASUAL).count { it.capped } < runs / 50 + 1)
    }
}
