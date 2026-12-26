package dev.dyna.nullblock.words

import dev.dyna.nullblock.engine.SeedCode
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject

/**
 * The puzzle is stored whole, words and clues included, so an old board can still be drawn after
 * the dictionary has moved on. 64-bit words are decimal strings.
 */
object WordSnapshotCodec {
    fun encode(s: WordSnapshot): String = JSONObject().apply {
        put("v", WordFairnessSpec.version)
        put("id", s.info.runId)
        put("seed", s.info.seedCode)
        put("mode", s.info.mode.name)
        put("category", s.info.category.name)
        put("date", s.info.dailyDate?.toString())
        put("start", s.info.startedAtMs)
        put("letters", s.puzzle.grid.letters)
        put("words", JSONArray(s.puzzle.words.map { word ->
            JSONObject().put("text", word.text).put("category", word.category.name).put("clue", word.clue)
                .put("at", word.path.start).put("dir", word.direction.name)
        }))
        put("bonus", JSONArray(s.puzzle.bonusCells))
        put("found", JSONArray(s.found))
        put("reveals", JSONArray(s.reveals))
        put("wordState", s.rng.words.toString())
        put("fillerState", s.rng.fillers.toString())
        put("wave", s.rng.wave)
        put("used", JSONArray(s.rng.used.map { it.toString() }))
        put("directions", JSONArray(s.directionCounts))
        put("lengths", JSONArray(s.lengthCounts))
        put("streak", s.streak)
        put("charge", s.charge)
        put("blitz", s.blitzRemainingMs)
        put("lastFind", s.lastFindAtMs)
        put("misses", s.missesSinceFind)
        put("pending", JSONArray(s.pendingAbilities.map { it.name }))
        if (s.completed) put("completed", true)
        with(s.totals) {
            put("total", words)
            put("waves", waves)
            put("falseSwipes", falseSwipes)
            put("hints", hints)
            put("bonusCells", bonusCells)
            put("maxStreak", maxStreak)
            put("score", score)
            put("active", activePlayMs)
        }
    }.toString()

    private inline fun <T> JSONArray.list(read: JSONArray.(Int) -> T): List<T> = List(length()) { read(it) }

    fun decode(json: String): WordSnapshot = with(JSONObject(json)) {
        require(getInt("v") == WordFairnessSpec.version) { "Unsupported ruleset" }
        val info = WordRunInfo(WordMode.valueOf(getString("mode")), SeedCode.decode(getString("seed")),
            WordCategory.valueOf(getString("category")), if (isNull("date")) null else LocalDate.parse(getString("date")),
            getString("id"), getLong("start"))
        val size = info.mode.size
        val words = getJSONArray("words").list(JSONArray::getJSONObject).map {
            val text = it.getString("text")
            PlacedWord(text, WordCategory.valueOf(it.getString("category")), it.getString("clue"),
                WordPath.of(size, it.getInt("at"), WordDirection.valueOf(it.getString("dir")), text.length))
        }
        val puzzle = WordPuzzle(WordGrid(size, getString("letters")), words, getJSONArray("bonus").list(JSONArray::getInt))
        val rng = WordRngState(getString("wordState").toLong(), getString("fillerState").toLong(), getInt("wave"),
            getJSONArray("used").list { getString(it).toLong() })
        val totals = WordTotals(getInt("total"), getInt("waves"), getInt("falseSwipes"), getInt("hints"),
            getInt("bonusCells"), getInt("maxStreak"), getLong("score"), getLong("active"))
        WordSnapshot(info, puzzle, rng, totals, getJSONArray("found").list(JSONArray::getInt),
            getJSONArray("reveals").list(JSONArray::getInt), getJSONArray("directions").list(JSONArray::getInt),
            getJSONArray("lengths").list(JSONArray::getInt), getInt("streak"), getInt("charge"), getLong("blitz"),
            getLong("lastFind"), getInt("misses"), getJSONArray("pending").list { WordAbility.valueOf(getString(it)) },
            optBoolean("completed", false))
    }
}
