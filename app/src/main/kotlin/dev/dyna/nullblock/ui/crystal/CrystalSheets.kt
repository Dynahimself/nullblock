package dev.dyna.nullblock.ui.crystal

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.crystal.*
import dev.dyna.nullblock.engine.SeedCode
import dev.dyna.nullblock.ui.components.*
import dev.dyna.nullblock.ui.decimal
import dev.dyna.nullblock.ui.game.FigureRow
import dev.dyna.nullblock.ui.game.NewRunForm
import dev.dyna.nullblock.ui.game.Rule
import dev.dyna.nullblock.ui.game.RunSeed
import dev.dyna.nullblock.ui.short
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type
import java.time.LocalDate

@Composable
fun CrystalNewRunSheet(session: CrystalSession, onDismiss: () -> Unit, onStarted: () -> Unit = onDismiss) {
    val engine = session.engine ?: return
    var mode by remember { mutableStateOf(engine.info.mode) }
    val today = remember { LocalDate.now() }
    Sheet("New run", onDismiss) {
        Segmented(CrystalMode.entries, mode, { mode = it }, Modifier.fillMaxWidth(), strong = true, fitted = true) { it.label }
        NewRunForm(
            when (mode) {
                CrystalMode.CLASSIC -> "${mode.moveBudget} swaps. Build long chains and save your specials for combos."
                CrystalMode.DAILY -> "Everyone gets the same ${mode.moveBudget} moves and the same drops on ${today.short()}."
                CrystalMode.ZEN -> "No move limit and no clock. Finish whenever you like."
                CrystalMode.BLITZ -> "${mode.clockMs / 1000} seconds at 1.5× points. Chains buy more time."
                CrystalMode.ARCANE -> "${mode.moveBudget} swaps, ${mode.hues} hues, and Surge to shatter any crystal or transmute a plain one."
            },
            daily = if (mode == CrystalMode.DAILY) CrystalRunInfo.daily(today).seedCode else null, today,
            endsAt = engine.score.takeIf { engine.info.mode == mode && !engine.isOver && engine.moves > 0 },
            onCopied = { session.notice = "Seed copied" }
        ) { code ->
            session.startRun(if (mode == CrystalMode.DAILY) CrystalRunInfo.daily(today)
                else CrystalRunInfo(mode, code?.let(SeedCode::decode) ?: SeedCode.random()))
            onStarted()
        }
    }
}

/** What the sheet says about Crystal. Every number is read from [CrystalFairnessSpec] and the modes. */
@Composable
fun CrystalFairnessPage(session: CrystalSession, onNewRun: () -> Unit) {
    val info = session.engine?.info
    if (info != null) RunSeed(info.seedCode, { session.notice = "Seed copied" }, onNewRun) {
        CrystalModeBadge(info.mode, info.dailyDate?.let { " " + it.short() }.orEmpty())
    }
    CrystalRules(Modifier.padding(top = 18.dp))
}

@Composable
private fun CrystalRules(modifier: Modifier) {
    val p = LocalPalette.current
    val spec = CrystalFairnessSpec
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Heading("The drops never react to you", trailing = "rules v${spec.version}")
            Text("The seed runs two separate streams of SplitMix64 numbers. One deals the opening and every crystal that falls. " +
                "The other only shuffles a board with no swap left, so a shuffle never changes later drops. Neither stream can see " +
                "your score, chains, clock or moves.", style = Type.body, color = p.subtext)
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Heading("Craft a special")
            RuleRow("Beam", "Match 4 in a row", "Clears the whole line", spec.craftBonus(CrystalSpecial.BEAM_H)) {
                CrystalGlyph(CrystalColor.SAPPHIRE, 38.dp, special = CrystalSpecial.BEAM_H)
            }
            RuleRow("Nova", "Match an L or a T", "Clears the 3×3 around it", spec.craftBonus(CrystalSpecial.NOVA)) {
                CrystalGlyph(CrystalColor.AMBER, 38.dp, special = CrystalSpecial.NOVA)
            }
            RuleRow("Prism", "Match 5 in a row", "Clears one hue everywhere", spec.craftBonus(CrystalSpecial.PRISM)) {
                CrystalGlyph(CrystalColor.AMETHYST, 38.dp, special = CrystalSpecial.PRISM)
            }
            Text("Setting one off pays again: ${spec.triggerBonus(CrystalSpecial.BEAM_H)} for a Beam, " +
                "${spec.triggerBonus(CrystalSpecial.NOVA)} for a Nova, ${spec.triggerBonus(CrystalSpecial.PRISM)} for a Prism.",
                style = Type.body, color = p.subtext)
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Heading("Swap two specials")
            for (kind in combos) RuleRow(kind.label, null, comboEffect(kind), spec.comboBonus(kind)) { ComboGlyph(kind, 30.dp) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Heading("Scoring")
            Text("Each crystal is worth ${spec.crystalPoints}, plus the bonuses above. Matches that fall into place by themselves " +
                "multiply all of it, one step for every link in the chain:", style = Type.body, color = p.subtext)
            FigureRow((1..5).map { depth ->
                val times = spec.points(100, depth, CrystalMode.CLASSIC) / 100.0
                "×${decimal(times, if (times % 1.0 == 0.0) 0 else 1)}" to if (depth == 1) "your swap" else "chain $depth"
            })
        }
        Rule("Arcane", "Arcane deals ${CrystalMode.ARCANE.hues} hues. Swaps that craft, chain or set off specials fill the Surge " +
            "meter up to ${spec.maxCharge}. Shatter (${CrystalAbility.SHATTER.cost}) destroys any crystal and sets off a special. " +
            "Transmute (${CrystalAbility.TRANSMUTE.cost}) turns a plain crystal into a Beam or a Nova and refunds " +
            "${spec.transmuteMomentum}. Neither costs a move or charges the meter.")
        Rule("Blitz", "You start with ${CrystalMode.BLITZ.clockMs / 1000} seconds, which is also the most you can hold. All points " +
            "count ×${decimal(spec.points(100, 1, CrystalMode.BLITZ) / 100.0)}. Every chain link after the first adds " +
            "${decimal(spec.timeBonusMs(2) / 1000.0)} seconds. The clock stops whenever the board is not on screen.")
        Rule("No swap left", "The crystals already on the board, specials included, are shuffled until a swap exists. It costs " +
            "no move and pays no points.")
    }
}

@Composable
private fun RuleRow(title: String, how: String?, effect: String, bonus: Int, glyph: @Composable () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().background(p.card, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 7.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Box(Modifier.width(if (how == null) 58.dp else 40.dp), Alignment.CenterStart) { glyph() }
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.strong, color = p.text, maxLines = 1)
            if (how != null) Text("$how.", style = Type.label, color = p.text)
            Text("$effect.", style = Type.label, color = p.subtext)
        }
        Text("+$bonus", style = Type.stat, color = p.text, maxLines = 1)
    }
}

/** Cheapest first, the order they are usually met in. */
internal val combos = MegaComboKind.entries.filter { it != MegaComboKind.NONE }.sortedBy(CrystalFairnessSpec::comboBonus)

private fun comboEffect(kind: MegaComboKind) = when (kind) {
    MegaComboKind.NONE -> ""
    MegaComboKind.CROSS_CLEAVE -> "Clears the row and the column"
    MegaComboKind.SUPERNOVA -> "Clears the 5×5 around it"
    MegaComboKind.HYPER_CROSS -> "Clears three rows and three columns"
    MegaComboKind.PRISM_STORM -> "Turns a hue into Beams and fires them all"
    MegaComboKind.PRISM_NOVA -> "Turns a hue into Novas and fires them all"
    MegaComboKind.TOTAL_ANNIHILATION -> "Clears the whole board"
}
