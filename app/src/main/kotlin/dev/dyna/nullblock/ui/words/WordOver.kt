package dev.dyna.nullblock.ui.words

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.ui.decimal
import dev.dyna.nullblock.ui.duration
import dev.dyna.nullblock.ui.game.Emblem
import dev.dyna.nullblock.ui.game.EmblemFigure
import dev.dyna.nullblock.ui.game.ResultCard
import dev.dyna.nullblock.ui.pace
import dev.dyna.nullblock.ui.percent
import dev.dyna.nullblock.ui.short
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.words.WordEndReason
import dev.dyna.nullblock.words.WordMode

/** [delayMs] holds the card back while the solved board still glows. */
@Composable
fun WordOverCard(report: WordRunReport, delayMs: Int, onPlayAgain: () -> Unit, onReplay: () -> Unit,
    onInspect: () -> Unit, onDismiss: () -> Unit, onCopied: () -> Unit) {
    val p = LocalPalette.current
    val mode = report.info.mode
    ResultCard(report.reason.headline(mode), report, report.score, report.best, report.newBest, report.info.seedCode,
        badge = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                WordModeBadge(mode, report.info.dailyDate?.let { " " + it.short() }.orEmpty())
                CategoryChip(report.info.category)
            }
        },
        emblem = {
            // Never a figure the grid below has as well.
            when {
                report.reason == WordEndReason.TIME_UP -> Emblem("${mode.clockMs / 1000}s BLITZ", "lasted", p.warning) {
                    EmblemFigure(duration(report.activeMs))
                }
                mode == WordMode.ZEN -> Emblem("Time taken", "unhurried", p.zen) { EmblemFigure(duration(report.activeMs)) }
                report.reason == WordEndReason.ALL_FOUND && mode == WordMode.CIPHER -> Emblem("Deciphered in", "active time", p.accent) {
                    EmblemFigure(duration(report.activeMs))
                }
                report.reason == WordEndReason.ALL_FOUND -> Emblem("Best streak", "without a miss", p.accent) {
                    EmblemFigure("${report.bestStreak}")
                }
                else -> Emblem("Session", "Ended early", p.hairline) { EmblemFigure("${report.words}/${report.target}") }
            }
        },
        stats = listOf("Words" to "${report.words}",
            if (mode == WordMode.CIPHER) "Hints" to "${report.hints}"
            else if (mode.endless) "Waves" to "${report.waves}" else "False swipes" to "${report.falseSwipes}",
            "Words / min" to decimal(report.wordsPerMinute), "Accuracy" to percent(report.accuracy),
            "Avg find" to pace(report.avgFindMs), if (mode.endless || mode == WordMode.CIPHER) "False swipes" to "${report.falseSwipes}"
            else "Active time" to duration(report.activeMs)),
        onPlayAgain, onReplay, onInspect, onDismiss, onCopied, delayMs)
}
