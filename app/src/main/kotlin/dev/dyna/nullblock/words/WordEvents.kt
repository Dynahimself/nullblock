package dev.dyna.nullblock.words

import java.util.Collections

/**
 * What the latest swipe or ability did, in the order it should play. An event carries everything
 * needed to draw it. By the time [WaveCleared] is read the engine already holds the next puzzle,
 * so it brings the solved one along.
 */
sealed class WordFxEvent {
    /** [path] is the swipe, so it runs backwards when the player did. [slot] is a palette index, 0 to 7. */
    class WordFound(val word: PlacedWord, val index: Int, val path: WordPath, val slot: Int, val points: Long,
        val multiplierQuarters: Int, val streak: Int, val assisted: Boolean, val chargeGain: Int, val timeBonusMs: Long) : WordFxEvent()

    /** [letter] counts from the start of the swipe, for a stagger. */
    class BonusCellHit(val cell: Int, val letter: Int) : WordFxEvent()

    /** [lostStreak] is the streak this ended, or zero. */
    class WordInvalid(val path: WordPath, val lostStreak: Int) : WordFxEvent()

    /** [wave] counts from 1. [timeBonusMs] comes on top of the word's own. */
    class WaveCleared(val wave: Int, val solved: WordPuzzle, val timeBonusMs: Long) : WordFxEvent()

    /** [cells] run from the first letter. */
    class AbilityUsed(val ability: WordAbility, val word: PlacedWord, val index: Int, val cells: List<Int>) : WordFxEvent()

    /** The run is complete. */
    class AllFound(val puzzle: WordPuzzle) : WordFxEvent()
}

/**
 * Holds one action at a time. The engine writes fields only, and headless play never allocates an
 * event. The UI can keep a returned list across later actions.
 */
internal class WordEventBuffer {
    private enum class Kind { NONE, FOUND, INVALID, ABILITY }
    private var kind = Kind.NONE
    private var puzzle: WordPuzzle? = null
    private var index = 0
    private var path = WordPath.NONE
    private var slot = 0
    private var points = 0L
    private var quarters = 0
    private var streak = 0
    private var assisted = false
    private var chargeGain = 0
    private var wordMs = 0L
    private var waveMs = 0L
    private var wave = 0
    private var cleared = false
    private var ended = false
    private var ability = WordAbility.HINT_FIRST
    private var rendered: List<WordFxEvent>? = null

    private fun begin(next: Kind) {
        kind = next
        rendered = null
        cleared = false
        ended = false
    }

    fun invalid(swiped: WordPath, lostStreak: Int) {
        begin(Kind.INVALID)
        path = swiped
        streak = lostStreak
    }

    fun ability(used: WordAbility, on: WordPuzzle, word: Int) {
        begin(Kind.ABILITY)
        ability = used
        puzzle = on
        index = word
    }

    fun found(on: WordPuzzle, word: Int, swiped: WordPath, paletteSlot: Int, last: WordLastFind, streakNow: Int, wordTimeMs: Long) {
        begin(Kind.FOUND)
        puzzle = on
        index = word
        path = swiped
        slot = paletteSlot
        points = last.points
        quarters = last.multiplierQuarters
        assisted = last.assisted
        chargeGain = last.chargeGain
        streak = streakNow
        wordMs = wordTimeMs
    }

    fun cleared(number: Int, timeMs: Long, over: Boolean) {
        cleared = true
        ended = over
        wave = number
        waveMs = timeMs
    }

    fun events(): List<WordFxEvent> {
        if (kind == Kind.NONE) return emptyList()
        return rendered ?: Collections.unmodifiableList(render()).also { rendered = it }
    }

    private fun render(): List<WordFxEvent> = buildList {
        if (kind == Kind.INVALID) {
            add(WordFxEvent.WordInvalid(path, streak))
            return@buildList
        }
        val puzzle = puzzle!!
        val word = puzzle.words[index]
        if (kind == Kind.ABILITY) {
            add(WordFxEvent.AbilityUsed(ability, word, index, List(ability.cells(word.text.length)) { word.path[it] }))
            return@buildList
        }
        add(WordFxEvent.WordFound(word, index, path, slot, points, quarters, streak, assisted, chargeGain, wordMs))
        for (i in 0 until path.length) if (puzzle.isBonus(path[i])) add(WordFxEvent.BonusCellHit(path[i], i))
        if (ended) add(WordFxEvent.AllFound(puzzle))
        else if (cleared) add(WordFxEvent.WaveCleared(wave, puzzle, waveMs))
    }
}
