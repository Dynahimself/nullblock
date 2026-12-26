package dev.dyna.nullblock.crystal

import dev.dyna.nullblock.engine.SeedCode
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject

/** One digit per cell and decimal strings for 64-bit words. The remaining moves follow from mode and moves. */
object CrystalSnapshotCodec {
    fun encode(s: CrystalSnapshot): String = JSONObject().apply {
        put("v", CrystalFairnessSpec.version)
        put("id", s.info.runId)
        put("seed", s.info.seedCode)
        put("mode", s.info.mode.name)
        put("date", s.info.dailyDate?.toString())
        put("start", s.info.startedAtMs)
        put("colors", digits { s.board.color(it) })
        put("specials", digits { s.board.special(it).ordinal })
        put("drops", s.rng.drops.toString())
        put("shuffleState", s.rng.shuffles.toString())
        put("dropped", s.rng.dropped)
        put("charge", s.charge)
        put("blitz", s.blitzRemainingMs)
        put("pending", JSONArray(s.pendingAbilities.map { it.name }))
        put("colorCounts", JSONArray(s.colorCounts))
        if (s.completed) put("completed", true)
        with(s.totals) {
            put("moves", moves)
            put("crystals", crystals)
            put("cascades", cascades)
            put("maxDepth", maxDepth)
            put("beams", beams)
            put("novas", novas)
            put("prisms", prisms)
            put("triggered", triggered)
            put("megaCombos", megaCombos)
            put("shuffles", shuffles)
            put("abilities", abilities)
            put("score", score)
            put("active", activePlayMs)
        }
    }.toString()

    private inline fun digits(value: (Int) -> Int) = String(CharArray(64) { '0' + value(it) })

    fun decode(json: String): CrystalSnapshot = with(JSONObject(json)) {
        require(getInt("v") == CrystalFairnessSpec.version) { "Unsupported ruleset" }
        val info = CrystalRunInfo(CrystalMode.valueOf(getString("mode")), SeedCode.decode(getString("seed")),
            if (isNull("date")) null else LocalDate.parse(getString("date")), getString("id"), getLong("start"))
        val colors = getString("colors")
        val specials = getString("specials")
        require(colors.length == 64 && specials.length == 64)
        val board = CrystalBoard()
        for (i in 0..63) board.set(i, colors[i] - '0', CrystalSpecial.entries[specials[i] - '0'])
        val totals = CrystalTotals(getInt("moves"), getInt("crystals"), getInt("cascades"), getInt("maxDepth"),
            getInt("beams"), getInt("novas"), getInt("prisms"), getInt("triggered"), getInt("megaCombos"),
            getInt("shuffles"), getInt("abilities"), getLong("score"), getLong("active"))
        val counts = getJSONArray("colorCounts")
        val pending = getJSONArray("pending")
        CrystalSnapshot(info, board, CrystalRngState(getString("drops").toLong(), getString("shuffleState").toLong(),
            getLong("dropped")), totals, List(counts.length(), counts::getInt), getInt("charge"), getLong("blitz"),
            List(pending.length()) { CrystalAbility.valueOf(pending.getString(it)) }, optBoolean("completed", false))
    }
}
