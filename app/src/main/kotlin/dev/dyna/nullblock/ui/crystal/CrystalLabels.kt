package dev.dyna.nullblock.ui.crystal

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.crystal.CrystalColor
import dev.dyna.nullblock.crystal.CrystalEndReason
import dev.dyna.nullblock.crystal.CrystalMode
import dev.dyna.nullblock.crystal.CrystalSpecial
import dev.dyna.nullblock.crystal.MegaComboKind
import dev.dyna.nullblock.ui.game.ModeChip
import dev.dyna.nullblock.ui.theme.LocalPalette

private fun sentence(name: String) = name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }

val CrystalMode.label: String get() = name
val CrystalColor.label: String get() = sentence(name)
val MegaComboKind.label: String get() = sentence(name)

fun CrystalEndReason.headline(mode: CrystalMode): String = when (this) {
    CrystalEndReason.MOVES_SPENT -> "Moves spent"
    CrystalEndReason.TIME_UP -> "Time's up"
    CrystalEndReason.FORFEIT -> if (mode == CrystalMode.ZEN) "Zen complete" else "Session ended"
}

@Composable
fun CrystalModeBadge(mode: CrystalMode, suffix: String = "") {
    val p = LocalPalette.current
    ModeChip(mode.label + suffix, when (mode) {
        CrystalMode.CLASSIC -> p.crystals[CrystalColor.SAPPHIRE.ordinal]
        CrystalMode.DAILY -> p.crystals[CrystalColor.AMBER.ordinal]
        CrystalMode.ZEN -> p.zen
        CrystalMode.BLITZ -> p.crystals[CrystalColor.RUBY.ordinal]
        CrystalMode.ARCANE -> p.crystals[CrystalColor.AMETHYST.ordinal]
    })
}

/** The two specials whose swap makes this combo, as the board would show them. */
@Composable
internal fun ComboGlyph(kind: MegaComboKind, side: Dp, modifier: Modifier = Modifier) {
    val (first, second) = when (kind) {
        MegaComboKind.NONE -> return
        MegaComboKind.CROSS_CLEAVE -> CrystalSpecial.BEAM_H to CrystalSpecial.BEAM_V
        MegaComboKind.HYPER_CROSS -> CrystalSpecial.BEAM_H to CrystalSpecial.NOVA
        MegaComboKind.SUPERNOVA -> CrystalSpecial.NOVA to CrystalSpecial.NOVA
        MegaComboKind.PRISM_STORM -> CrystalSpecial.PRISM to CrystalSpecial.BEAM_H
        MegaComboKind.PRISM_NOVA -> CrystalSpecial.PRISM to CrystalSpecial.NOVA
        MegaComboKind.TOTAL_ANNIHILATION -> CrystalSpecial.PRISM to CrystalSpecial.PRISM
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        CrystalGlyph(CrystalColor.SAPPHIRE, side, special = first)
        CrystalGlyph(CrystalColor.AMETHYST, side, Modifier.offset(x = (-3).dp), special = second)
    }
}
