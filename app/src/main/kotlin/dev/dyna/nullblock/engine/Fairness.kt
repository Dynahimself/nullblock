package dev.dyna.nullblock.engine

import java.security.SecureRandom
import java.time.LocalDate

enum class GameMode(internal val salt: Long) {
    PURE(0), PURE_DAILY(0x4441494c59), FLUX(0x464c5558), ZEN(0x5a454e), BLITZ(0x424c49545a)
}

/** Why a run ended. A board lock counts only when no Surge rescue is affordable. */
enum class DeathReason { NO_SPACE, TIME_UP, FORFEIT }

/**
 * How a Block run gets its pieces. [rules] is the ruleset saved with the run. [prefix] starts its seed
 * code, so a shared code always replays the deal it came from. Every code made before v4.2.0 is NB.
 */
enum class BlockDealing(val rules: Int, internal val prefix: String) { WEIGHTED(2, "NW"), RANDOM(1, "NB") }

/** Crystal and Words have one deal each and always write NB. */
object SeedCode {
    private val format = Regex("N[BW](-[0-9A-F]{4}){4}")
    fun random(): Long = SecureRandom().nextLong()
    fun encode(seed: Long, dealing: BlockDealing = BlockDealing.RANDOM): String =
        dealing.prefix + "-" + seed.toULong().toString(16).uppercase().padStart(16, '0').chunked(4).joinToString("-")

    private fun normalized(code: String) = code.trim().uppercase().also {
        require(format.matches(it)) { "Expected NB-0000-0000-0000-0000 or NW-0000-0000-0000-0000" }
    }

    fun decode(code: String): Long = normalized(code).drop(3).replace("-", "").toULong(16).toLong()
    fun dealing(code: String): BlockDealing = normalized(code).let { c -> BlockDealing.entries.first { c.startsWith(it.prefix) } }
}

object DailySeed {
    fun forDate(year: Int, month: Int, day: Int): Long =
        SplitMix64(LocalDate.of(year, month, day).toEpochDay()).next()
}

/** Ruleset 1, [BlockDealing.RANDOM]. Ruleset 2 is described at [WeightedTrayGenerator]. Both share all scoring.
 * V1 invariant: stable catalog order, per-shape weights and Fisher-Yates from last to first.
 * Small 9×3, medium 13×2, large 5×1. No shape appears three times in a row
 * in the large tier even across a bag boundary. Flux draws (including rerolls)
 * 4, 8, 12, ... get one uniform special and uniform cell from a separate stream.
 * Each complete bag has 27 small, 26 medium and 5 large draws. [weights] names
 * every orientation eligible for dealing and excludes rotation-only shapes.
 * Clearing refreshes a three-miss window. AMP multiplies the full line award
 * (base plus combo), capped at ×4 across a chain, and gives 15 charge per hit.
 *
 * ZEN and BLITZ deal plain pieces from the same bag. ZEN never locks: a blocked tray
 * dissolves the [reliefRows] fullest rows and [reliefCols] fullest columns at once, lowest
 * index first on a tie, then the fullest single line at a time until a tray piece fits.
 * Relief pays nothing, ends the streak and cannot influence the deal.
 * BLITZ pays ×1.5 on line awards only, never on placed blocks or a perfect clear, and
 * banks time for each clear up to the starting [blitzBankMs].
 */
object FairnessSpec {
    const val specialEvery = 4
    const val streakWindow = 3
    const val ampCharge = 15
    const val ampCap = 4
    const val reliefRows = 2
    const val reliefCols = 2
    const val blitzBankMs = 90_000L
    /** A weighted shape keeps its full weight while one in this many of its places on an empty board is open. */
    const val roomShare = 4
    /** Weighted trays drawn before one is built piece by piece. */
    const val dealAttempts = 24
    fun surgeGain(lines: Int, streak: Int): Int = if (lines == 0) 0 else {
        10 * lines + 5 * (lines - 1) + 2 * (streak - 1).coerceIn(0, 5)
    }
    val weights: Map<String, Int> = java.util.Collections.unmodifiableMap(
        PieceCatalog.dealt.associate { it.id to it.tier.copies })
    val bagSize = weights.values.sum()
    fun baseClear(lines: Int): Long = 5L * lines * (lines + 1)
    fun clearScore(lines: Int, streak: Int): Long {
        val base = baseClear(lines)
        return base + base * (streak - 1).coerceAtLeast(0) / 2
    }
    fun perfectBonus(streak: Int) = 300L * streak.coerceAtLeast(1)
    fun blitzClearScore(lines: Int, streak: Int): Long = clearScore(lines, streak) * 3 / 2
    fun blitzBonusMs(lines: Int, streak: Int): Long = when (lines) {
        0 -> 0L
        1 -> 2_000L
        2 -> 5_000L
        3 -> 9_000L
        else -> 14_000L
    } + if (lines > 0 && streak >= 2) 1_000L else 0L
}

internal class SplitMix64(var state: Long) {
    fun next(): Long {
        state += 0x9E3779B97F4A7C15uL.toLong()
        var v = state
        v = (v xor (v ushr 30)) * 0xBF58476D1CE4E5B9uL.toLong()
        v = (v xor (v ushr 27)) * 0x94D049BB133111EBuL.toLong()
        return v xor (v ushr 31)
    }

    // Reject the high partial bucket. Overflow makes the rejection test negative.
    fun bounded(n: Int): Int {
        while (true) {
            val v = next() ushr 1
            val r = v % n
            if (v - r + (n - 1) >= 0) return r.toInt()
        }
    }
}

/** [order] is the shuffled bag. A weighted deal keeps no history, so there it is empty. */
data class GeneratorState(
    val random: Long, val decoration: Long, val draws: Long, val order: List<Int>
)

/** Interns the bounded set of deal variants once, never during a refill. */
internal object DealtPieces {
    private val plain = PieceCatalog.dealt.map { TrayPiece(it) }
    private val decorated = PieceCatalog.dealt.map { p ->
        Array(4 * p.cellCount) { index ->
            TrayPiece(p, SpecialTileType.entries[1 + index / p.cellCount], index % p.cellCount)
        }
    }

    /** [nth] counts from one across the run. Only Flux draws from [decoration]. */
    fun get(shape: Int, nth: Long, mode: GameMode, decoration: SplitMix64): TrayPiece {
        if (mode != GameMode.FLUX || nth % FairnessSpec.specialEvery != 0L) return plain[shape]
        val count = plain[shape].def.cellCount
        return decorated[shape][decoration.bounded(4) * count + decoration.bounded(count)]
    }
}

internal sealed interface TrayGenerator {
    /** Fills the slots named by the bits of [which], lowest first. */
    fun deal(slots: Array<TrayPiece?>, which: Int, board: BoardView)
    fun save(): GeneratorState
    fun restore(state: GeneratorState)

    companion object {
        fun of(info: RunInfo): TrayGenerator = when (info.dealing) {
            BlockDealing.WEIGHTED -> WeightedTrayGenerator(info.seed, info.mode)
            BlockDealing.RANDOM -> FairTrayGenerator(info.seed, info.mode)
        }
    }
}

/** Deliberately no game-state dependency. Draw n is a function of (seed, mode, n) only. */
internal class FairTrayGenerator(seed: Long, private val mode: GameMode) : TrayGenerator {
    private val random = SplitMix64(seed xor mode.salt)
    private val decoration = SplitMix64(seed xor mode.salt xor 0x5350454349414cL)
    private val bag = IntArray(FairnessSpec.bagSize)
    var draws = 0L
        private set

    private companion object {
        val template = PieceCatalog.dealt.flatMapIndexed { i, p ->
            List(p.tier.copies) { i }
        }.toIntArray()
    }

    init { template.copyInto(bag) }

    fun next(): TrayPiece {
        val index = (draws % bag.size).toInt()
        if (index == 0) {
            template.copyInto(bag)
            for (i in bag.lastIndex downTo 1) {
                val j = random.bounded(i + 1)
                val tmp = bag[i]
                bag[i] = bag[j]
                bag[j] = tmp
            }
        }
        draws++
        return DealtPieces.get(bag[index], draws, mode, decoration)
    }

    override fun deal(slots: Array<TrayPiece?>, which: Int, board: BoardView) {
        for (i in slots.indices) if (which and (1 shl i) != 0) slots[i] = next()
    }

    override fun save() = GeneratorState(random.state, decoration.state, draws, bag.toList())

    override fun restore(state: GeneratorState) {
        require(state.draws >= 0 && state.order.sorted() == template.toList())
        state.order.toIntArray().copyInto(bag)
        random.state = state.random
        decoration.state = state.decoration
        draws = state.draws
    }
}
