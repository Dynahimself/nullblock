package dev.dyna.nullblock.ui.crystal

import androidx.compose.runtime.Composable
import dev.dyna.nullblock.crystal.CrystalEndReason
import dev.dyna.nullblock.crystal.CrystalMode
import dev.dyna.nullblock.ui.decimal
import dev.dyna.nullblock.ui.duration
import dev.dyna.nullblock.ui.game.Emblem
import dev.dyna.nullblock.ui.game.EmblemFigure
import dev.dyna.nullblock.ui.game.ResultCard
import dev.dyna.nullblock.ui.game.perMinute
import dev.dyna.nullblock.ui.grouped
import dev.dyna.nullblock.ui.short
import dev.dyna.nullblock.ui.theme.LocalPalette

/** [delayMs] holds the card back while the last chain is still paying out. */
@Composable
fun CrystalOverCard(report: CrystalRunReport, delayMs: Int, onPlayAgain: () -> Unit, onReplay: () -> Unit,
    onInspect: () -> Unit, onDismiss: () -> Unit, onCopied: () -> Unit) {
    val p = LocalPalette.current
    val mode = report.info.mode
    ResultCard(report.reason.headline(mode), report, report.score, report.best, report.newBest, report.info.seedCode,
        badge = { CrystalModeBadge(mode, report.info.dailyDate?.let { " " + it.short() }.orEmpty()) },
        emblem = {
            when {
                report.reason == CrystalEndReason.MOVES_SPENT -> Emblem("Each swap", "points", p.accent) {
                    EmblemFigure(grouped(report.score / report.moves.coerceAtLeast(1)))
                }
                report.reason == CrystalEndReason.TIME_UP -> Emblem("${mode.clockMs / 1000}s BLITZ", "swaps a minute", p.warning) {
                    EmblemFigure(decimal(perMinute(report.moves, report.activeMs)))
                }
                mode == CrystalMode.ZEN -> Emblem("Zen", "swaps a minute", p.zen) {
                    EmblemFigure(decimal(perMinute(report.moves, report.activeMs)))
                }
                else -> Emblem("Session", "Ended early", p.hairline) {
                    EmblemFigure(mode.moveBudget?.let { "${report.moves}/$it" } ?: "${report.moves}")
                }
            }
        },
        stats = listOf("Swaps" to "${report.moves}", "Crystals" to grouped(report.crystals.toLong()),
            "Peak chain" to "${report.maxDepth}×", "Specials" to "${report.specials}", "Mega combos" to "${report.megaCombos}",
            "Active time" to duration(report.activeMs)),
        onPlayAgain, onReplay, onInspect, onDismiss, onCopied, delayMs)
}
