package dev.dyna.nullblock.ui

import dev.dyna.nullblock.AppGraph
import dev.dyna.nullblock.crystal.*
import dev.dyna.nullblock.telemetry.MoveTiming
import dev.dyna.nullblock.ui.crystal.CrystalGeometry
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.exp
import kotlin.random.Random
import kotlinx.coroutines.runBlocking

/** Prefers specials and combos the more it cares, and swaps anything legal otherwise. */
internal class CrystalBot(seed: Int, private val care: Double) {
    private val random = Random(seed)

    fun choose(board: CrystalBoardView): Pair<Int, Int> {
        val reading = Reference(board)
        val swaps = reading.swaps()
        val best = if (random.nextDouble() < care) swaps.maxOf { (a, b) -> reading.tier(a, b) } else 0
        val (a, b) = swaps.filter { (a, b) -> reading.tier(a, b) >= best }.random(random)
        return if (random.nextBoolean()) a to b else b to a
    }

    fun timing(at: Long) = MoveTiming((420 * exp(random.nextDouble(-.6, 1.5))).toLong() + if (random.nextInt(12) == 0) 4200 else 0,
        random.nextLong(60, 320), if (random.nextInt(4) == 0) random.nextInt(1, 4) else 0, at)

    /** Plays and records until the run ends or [limit] swaps. */
    fun play(graph: AppGraph, game: CrystalEngine, limit: Int = Int.MAX_VALUE) {
        var at = game.info.startedAtMs
        graph.crystalTelemetry.checkpoint(game, at)
        while (!game.isOver && game.moves < limit) {
            if (game.charge >= 65 && random.nextInt(3) == 0) {
                val cell = random.nextInt(64)
                if (game.board.special(cell) == CrystalSpecial.NONE) game.transmute(cell)
            }
            val timing = timing(at)
            at += timing.thinkMs + timing.dragMs + 500
            game.advanceActiveTime(timing.thinkMs + timing.dragMs + 500)
            if (game.isOver) break
            val (from, to) = choose(game.board)
            check(game.swap(from, to))
            graph.crystalTelemetry.recordMove(game, timing.copy(timestampMs = at))
        }
        if (!game.isOver && limit != Int.MAX_VALUE) return
        graph.crystalTelemetry.checkpoint(game, at)
    }
}

/** Forty-five finished crystal runs over the last five weeks, in all five modes. */
internal fun fillCrystalHistory(graph: AppGraph) {
    val random = Random(11)
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val cutoff = today.atTime(21, 30).atZone(zone).toInstant().toEpochMilli()
    repeat(45) { n ->
        val day = today.minusDays(((44 - n) * .8).toLong())
        val hour = listOf(7, 12, 12, 16, 18, 20, 21, 21, 22, 23, 0)[random.nextInt(11)]
        val at = minOf(day.atTime(hour, random.nextInt(60)).atZone(zone).toInstant().toEpochMilli(),
            cutoff - (45 - n) * 1_500_000L)
        val mode = listOf(CrystalMode.CLASSIC, CrystalMode.ARCANE, CrystalMode.DAILY, CrystalMode.BLITZ, CrystalMode.CLASSIC,
            CrystalMode.ZEN)[n % 6]
        val info = if (mode == CrystalMode.DAILY) CrystalRunInfo.daily(day).copy(startedAtMs = at)
            else CrystalRunInfo(mode, seedOf(5000L + n), startedAtMs = at)
        val game = CrystalEngine(info)
        val bot = CrystalBot(n, .3 + n * .011)
        if (mode == CrystalMode.ZEN) {
            bot.play(graph, game, 24 + n)
            game.forfeit()
            graph.crystalTelemetry.checkpoint(game, at + 600_000)
        } else bot.play(graph, game)
    }
    runBlocking { graph.crystalTelemetry.flush() }
}

/** Replaces the saved crystal board in place, keeping the run row and its recorded swaps. */
internal fun rewriteCrystals(graph: AppGraph, game: CrystalEngine, change: (CrystalSnapshot) -> CrystalSnapshot) = runBlocking {
    graph.crystalTelemetry.flush()
    graph.crystalTelemetry.read {
        execSQL("UPDATE crystal_saved_sessions SET snapshot_json=? WHERE mode=?",
            arrayOf(CrystalSnapshotCodec.encode(change(game.snapshot())), game.info.mode.name))
    }
}

/** Crystal board geometry as laid out on the test phone, in root pixels. */
internal class CrystalField(val g: CrystalGeometry, private val left: Float, private val top: Float) {
    fun x(cell: Int) = left + g.boardLeft + (cell % 8 + .5f) * g.cell
    fun y(cell: Int) = top + g.boardTop + (cell / 8 + .5f) * g.cell
}

internal fun Phone.crystals(): CrystalField {
    val b = bounds("Crystal board")
    return CrystalField(CrystalGeometry(b.width, b.height, scale), b.left, b.top)
}
