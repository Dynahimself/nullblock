package dev.dyna.nullblock.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.data.TelemetryRepository
import dev.dyna.nullblock.engine.PieceCatalog
import dev.dyna.nullblock.telemetry.*
import dev.dyna.nullblock.ui.*
import dev.dyna.nullblock.ui.components.*
import dev.dyna.nullblock.ui.game.PieceGlyph
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type

private enum class PieceSort { KILLERS, CLEARS, MISSED, THINK, DRAWS }

@Composable
internal fun PiecesView(telemetry: TelemetryRepository, filter: StatsFilter) {
    val query = rememberQuery(filter) { telemetry.mastery(filter) }
    val pieces = query.value ?: return if (query.failed) EmptyLab(filter, true) else Unit
    if (pieces.all { it.draws == 0L }) return EmptyLab(filter)
    val p = LocalPalette.current
    var sort by remember { mutableStateOf(PieceSort.KILLERS) }
    val sorted = remember(pieces, sort) {
        val key: (PieceMasteryStat) -> Double = when (sort) {
            PieceSort.KILLERS -> { it -> it.killerCount.toDouble() }
            PieceSort.CLEARS -> { it -> it.clearRate }
            PieceSort.MISSED -> { it -> it.missedClearRate }
            PieceSort.THINK -> { it -> it.avgThinkMs }
            PieceSort.DRAWS -> { it -> it.draws.toDouble() }
        }
        pieces.sortedWith(compareByDescending(key).thenByDescending { it.draws }.thenBy { it.pieceId })
    }
    val nemeses = remember(pieces) { pieces.filter { it.killerCount > 0 }.sortedByDescending { it.killerCount }.take(3) }
    val deaths = pieces.sumOf { it.killerCount }.coerceAtLeast(1)
    LabScroll(query.stale) {
        if (nemeses.isNotEmpty()) Panel {
            Heading("Nemesis pieces", trailing = "They ended the most runs")
            Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp)) {
                for ((i, piece) in nemeses.withIndex()) {
                    Column(
                        Modifier.weight(1f).background(p.well, RoundedCornerShape(13.dp))
                            .border(1.dp, if (i == 0) p.danger.copy(alpha = .7f) else p.hairline, RoundedCornerShape(13.dp))
                            .padding(vertical = 10.dp, horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        PieceGlyph(PieceCatalog[piece.pieceId], 58.dp, maxCell = .22f)
                        Text(pieceLabel(piece.pieceId), style = Type.label, color = p.subtext, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                        Text(if (piece.killerCount == 1L) "1 kill" else "${piece.killerCount} kills", style = Type.stat, color = p.text)
                        Text(percent(piece.killerCount * 100.0 / deaths) + " of runs", style = Type.tiny, color = p.subtext)
                    }
                }
                repeat(3 - nemeses.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Panel {
            Heading("Piece mastery", trailing = "Highest first")
            Segmented(PieceSort.entries, sort, { sort = it }, Modifier.fillMaxWidth().padding(top = 8.dp), height = 36.dp,
                style = Type.label, fitted = true) { it.name }
            Row(Modifier.padding(top = 10.dp, bottom = 4.dp)) {
                Text("Piece", style = Type.tiny, color = p.faint, modifier = Modifier.weight(1f))
                for ((name, column) in listOf("Draws" to PieceSort.DRAWS, "Think" to PieceSort.THINK, "Clear" to PieceSort.CLEARS,
                    "Missed" to PieceSort.MISSED, "Kills" to PieceSort.KILLERS)) {
                    Text(name, style = Type.tiny, color = if (column == sort) p.accent else p.faint, textAlign = TextAlign.End,
                        modifier = Modifier.width(if (column == PieceSort.KILLERS) 34.dp else 43.dp))
                }
            }
            for (piece in sorted) MasteryRow(piece, sort)
        }
    }
}

@Composable
private fun MasteryRow(piece: PieceMasteryStat, sort: PieceSort) {
    val p = LocalPalette.current
    Box(Modifier.fillMaxWidth().height(1.dp).background(p.hairline.copy(alpha = .6f)))
    Row(Modifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically) {
        PieceGlyph(PieceCatalog[piece.pieceId], 30.dp, maxCell = .24f)
        Text(pieceLabel(piece.pieceId), style = Type.label, color = p.text, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 8.dp))
        val played = piece.placements > 0
        for ((value, column) in listOf(grouped(piece.draws) to PieceSort.DRAWS,
            (if (played) decimal(piece.avgThinkMs / 1000, 1) + "s" else "–") to PieceSort.THINK,
            (if (played) decimal(piece.clearRate, 0) + "%" else "–") to PieceSort.CLEARS,
            (if (played) decimal(piece.missedClearRate, 0) + "%" else "–") to PieceSort.MISSED,
            grouped(piece.killerCount) to PieceSort.KILLERS)) {
            val on = column == sort
            Text(value, style = if (on) Type.strong else Type.label, color = if (on) p.text else p.subtext, textAlign = TextAlign.End,
                maxLines = 1, modifier = Modifier.width(if (column == PieceSort.KILLERS) 34.dp else 43.dp))
        }
    }
}
