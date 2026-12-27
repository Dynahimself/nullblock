package dev.dyna.nullblock.ui.words

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.engine.SeedCode
import dev.dyna.nullblock.ui.components.*
import dev.dyna.nullblock.ui.game.FigureRow
import dev.dyna.nullblock.ui.game.NewRunForm
import dev.dyna.nullblock.ui.game.Rule
import dev.dyna.nullblock.ui.game.RunSeed
import dev.dyna.nullblock.ui.short
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type
import dev.dyna.nullblock.words.*
import java.time.LocalDate

/** Four over three. The long names share a row with short ones, so none is squeezed. */
private val subjects = listOf(WordCategory.MIXED, WordCategory.SYSTEMS, WordCategory.COSMOS, WordCategory.NATURE,
    WordCategory.PHILOSOPHY, WordCategory.ARCANA, WordCategory.EVERYDAY)

@Composable
fun WordNewRunSheet(session: WordSession, onDismiss: () -> Unit, onStarted: () -> Unit = onDismiss) {
    val engine = session.engine ?: return
    var mode by remember { mutableStateOf(engine.info.mode) }
    var category by remember { mutableStateOf(session.category) }
    val today = remember { LocalDate.now() }
    Sheet("New run", onDismiss) {
        Segmented(WordMode.entries, mode, { mode = it }, Modifier.fillMaxWidth(), strong = true, fitted = true) { it.label }
        if (mode != WordMode.DAILY) {
            Text("Words about", style = Type.label, color = LocalPalette.current.subtext, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
            SegmentedRows(subjects, category, { category = it }, columns = 4, Modifier.fillMaxWidth()) { it.name }
        }
        NewRunForm(
            when (mode) {
                WordMode.CLASSIC -> "${mode.wordCount} hidden words on a ${mode.size}×${mode.size} board. Fast finds and long streaks pay up to 2.5×."
                WordMode.DAILY -> "Everyone gets the same board on ${today.short()}. Today is about ${WordFairnessSpec.dailyCategory(today).label}."
                WordMode.ZEN -> "Board after board, with no clock and no penalty. Finish whenever you like."
                WordMode.BLITZ -> "${mode.clockMs / 1000} seconds at 1.5× points on a ${mode.size}×${mode.size} board. Every word buys more time."
                WordMode.CIPHER -> "Clues instead of words, runes that double them, and Surge for three kinds of hint."
            },
            daily = if (mode == WordMode.DAILY) WordRunInfo.daily(today).seedCode else null, today,
            endsAt = engine.score.takeIf { engine.info.mode == mode && !engine.isOver && engine.words > 0 },
            onCopied = { session.notice = "Seed copied" }
        ) { code ->
            session.startRun(if (mode == WordMode.DAILY) WordRunInfo.daily(today)
                else WordRunInfo(mode, code?.let(SeedCode::decode) ?: SeedCode.random(), category))
            onStarted()
        }
    }
}

/** What the sheet says about Words. Every number is read from [WordFairnessSpec], the modes and the dictionary. */
@Composable
fun WordFairnessPage(session: WordSession, onNewRun: () -> Unit) {
    val info = session.engine?.info
    if (info != null) RunSeed(info.seedCode, { session.notice = "Seed copied" }, onNewRun) {
        WordModeBadge(info.mode, info.dailyDate?.let { " " + it.short() }.orEmpty())
        CategoryChip(info.category)
    }
    WordRules(Modifier.padding(top = 18.dp))
}

@Composable
private fun WordRules(modifier: Modifier) {
    val p = LocalPalette.current
    val spec = WordFairnessSpec
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Heading("The board never reacts to you", trailing = "rules v${spec.version}")
            Text("The seed, mode, category and wave decide everything. They run two separate streams of SplitMix64 numbers: one picks " +
                "and hides the words, the other fills the gaps and places the runes. Neither can see your score, streak, clock or " +
                "swipes.", style = Type.body, color = p.subtext)
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Heading("${WordDictionary.all.size} words, all on your phone")
            Text("Every puzzle mixes short, medium and long words, and MIXED draws on all ${WordCategory.themes.size} categories. A " +
                "word only returns once its whole group has had a turn.", style = Type.body, color = p.subtext)
            FigureRow(WordCategory.themes.take(3).map { "${WordDictionary.range(it).count()}" to it.label })
            FigureRow(WordCategory.themes.drop(3).map { "${WordDictionary.range(it).count()}" to it.label })
        }
        Rule("Eight honest directions", "Directions come from a shuffled bag of all ${WordDirection.entries.size}, so no board hides " +
            "everything the same way. A swipe counts from either end. A word with a J, Q, X or Z always gets a decoy of that " +
            "letter, and filler that spells a target a second time is drawn again.")
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Heading("Scoring")
            Text("A word pays exactly ${spec.letterPoints} points a letter. Speed and streak each add up to 0.75× on top of ×1, for " +
                "×${quarters(spec.multiplierQuarters(99, 0))} at best:", style = Type.body, color = p.subtext)
            FigureRow(listOf(5_000L, 10_000L, 20_000L).map { "+" + quarters(spec.multiplierQuarters(1, it) - 4) + "×" to "within ${it / 1000}s" })
            FigureRow((2..4).map { "+" + quarters(spec.multiplierQuarters(it, Long.MAX_VALUE) - 4) + "×" to if (it == 4) "streak 4 and up" else "streak $it" })
        }
        Rule("False swipes", "A straight line over ${spec.minSwipe} letters or more that is no target ends the streak and counts against your " +
            "accuracy. It never costs points or time. One or two letters are a slip and are not counted, and neither is a word you " +
            "already have.")
        Rule("Zen", "Every word pays ×1 and there is no streak, so there is nothing to lose. A cleared board deals the next one until " +
            "you finish.")
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Heading("Blitz")
            Text("You start with ${WordMode.BLITZ.clockMs / 1000} seconds, which is also the most you can hold. All points count " +
                "×${quarters((spec.points(4, 4, false, WordMode.BLITZ) * 4 / spec.points(4, 4, false, WordMode.CLASSIC)).toInt())} and " +
                "every find buys time back:", style = Type.body, color = p.subtext)
            FigureRow(listOf(4, 6, 8).map { "+${spec.timeBonusMs(it) / 1000}s" to if (it == 8) "8 or more" else "$it letters" } +
                ("+${spec.waveBonusMs / 1000}s" to "board cleared"))
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Heading("Cipher")
            Text("The bank shows clues and lengths. A word that crosses a rune pays double, once. Unaided finds charge Surge by " +
                "${spec.surgeGain(1, Long.MAX_VALUE, 0)} to ${spec.surgeGain(4, 0, 0)}, plus ${spec.surgeGain(1, Long.MAX_VALUE, 1) - spec.surgeGain(1, Long.MAX_VALUE, 0)} " +
                "for every rune, up to ${spec.maxCharge}. It pays for:", style = Type.body, color = p.subtext)
            HintRow(Glyph.PING, p.prism, "Ping", "Marks the first letter", WordAbility.HINT_FIRST)
            HintRow(Glyph.LETTER, p.ember, "Word", "Names the word and marks its first two letters", WordAbility.HINT_LETTER)
            HintRow(Glyph.SWEEP, p.nova, "Sweep", "Lights the whole path", WordAbility.SOLAR_SWEEP)
            Text("No hint finds a word for you: you still swipe it. A word found with help pays ×1, charges nothing, leaves the streak " +
                "where it was, and is marked as hinted in Telemetry.", style = Type.body, color = p.subtext)
        }
    }
}

@Composable
private fun HintRow(icon: Glyph, tint: Color, title: String, effect: String, ability: WordAbility) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().background(p.card, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        GlyphIcon(icon, tint, side = 20.dp)
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.strong, color = p.text, maxLines = 1)
            Text("$effect.", style = Type.label, color = p.subtext)
        }
        Text("${ability.cost}", style = Type.stat, color = p.text, maxLines = 1)
    }
}
