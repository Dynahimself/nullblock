package dev.dyna.nullblock.ui.game

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.flux.Ability
import dev.dyna.nullblock.ui.components.*
import dev.dyna.nullblock.ui.decimal
import dev.dyna.nullblock.ui.grouped
import dev.dyna.nullblock.ui.label
import dev.dyna.nullblock.ui.playableModes
import dev.dyna.nullblock.ui.short
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type
import java.time.LocalDate

/** Keeps hex digits only and restores the dashes, so a pasted or typed code always lines up. */
internal fun formatSeed(raw: String): String {
    val upper = raw.trim().uppercase()
    val body = if (upper.startsWith("NB")) upper.drop(2) else upper
    val hex = body.filter { it in '0'..'9' || it in 'A'..'F' }.take(16)
    return if (hex.isEmpty()) "" else "NB-" + hex.chunked(4).joinToString("-")
}

internal fun parseSeed(text: String): Long? = runCatching { SeedCode.decode(text) }.getOrNull()

@Composable
fun NewRunSheet(session: GameSession, onDismiss: () -> Unit, onStarted: () -> Unit = onDismiss) {
    val engine = session.engine ?: return
    var mode by remember { mutableStateOf(engine.info.mode) }
    val today = remember { LocalDate.now() }
    fun launch(info: RunInfo) {
        session.startRun(info)
        onStarted()
    }
    Sheet("New run", onDismiss) {
        Segmented(playableModes, mode, { mode = it }, Modifier.fillMaxWidth(), strong = true, fitted = true) { it.label }
        NewRunForm(
            when (mode) {
                GameMode.PURE -> "The classic rules, with no special tiles or abilities."
                GameMode.PURE_DAILY -> "Everyone gets the same pieces on ${today.short()}."
                GameMode.FLUX -> "Special tiles, chain reactions and three Surge abilities."
                GameMode.ZEN -> "No game over. A blocked board clears its own breathing room."
                GameMode.BLITZ -> "${FairnessSpec.blitzBankMs / 1000} seconds. Every line you clear buys more time."
            },
            daily = if (mode == GameMode.PURE_DAILY) RunInfo.daily(today).seedCode else null, today,
            endsAt = engine.score.takeIf { engine.info.mode == mode && engine.death == null && engine.moves > 0 },
            onCopied = { session.notice = "Seed copied" }
        ) { seed ->
            launch(if (mode == GameMode.PURE_DAILY) RunInfo.daily(today) else RunInfo(mode, seed ?: SeedCode.random()))
        }
    }
}

/**
 * The part of a new run all games share. [daily] is the day's fixed seed code, or null where any
 * seed goes. [onStart] receives null when the player leaves the seed to chance. [endsAt] is the
 * score of the unfinished run this one would replace.
 */
@Composable
internal fun NewRunForm(about: String, daily: String?, today: LocalDate, endsAt: Long?, onCopied: () -> Unit,
    onStart: (Long?) -> Unit) {
    val p = LocalPalette.current
    var field by remember { mutableStateOf(TextFieldValue()) }
    val seed = parseSeed(field.text)
    Text(about, style = Type.body, color = p.subtext, modifier = Modifier.padding(top = 10.dp, bottom = 12.dp))
    if (daily != null) {
        SeedChip(daily, onCopied, Modifier.fillMaxWidth())
        KeyButton("START ${today.short().uppercase()} DAILY", { onStart(null) },
            Modifier.fillMaxWidth().padding(top = 12.dp), KeyTone.PRIMARY, height = 52.dp)
    } else {
        KeyButton("START RANDOM SEED", { onStart(null) }, Modifier.fillMaxWidth(), KeyTone.PRIMARY, height = 52.dp,
            icon = Glyph.SEED)
        Heading("Play a specific seed", Modifier.padding(top = 20.dp, bottom = 8.dp))
        BasicTextField(
            field, { next ->
                val text = formatSeed(next.text)
                field = TextFieldValue(text, TextRange(text.length))
            },
            Modifier.fillMaxWidth().height(48.dp).background(p.crust, RoundedCornerShape(11.dp))
                .border(1.dp, if (seed != null) p.success else p.hairline, RoundedCornerShape(11.dp))
                .semantics { contentDescription = "Seed code" }.padding(horizontal = 14.dp),
            textStyle = Type.mono.copy(color = p.text), singleLine = true, cursorBrush = SolidColor(p.accent),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions { seed?.let(onStart) },
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (field.text.isEmpty()) Text("NB-XXXX-XXXX-XXXX-XXXX", style = Type.mono, color = p.legible(p.faint, p.crust))
                    inner()
                }
            }
        )
        val digits = field.text.count { it.isLetterOrDigit() } - if (field.text.isEmpty()) 0 else 2
        Text(if (seed != null) "Ready to play." else if (digits <= 0) "Paste a code or type its 16 characters (0–9, A–F)."
            else "${16 - digits} more to go.", style = Type.label, color = if (seed != null) p.legible(p.success, p.base) else p.subtext,
            modifier = Modifier.padding(top = 6.dp))
        KeyButton("START THIS SEED", { seed?.let(onStart) }, Modifier.fillMaxWidth().padding(top = 10.dp), enabled = seed != null)
    }
    if (endsAt != null) {
        Text("Your current run ends at ${grouped(endsAt)} points and is saved to Telemetry.",
            style = Type.body, color = p.legible(p.warning, p.base), modifier = Modifier.padding(top = 14.dp))
    }
}

/** What the sheet says about Block. Every number is read from [FairnessSpec] and the catalogue. */
@Composable
fun FairnessPage(session: GameSession, onNewRun: () -> Unit) {
    val info = session.engine?.info
    if (info != null) RunSeed(info.seedCode, { session.notice = "Seed copied" }, onNewRun) {
        ModeBadge(info.mode, info.dailyDate?.let { " " + it.short() }.orEmpty())
    }
    FairnessRules(Modifier.padding(top = 18.dp))
}

@Composable
internal fun RunSeed(code: String, onCopied: () -> Unit, onNewRun: () -> Unit, badge: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(bottom = 8.dp)) {
        Text("This run", style = Type.heading, color = LocalPalette.current.text, modifier = Modifier.weight(1f))
        badge()
    }
    SeedChip(code, onCopied, Modifier.fillMaxWidth())
    KeyButton("PLAY ANOTHER SEED", onNewRun, Modifier.fillMaxWidth().padding(top = 10.dp), icon = Glyph.SEED)
}

@Composable
private fun FairnessRules(modifier: Modifier) {
    val p = LocalPalette.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Rule("The pieces never react to you", "The seed alone decides every piece. The dealer cannot see your board, " +
            "score or skill, and there is no difficulty adjustment. The same seed always deals the same pieces.")
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Heading("A ${FairnessSpec.bagSize}-piece bag", trailing = "rules v${FairnessSpec.version}")
            Text("All ${FairnessSpec.bagSize} pieces are dealt before the bag is reshuffled.", style = Type.body, color = p.subtext)
            for (tier in Tier.entries) {
                val shapes = PieceCatalog.dealt.filter { it.tier == tier }
                Row(Modifier.fillMaxWidth().background(p.card, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.width(112.dp)) {
                        Text(tier.name.lowercase().replaceFirstChar { it.uppercase() }, style = Type.strong, color = p.text)
                        Text("${shapes.size} shapes × ${tier.copies} = ${shapes.size * tier.copies}", style = Type.label, color = p.subtext)
                    }
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
                        for (shape in shapes.takeLast(5)) PieceGlyph(shape, 30.dp, maxCell = .2f)
                    }
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Heading("Scoring")
            Text("Each block placed is worth 1. Clearing lines together pays more:", style = Type.body, color = p.subtext)
            FigureRow((1..5).map { "${FairnessSpec.baseClear(it)}" to if (it == 1) "1 line" else "$it lines" })
            Text("Every clear in a row adds half the base again: streak ×3 pays double. A streak survives " +
                "${FairnessSpec.streakWindow - 1} moves without a clear and ends on the next. An empty board pays " +
                "${FairnessSpec.perfectBonus(1)} times the streak.", style = Type.body, color = p.subtext)
        }
        Rule("Flux", "Every ${FairnessSpec.specialEvery}th piece carries one special tile, each kind equally likely. " +
            "Nova clears the 3×3 around it. Prism clears its row and column. Amp doubles the line score, up to " +
            "×${FairnessSpec.ampCap}, and adds ${FairnessSpec.ampCharge} Surge. Armor takes two hits. Surge pays for Rotate " +
            "(${Ability.ROTATE.cost}), Reroll (${Ability.REROLL.cost}) and Purge (${Ability.PURGE.cost}).")
        Rule("Zen", "Zen has no game over. When nothing in the tray fits, Zen Relief dissolves the ${FairnessSpec.reliefRows} " +
            "fullest rows and the ${FairnessSpec.reliefCols} fullest columns, then the fullest line left until a piece fits. " +
            "Relief pays no points, ends the streak and never changes which pieces come next.")
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Heading("Blitz")
            val base = FairnessSpec.clearScore(4, 1).toDouble()
            Text("You start with ${FairnessSpec.blitzBankMs / 1000} seconds, which is also the most you can hold. Clearing lines " +
                "pays ×${decimal(FairnessSpec.blitzClearScore(4, 1) / base)} and buys time back:", style = Type.body, color = p.subtext)
            FigureRow((1..4).map {
                "+${FairnessSpec.blitzBonusMs(it, 1) / 1000}s" to if (it == 1) "1 line" else if (it == 4) "4 or more" else "$it lines"
            })
            val extra = (FairnessSpec.blitzBonusMs(1, 2) - FairnessSpec.blitzBonusMs(1, 1)) / 1000
            Text("A streak of ×2 or better adds $extra more second${if (extra == 1L) "" else "s"}. The clock stops whenever the " +
                "board is not on screen.", style = Type.body, color = p.subtext)
        }
    }
}

/** Small figures side by side, each over its name. */
@Composable
internal fun FigureRow(figures: List<Pair<String, String>>) {
    val p = LocalPalette.current
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((value, name) in figures) {
            Column(Modifier.weight(1f).background(p.card, RoundedCornerShape(9.dp)).padding(vertical = 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(value, style = Type.stat, color = p.text, maxLines = 1)
                Text(name, style = Type.tiny, color = p.subtext, maxLines = 1)
            }
        }
    }
}

@Composable
internal fun Rule(title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Heading(title)
        Text(body, style = Type.body, color = LocalPalette.current.subtext)
    }
}
