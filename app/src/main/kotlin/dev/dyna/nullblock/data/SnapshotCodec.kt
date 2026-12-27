package dev.dyna.nullblock.data

import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.flux.Ability
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** Decimal strings carry every 64-bit word without JSON floating-point conversion. */
object SnapshotCodec {
    fun encode(s: GameSnapshot): String = JSONObject().apply {
        put("v", s.info.dealing.rules)
        put("id", s.info.runId)
        put("seed", s.info.seedCode)
        put("mode", s.info.mode.name)
        put("date", s.info.dailyDate?.toString())
        put("start", s.info.startedAtMs)
        put("bits", s.board.mask.bits.toString())
        put("cells", JSONArray().apply {
            for (i in 0..63) {
                if (s.board.mask.bits and (1uL shl i) != 0uL) {
                    put(s.board.colorId(i).toInt() or (s.board.special(i).ordinal shl 8) or
                        (s.board.armorHp(i).toInt() shl 16))
                }
            }
        })
        put("tray", JSONArray().apply {
            for (p in s.tray) {
                put(if (p == null) JSONObject.NULL else JSONObject()
                    .put("id", p.def.id).put("special", p.special.name).put("cell", p.specialCell))
            }
        })
        put("random", s.generator.random.toString())
        put("decoration", s.generator.decoration.toString())
        put("draws", s.generator.draws)
        put("order", JSONArray(s.generator.order))
        put("drawCounts", JSONArray(s.drawCounts))
        put("streak", s.comboStreak)
        put("window", s.streakMovesRemaining)
        put("charge", s.charge)
        // Mode-specific keys only. The other modes keep the exact v1.0.0 encoding.
        if (s.info.mode == GameMode.ZEN) put("reliefs", s.totals.zenReliefs)
        if (s.info.mode == GameMode.BLITZ) put("blitz", s.blitzRemainingMs)
        if (s.completed) put("completed", true)
        put("pending", JSONArray(s.pendingAbilities.map { it.name }))
        with(s.totals) {
            put("moves", moves)
            put("blocks", blocks)
            put("lines", lines)
            put("maxStreak", maxStreak)
            put("maxMulti", maxMulti)
            put("perfect", perfectClears)
            put("abilities", abilities)
            put("specials", specials)
            put("score", score)
            put("active", activePlayMs)
        }
    }.toString()

    fun decode(json: String): GameSnapshot = with(JSONObject(json)) {
        val code = getString("seed")
        val dealing = SeedCode.dealing(code)
        require(getInt("v") == dealing.rules) { "Unsupported ruleset" }
        val info = RunInfo(GameMode.valueOf(getString("mode")), SeedCode.decode(code),
            if (isNull("date")) null else LocalDate.parse(getString("date")),
            getString("id"), getLong("start"), dealing)
        val board = BoardState()
        val cells = getJSONArray("cells")
        var filled = getString("bits").toULong()
        require(cells.length() == filled.countOneBits())
        for (n in 0 until cells.length()) {
            val packed = cells.getInt(n)
            board.setCell(filled.countTrailingZeroBits(), packed.toByte(),
                SpecialTileType.entries[(packed ushr 8) and 255], (packed ushr 16).toByte())
            filled = filled and (filled - 1uL)
        }
        val tray = getJSONArray("tray")
        require(tray.length() == 3)
        val slots = List(3) { i ->
            if (tray.isNull(i)) null else with(tray.getJSONObject(i)) {
                TrayPiece(PieceCatalog[getString("id")], SpecialTileType.valueOf(getString("special")),
                    getInt("cell"))
            }
        }
        fun ints(name: String) = getJSONArray(name).let { array -> List(array.length(), array::getInt) }
        val rng = GeneratorState(getString("random").toLong(), getString("decoration").toLong(),
            getLong("draws"), ints("order"))
        val totals = RunTotals(getInt("moves"), getInt("blocks"), getInt("lines"), getInt("maxStreak"),
            getInt("maxMulti"), getInt("perfect"), getInt("abilities"), getInt("specials"),
            getLong("score"), getLong("active"), if (info.mode == GameMode.ZEN) getInt("reliefs") else 0)
        val pending = getJSONArray("pending")
        GameSnapshot(info, board, slots, rng, ints("drawCounts"), totals, getInt("streak"),
            getInt("window"), getInt("charge"), List(pending.length()) { Ability.valueOf(pending.getString(it)) },
            optBoolean("completed", false), if (info.mode == GameMode.BLITZ) getLong("blitz") else 0L)
    }
}
