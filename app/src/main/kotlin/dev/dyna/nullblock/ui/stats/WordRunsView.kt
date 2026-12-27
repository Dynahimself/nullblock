package dev.dyna.nullblock.ui.stats

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.data.WordTelemetryRepository
import dev.dyna.nullblock.telemetry.WordFindRecord
import dev.dyna.nullblock.telemetry.WordPostMortem
import dev.dyna.nullblock.telemetry.WordRunSummary
import dev.dyna.nullblock.ui.*
import dev.dyna.nullblock.ui.components.*
import dev.dyna.nullblock.ui.game.StatGrid
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type
import dev.dyna.nullblock.ui.words.*
import dev.dyna.nullblock.words.WordEngine
import dev.dyna.nullblock.words.WordMode
import dev.dyna.nullblock.words.WordSnapshot

@Composable
internal fun WordRunsView(queries: WordLabQueries, onOpen: (String) -> Unit) {
    var limit by remember(queries.filter) { mutableIntStateOf(PAGE) }
    val query = rememberQuery(queries, limit) { queries.runs(limit + 1) }
    val runs = query.value ?: return if (query.failed) EmptyLab(queries.filter.narrow, true) else Unit
    if (runs.isEmpty()) return EmptyLab(queries.filter.narrow)
    val best = remember(runs) { runs.maxOf { it.score } }
    RunList(runs, limit, { limit += PAGE }, query.stale, { it.runId }) { run ->
        RunRow(run.score, run.score == best, run.startedAtMs, { onOpen(run.runId) }, { WordModeBadge(run.mode) },
            listOf(Figure("${run.words}", if (run.words == 1) "word" else "words", 58f), Figure(decimal(run.wordsPerMinute), "wpm", 58f),
                Figure(decimal(run.accuracy, 0) + "%", "hit", 52f)), { SubjectMark(run) }) { EndMark(run.endReason.headline(run.mode)) }
    }
}

/** The category in small, because the mode already has the chip. */
@Composable
private fun SubjectMark(run: WordRunSummary) {
    val p = LocalPalette.current
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        DotKey(run.category.tint(p), 7.dp)
        Text(run.category.label, style = Type.label, color = p.subtext, maxLines = 1, softWrap = false)
    }
}

@Composable
fun WordPostMortemScreen(id: String, telemetry: WordTelemetryRepository, onBack: () -> Unit, onReplay: (WordRunSummary) -> Unit,
    onNotice: (String) -> Unit, modifier: Modifier = Modifier) {
    val query = rememberQuery(id) { telemetry.postMortem(id) }
    val run = query.value?.summary
    PostMortemPage(run?.startedAtMs, !query.stale, onBack, { if (run != null) onReplay(run) }, modifier,
        { if (run != null) WordModeBadge(run.mode, run.dailyDate?.let { " " + it.short() }.orEmpty()) }) {
        query.value?.let { PostMortem(it, onNotice) }
    }
}

/** Lazy, because an endless run can hold hundreds of finds. */
@Composable
private fun PostMortem(post: WordPostMortem, onNotice: (String) -> Unit) {
    val p = LocalPalette.current
    val run = post.summary
    val slowest = remember(post) { post.finds.maxOfOrNull { it.timing.thinkMs }?.coerceAtLeast(1) ?: 1 }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 14.dp)) {
        item {
            Panel(padding = 12.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(grouped(run.score), style = Type.hero, color = p.text, maxLines = 1)
                        Text("${run.endReason.headline(run.mode)} · ${if (run.words == 1) "1 word" else "${run.words} words"}",
                            style = Type.label, color = p.subtext, maxLines = 1)
                    }
                    CategoryChip(run.category)
                }
                SolvedBoard(post.finalState, 308.dp, Modifier.padding(top = 10.dp).align(Alignment.CenterHorizontally))
                val left = post.finalState.puzzle.words.size - post.finalState.found.size
                Text(when {
                    left == 0 -> "Every word on the board was found."
                    run.mode.endless -> "The last board, wave ${post.finalState.rng.wave}. Dashed: $left not found."
                    else -> "Dashed: $left not found."
                }, style = Type.label, color = p.subtext, modifier = Modifier.padding(top = 8.dp))
            }
        }
        item {
            Panel(Modifier.padding(top = 8.dp), padding = 12.dp) {
                val found = post.finds.sumOf { it.timing.thinkMs }.toDouble()
                StatGrid(stats = listOf("Words / min" to decimal(run.wordsPerMinute), "Accuracy" to percent(run.accuracy),
                    "False swipes" to "${run.falseSwipes}", "Avg find" to pace(found / post.finds.size.coerceAtLeast(1)),
                    if (run.mode == WordMode.CIPHER) "Hints" to "${run.hintsUsed}"
                    else if (run.mode.endless) "Waves" to "${run.waves}" else "Best streak" to "${run.bestStreak}",
                    "Active time" to duration(run.activePlayMs)), rowGap = 9)
                SeedChip(run.seedCode, { onNotice("Seed copied") }, Modifier.fillMaxWidth().padding(top = 12.dp))
            }
        }
        if (post.finds.isNotEmpty()) {
            item { Heading("Find by find", Modifier.padding(start = 2.dp, top = 14.dp, bottom = 6.dp), trailing = "Time since the last") }
            items(post.finds, key = { it.index }) { FindRow(it, slowest) }
        }
    }
}

@Composable
private fun FindRow(find: WordFindRecord, slowest: Long) {
    val p = LocalPalette.current
    val hue = p.blocks[(find.index - 1) % p.blocks.size]
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp).height(38.dp).background(p.card, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        DirectionArrow(find.direction, hue, 16.dp)
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(find.word, style = Type.key, color = p.text, maxLines = 1, softWrap = false)
                if (find.reversedSwipe) Tag("REV", p.steel)
                if (find.hintAssisted) Tag("HINT", p.ember)
                if (find.bonusHit) Tag("2×", p.nova)
            }
            Box(Modifier.fillMaxWidth().height(3.dp).background(p.surface, RoundedCornerShape(2.dp))) {
                Box(Modifier.fillMaxWidth((find.timing.thinkMs.toFloat() / slowest).coerceIn(.01f, 1f)).fillMaxHeight()
                    .background(hue, RoundedCornerShape(2.dp)))
            }
        }
        Text(seconds(find.timing.thinkMs.toDouble()), style = Type.mono, color = p.text, maxLines = 1, textAlign = TextAlign.End,
            modifier = Modifier.widthIn(min = 48.dp))
        Text("+${find.points}", style = Type.mono, color = p.subtext, maxLines = 1, textAlign = TextAlign.End, modifier = Modifier.widthIn(min = 40.dp))
    }
}

@Composable
private fun Tag(text: String, tint: Color) {
    val p = LocalPalette.current
    val ground = p.wash(tint, .16f)
    Text(text, style = Type.tiny, color = p.legible(tint, ground), maxLines = 1, softWrap = false,
        modifier = Modifier.background(ground, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
}

/** The last board with its answers: pills where a word was found, dashes where one was missed, filler stepped back. */
@Composable
internal fun SolvedBoard(state: WordSnapshot, most: Dp, modifier: Modifier = Modifier) = BoxWithConstraints(modifier) {
    val p = LocalPalette.current
    val density = LocalDensity.current
    val side = minOf(maxWidth, most)
    val px = with(density) { side.toPx() }
    val puzzle = state.puzzle
    val n = puzzle.grid.size
    val g = remember(n, px, density) { WordGeometry(n, px, px, density.density) }
    val art = rememberWordArt(g.cell, density.density)
    val inWord = remember(puzzle) { BooleanArray(n * n).also { for (word in puzzle.words) for (i in 0 until word.path.length) it[word.path[i]] = true } }
    val dashed = remember(art) { Stroke(art.hair.width * 1.4f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(g.cell * .16f, g.cell * .12f))) }
    Canvas(Modifier.size(side).semantics { contentDescription = "Final board, ${state.found.size} of ${puzzle.words.size} words found" }) {
        letterWell(art, g, density.density)
        for (cell in puzzle.bonusCells) with(art) { rune(g.centerX(cell), g.centerY(cell), alpha = .7f) }
        for (i in puzzle.words.indices) {
            val path = puzzle.words[i].path
            val order = state.found.indexOf(i)
            if (order < 0) along(path, 0f, path.length - 1f, WordArt.FOUND, p.subtext, .8f, art, g, dashed)
            else foundPill(path, order % WordEngine.PALETTE_SLOTS, 1f, art, g)
        }
        with(art.letters) {
            for (i in 0 until n * n) letter(puzzle.grid.letter(i), g.centerX(i), g.centerY(i), if (inWord[i]) art.tiles.ink else art.tiles.quiet,
                if (inWord[i]) 1f else .55f)
        }
    }
}
