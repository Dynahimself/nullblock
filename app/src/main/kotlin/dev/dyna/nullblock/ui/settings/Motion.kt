package dev.dyna.nullblock.ui.settings

import dev.dyna.nullblock.data.AppSettings
import dev.dyna.nullblock.data.CrystalFxDensity
import dev.dyna.nullblock.data.FxIntensity
import dev.dyna.nullblock.data.JuiceLevel
import dev.dyna.nullblock.data.WordFxDensity

/**
 * One tap for all four dials of motion. A preset is never saved: it is recognised by the dials it stands for, so whoever
 * has set them one by one keeps exactly that, and simply matches none.
 */
enum class MotionPreset(private val juice: JuiceLevel, private val block: FxIntensity, private val crystal: CrystalFxDensity,
    private val words: WordFxDensity) {
    STILL(JuiceLevel.CALM, FxIntensity.MINIMAL, CrystalFxDensity.OFF, WordFxDensity.OFF),
    SOFT(JuiceLevel.LIVELY, FxIntensity.REDUCED, CrystalFxDensity.SUBTLE, WordFxDensity.SUBTLE),
    LIVELY(JuiceLevel.LIVELY, FxIntensity.FULL, CrystalFxDensity.RICH, WordFxDensity.RICH),
    ARCADE(JuiceLevel.ARCADE, FxIntensity.FULL, CrystalFxDensity.HYPER, WordFxDensity.HYPER);

    /** [s] with the four dials turned to this preset, and nothing else touched. */
    fun on(s: AppSettings) = s.copy(juice = juice, fxIntensity = block, crystalFx = crystal, wordFx = words)

    companion object {
        /** The preset [s] stands on, or null for a mix of the player's own. */
        fun of(s: AppSettings): MotionPreset? = entries.firstOrNull { it.on(s) == s }
    }
}

/** What the dials add up to, in words. An effect level that holds a game below the chosen juice says so. */
internal fun motionNote(s: AppSettings): String {
    val feel = when (s.juice) {
        JuiceLevel.CALM -> "Things appear, glow and go. Nothing springs."
        JuiceLevel.LIVELY -> "Pieces settle, gems give and letters hop, all where they stand."
        JuiceLevel.JUICY -> "Bigger springs, brighter clears and confetti."
        JuiceLevel.ARCADE -> "Tiles leap off the board, gems stream into the special they forge and letters jump off the page."
    }
    if (s.juice == JuiceLevel.CALM) return feel
    val held = mutableListOf<String>()
    if (s.fxIntensity == FxIntensity.MINIMAL) held += "Block FX Minimal keeps Block calm."
    else if (s.fxIntensity == FxIntensity.REDUCED && s.juice > JuiceLevel.LIVELY) held += "Block FX Reduced keeps Block at Lively."
    if (s.crystalFx == CrystalFxDensity.OFF) held += "Crystal FX Off keeps Crystal calm."
    if (s.wordFx == WordFxDensity.OFF) held += "Word FX Off keeps Words calm."
    return (listOf(feel) + held).joinToString(" ")
}
