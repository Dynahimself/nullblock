package dev.dyna.nullblock.ui.words

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.dyna.nullblock.data.AppSettings
import dev.dyna.nullblock.data.JuiceLevel
import dev.dyna.nullblock.data.LiveHudMode
import dev.dyna.nullblock.ui.*
import dev.dyna.nullblock.ui.components.*
import dev.dyna.nullblock.ui.crystal.StatusBadge
import dev.dyna.nullblock.ui.game.*
import dev.dyna.nullblock.ui.theme.LocalJuiceLevel
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type
import dev.dyna.nullblock.words.*
import kotlin.math.PI
import kotlin.math.sin

private val notches = Notches(WordAbility.HINT_FIRST.cost, WordAbility.HINT_LETTER.cost, WordAbility.SOLAR_SWEEP.cost)

@Composable
fun WordScreen(session: WordSession, settings: AppSettings, onGame: (ActiveGame) -> Unit, onSeedSheet: () -> Unit,
    onNewRun: () -> Unit, modifier: Modifier = Modifier) {
    val engine = session.engine ?: return
    val hud = session.hud
    val mode = engine.info.mode
    val over = session.report != null
    val beating = session.report?.newBest == true || hud.words > 0 && hud.score > session.priorBest
    val wide = LocalStage.current.wide
    GameFrame(modifier, head = {
        GameHeader(ActiveGame.WORDS, onGame, onSeedSheet, onNewRun)
        Segmented(WordMode.entries, mode, session::switchMode, Modifier.fillMaxWidth().padding(top = 5.dp), height = 34.dp,
            strong = true, fitted = true) { it.label }
        Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { RollingScore(hud.score, engine.info.runId) }
            if (mode == WordMode.ZEN) WaveBadge(hud, engine.info.runId, settings.juice)
            else StreakBadge(hud.streak, engine.info.runId, settings.juice)
        }
        BestLine(session.best, beating) {
            if (settings.liveHud == LiveHudMode.MINIMAL)
                LiveStrip("WPM ${decimal(hud.wordsPerMinute)} · ACC ${decimal(hud.accuracy, 0)}% · AVG ${pace(hud.avgFindMs, 1)}")
        }
        if (settings.liveHud == LiveHudMode.NERD) TelemetryStrip(engine.info.seedCode, onSeedSheet) {
            StripCell("FOUND", "${hud.words}")
            StripCell("MISS", "${hud.falseSwipes}", .85f)
            StripCell("STREAK", "${hud.streak}", 1.1f)
            StripCell("WPM", decimal(hud.wordsPerMinute))
            StripCell("AVG", pace(hud.avgFindMs), 1.15f)
        }
        if (mode == WordMode.BLITZ) {
            session.revision
            BlitzBar(session, mode.clockMs, engine.lastFind.timeBonusMs, hud.words, Modifier.padding(top = 2.dp), badge = "1.5×")
        }
        // Beside the board there is room for every word at once.
        if (wide) Bank(session, Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp).weight(1f, fill = false))
    }, foot = {
        when {
            over && session.resultsHidden -> FinishedBar({ session.resultsHidden = false }, session::playAgain)
            mode == WordMode.CIPHER -> SurgePanel(session, hud)
            mode == WordMode.ZEN -> ZenBar(engine.info.runId, "No clock, no penalty", hud.words > 0 && !over,
                session::forfeit)
            session.staleDaily != null -> StaleDailyBar(session.staleDaily?.short().orEmpty(), session::playAgain)
        }
        Spacer(Modifier.height(5.dp))
    }) { Table(session, onNewRun, bank = !wide) }
}

@Composable
private fun Bank(session: WordSession, modifier: Modifier) {
    if (session.engine?.info?.mode == WordMode.CIPHER) ClueBank(session, modifier) else WordBank(session, modifier)
}

/**
 * The slot over the board, the board and, if it is here, the [bank] under it. The board takes the full width
 * unless that would push the bank off a short screen.
 */
@Composable
private fun Table(session: WordSession, onCategory: () -> Unit, bank: Boolean) {
    val mode = session.engine?.info?.mode ?: return
    // Shared by the board and the slot over it, and read by neither outside drawing.
    val touch = remember(session) { WordTouch() }
    BoxWithConstraints {
        val rows = (mode.wordCount + COLUMNS - 1) / COLUMNS
        // Three clues and most of a fourth, which is what says there are more to scroll to.
        val under = if (!bank) 0.dp else GAP + if (mode == WordMode.CIPHER) CLUE * 3.6f + CLUE_PAD else ROW * rows + BANK_PAD * 2
        val fits = minOf(maxWidth, (maxHeight - SLOT - GAP * 2 - under).coerceAtLeast(240.dp))
        // A finished board stays the size it was played at. The bar that replaces the one below takes from the bank.
        val played = remember(session.engine, maxWidth, bank) { floatArrayOf(fits.value) }
        if (session.report == null) played[0] = fits.value
        val side = played[0].dp
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Slot(session, touch, onCategory, Modifier.fillMaxWidth().padding(vertical = GAP).height(SLOT))
            WordPlayfield(session, touch, Modifier.size(side))
            if (bank) {
                Spacer(Modifier.height(GAP))
                Bank(session, Modifier.fillMaxWidth().weight(1f, fill = false))
            }
        }
    }
}

private val SLOT = 30.dp
private val GAP = 5.dp
private val ROW = 24.dp
private val CLUE = 23.dp
private val CLUE_PAD = 2.dp
private val BANK_PAD = 7.dp
private const val COLUMNS = 3

// Badges

@Composable
private fun StreakBadge(streak: Int, run: String, juice: JuiceLevel) {
    val p = LocalPalette.current
    StatusBadge("Streak", if (streak == 0) "–" else "$streak", if (streak >= STREAK_TOP) p.warning else p.accent, streak > 1,
        "Streak $streak", run, maxOf(1, streak), juice) {
        // Full at the length where a streak adds no more to the multiplier.
        Canvas(Modifier.size(width = 52.dp, height = 6.dp)) {
            val gap = 2.dp.toPx()
            val w = (size.width - (STREAK_TOP - 1) * gap) / STREAK_TOP
            for (i in 0 until STREAK_TOP) drawRoundRect(if (i >= streak) p.raised else if (streak >= STREAK_TOP) p.warning else p.accent,
                Offset(i * (w + gap), 0f), Size(w, size.height), CornerRadius(1.5.dp.toPx()))
        }
    }
}

private val STREAK_TOP = (1..20).first { WordFairnessSpec.multiplierQuarters(it, Long.MAX_VALUE) == WordFairnessSpec.multiplierQuarters(20, Long.MAX_VALUE) }

/** Zen counts and never warns. */
@Composable
private fun WaveBadge(hud: WordHud, run: String, juice: JuiceLevel) {
    val p = LocalPalette.current
    StatusBadge("Wave ${hud.wave}", "${hud.words}", p.zen, false, "Wave ${hud.wave}, ${hud.words} words", run, hud.wave, juice) {
        Text(if (hud.words == 1) "word" else "words", style = Type.tiny, color = p.legible(p.zen), maxLines = 1)
    }
}

// Over the board

/**
 * One fixed line that serves twice. At rest it says how far the puzzle is and what it is about.
 * Under a swipe it spells the letters taken in. Only its layers change, so nothing moves.
 */
@Composable
private fun Slot(session: WordSession, touch: WordTouch, onCategory: () -> Unit, modifier: Modifier) {
    val p = LocalPalette.current
    val info = session.engine?.info ?: return
    val hud = session.hud
    val fx = session.fx
    Box(modifier, Alignment.Center) {
        Row(Modifier.fillMaxSize().graphicsLayer { alpha = if (touch.anchor >= 0) 0f else 1f - shown(fx.callout, fx.clockMs) },
            Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Row(Modifier.clearAndSetSemantics { contentDescription = "Found ${hud.found} of ${hud.target}" }) {
                Text(when (info.mode) {
                    WordMode.CIPHER -> "Found "
                    WordMode.BLITZ -> "Wave ${hud.wave} · "
                    else -> "Words found "
                }, style = Type.strong, color = p.subtext, maxLines = 1, softWrap = false)
                Text("${hud.found}", style = Type.strong, color = p.text, maxLines = 1)
                Text(" / ${hud.target}", style = Type.strong, color = p.subtext, maxLines = 1, softWrap = false)
            }
            // One mark per word, in the colours the board gives them.
            Canvas(Modifier.weight(1f).height(6.dp)) {
                val gap = 2.dp.toPx()
                val w = (size.width - (hud.target - 1) * gap) / hud.target
                for (i in 0 until hud.target) drawRoundRect(if (i < hud.found) p.blocks[i % WordEngine.PALETTE_SLOTS] else p.raised,
                    Offset(i * (w + gap), 0f), Size(w, size.height), CornerRadius(1.5.dp.toPx()))
            }
            CategoryPill(info.category, info.mode != WordMode.DAILY, onCategory)
        }
        fx.callout?.takeIf { it.row == WordFxController.SLOT }?.let { FindCallout(it, fx.slot, fx, touch) }
        LiveSelection(session, touch, Modifier.fillMaxSize())
    }
}

/** How much of a callout is there, 0 to 1. It pops in, and hands the slot back as it leaves. */
private fun shown(callout: Callout?, now: Float): Float {
    if (callout == null || callout.row != WordFxController.SLOT) return 0f
    val at = now - callout.atMs
    return (.4f + at / 70f).coerceIn(0f, 1f) * (1 - (at - callout.lifeMs + 160f) / 160f).coerceIn(0f, 1f)
}

/**
 * What the swipe was worth, in the very pill that has just spelled it and in the colour the word
 * now wears on the board. A new swipe takes the slot at once. [slot] is that colour, handed in
 * because two finds in a row may read the same and differ in nothing else.
 */
@Composable
private fun FindCallout(callout: Callout, slot: Int, fx: WordFxController, touch: WordTouch) {
    val p = LocalPalette.current
    val juice = LocalJuiceLevel.current
    val hue = p.blocks[slot]
    val ground = p.wash(hue, if (callout.big) .34f else .24f)
    val shape = RoundedCornerShape(50)
    Row(Modifier.fillMaxHeight().graphicsLayer {
        val at = fx.clockMs - callout.atMs
        val slam = juice == JuiceLevel.ARCADE && callout.tone != CalloutTone.ZEN
        val punch = if (callout.tone == CalloutTone.ZEN) 0f else if (callout.big) .16f else .07f
        // The slot is one line high, so here a slam is held to a third of what it is on the board.
        val scale = if (slam) 1 + (juice.arrival(at) - 1) * .36f else 1 + punch * (1 - at / 170f).coerceIn(0f, 1f)
        rotationZ = if (slam) juice.askew(at) * .45f else 0f
        alpha = if (touch.anchor >= 0) 0f else shown(callout, fx.clockMs)
        scaleX = scale
        scaleY = scale
    }.background(ground, shape).border(1.5.dp, hue, shape).padding(horizontal = 16.dp),
        Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
        Text(callout.title, style = Type.title, color = if (callout.tone == CalloutTone.GOLD) p.legible(p.warning, ground) else p.text, maxLines = 1, softWrap = false)
        if (callout.detail.isNotEmpty()) Text(callout.detail, style = Type.heading, color = if (callout.big) p.text else p.legible(hue, ground), maxLines = 1,
            softWrap = false)
    }
}

/** What this run is about. It opens the new run sheet, except in DAILY, where the calendar chose. */
@Composable
private fun CategoryPill(category: WordCategory, open: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(9.dp)
    val press = if (open) Modifier.clickable(role = Role.Button, onClickLabel = "Choose a category", onClick = onClick) else Modifier
    Row(Modifier.height(28.dp).clip(shape).background(p.card).border(1.dp, p.hairline, shape).then(press)
        .padding(start = 9.dp, end = if (open) 7.dp else 10.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).background(category.tint(p), RoundedCornerShape(50)))
        Text(category.name, style = Type.key, color = p.text, maxLines = 1, softWrap = false)
        if (open) Canvas(Modifier.size(9.dp)) {
            val line = 1.6.dp.toPx()
            drawLine(p.subtext, Offset(size.width * .15f, size.height * .35f), Offset(size.width / 2, size.height * .7f), line)
            drawLine(p.subtext, Offset(size.width / 2, size.height * .7f), Offset(size.width * .85f, size.height * .35f), line)
        }
    }
}

// Banks

@Composable
private fun Modifier.bank(): Modifier {
    val p = LocalPalette.current
    return background(p.card, RoundedCornerShape(13.dp)).border(1.dp, p.hairline, RoundedCornerShape(13.dp))
}

/** Crosses out a found word in the colour of its pill. */
private fun Modifier.struck(tint: Color): Modifier = drawWithContent {
    drawContent()
    val y = size.height * .52f
    drawLine(tint, Offset(-2.dp.toPx(), y), Offset(size.width + 2.dp.toPx(), y), 1.5.dp.toPx(), alpha = .75f)
}

/** The same line as it is drawn, from the first letter to the last. It waits for the pill on the board to shut. */
private fun Modifier.striking(tint: Color, drawn: Animatable<Float, *>): Modifier = drawWithContent {
    drawContent()
    val y = size.height * .52f
    val from = -2.dp.toPx()
    val far = drawn.value
    if (far > 0f) drawLine(tint, Offset(from, y), Offset(from + (size.width - 2 * from) * far, y), 1.5.dp.toPx() * (2 - far), alpha = .75f)
}

/** Every target by name. Taller phones give the rows more air. */
@Composable
private fun WordBank(session: WordSession, modifier: Modifier) {
    session.revision
    val engine = session.engine ?: return
    val words = engine.puzzle.words
    val rows = (words.size + COLUMNS - 1) / COLUMNS
    BoxWithConstraints(modifier) {
        val row = ((maxHeight - BANK_PAD * 2) / rows).coerceIn(ROW * .8f, ROW * 1.3f)
        Column(Modifier.bank().verticalScroll(rememberScrollState()).padding(horizontal = 11.dp, vertical = BANK_PAD)) {
            for (y in 0 until rows) Row(Modifier.fillMaxWidth().height(row)) {
                for (x in 0 until COLUMNS) {
                    val i = y * COLUMNS + x
                    if (i < words.size) BankWord(words[i].text, engine.slot(i), session.juice == JuiceLevel.ARCADE, Modifier.weight(1f).fillMaxHeight())
                    else Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun BankWord(word: String, slot: Int, lively: Boolean, modifier: Modifier) {
    val p = LocalPalette.current
    val found = slot >= 0
    // One that was found before it got here has its line already.
    val drawn = remember(word) { Animatable(if (found) 1f else 0f) }
    LaunchedEffect(drawn, found) {
        if (found && lively && drawn.value < 1f) drawn.animateTo(1f, tween(300, 190, FastOutSlowInEasing)) else drawn.snapTo(if (found) 1f else 0f)
    }
    Row(modifier.clearAndSetSemantics { contentDescription = if (found) "$word, found" else word },
        Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        Box(if (!lively) Modifier else Modifier.graphicsLayer {
            val pop = 1 + 1.1f * sin(drawn.value * PI.toFloat())
            scaleX = pop
            scaleY = pop
        }) { BankDot(slot) }
        Text(word, style = Type.key, color = if (found) p.faint else p.text, maxLines = 1, softWrap = false,
            modifier = if (!found) Modifier else if (lively) Modifier.striking(p.blocks[slot], drawn) else Modifier.struck(p.blocks[slot]))
    }
}

@Composable
private fun BankDot(slot: Int) {
    val p = LocalPalette.current
    Box(if (slot >= 0) Modifier.size(8.dp).background(p.blocks[slot], RoundedCornerShape(50))
        else Modifier.size(8.dp).border(1.5.dp, p.raised, RoundedCornerShape(50)))
}

/**
 * CIPHER hides the words behind their clues. What is still to find comes first, so the open clues
 * never have to be hunted for between the solved ones. A tap marks the clue the next hint is for.
 */
@Composable
private fun ClueBank(session: WordSession, modifier: Modifier) {
    session.revision
    val engine = session.engine ?: return
    val p = LocalPalette.current
    val scroll = rememberScrollState()
    Column(modifier.bank().clip(RoundedCornerShape(13.dp)).drawWithCache {
        val edge = 9.dp.toPx()
        val line = 1.dp.toPx()
        val fade = Brush.verticalGradient(listOf(p.card.copy(alpha = 0f), p.card), size.height - edge, size.height - line)
        onDrawWithContent {
            drawContent()
            // More below: what is cut off sinks into the card.
            if (scroll.value < scroll.maxValue) drawRect(fade, Offset(line, size.height - edge), Size(size.width - 2 * line, edge - line))
        }
    }.verticalScroll(scroll).padding(vertical = CLUE_PAD)) {
        val words = engine.puzzle.words
        for (i in words.indices) if (!engine.isFound(i)) OpenClue(words[i], engine.reveal(i), session.aim == i && !engine.isOver, i, session)
        for (i in words.indices) if (engine.isFound(i)) SolvedClue(words[i], engine.slot(i))
    }
}

@Composable
private fun OpenClue(word: PlacedWord, reveal: Int, aimed: Boolean, index: Int, session: WordSession) {
    val p = LocalPalette.current
    val ground = if (aimed) p.wash(p.accent, .2f) else p.card
    val tint = p.legible(when (reveal) {
        0 -> p.accent
        WordAbility.HINT_FIRST.level -> p.prism
        WordAbility.HINT_LETTER.level -> p.ember
        else -> p.nova
    }, ground)
    val length = word.text.length
    val known = when (reveal) {
        0 -> null
        WordAbility.HINT_FIRST.level -> word.text.take(1) + "_".repeat(length - 1)
        else -> word.text
    }
    Row(Modifier.fillMaxWidth().height(CLUE).background(if (aimed) ground else Color.Transparent)
        .clickable(role = Role.Button, onClickLabel = "Aim the next hint here") { session.aimAt(index) }
        .semantics(mergeDescendants = true) { selected = aimed }.padding(horizontal = 11.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text("$length", style = Type.mono, color = if (aimed || reveal > 0) tint else p.subtext, maxLines = 1,
            modifier = Modifier.widthIn(min = 15.dp))
        Text("·", style = Type.strong, color = p.faint)
        // One line, hinted or not, so a hint never pushes the next clue off the card.
        Text(word.clue, style = if (known == null) Type.body else Type.label, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        if (known != null) Text(known, style = knownStyle, color = tint, maxLines = 1, softWrap = false)
    }
}

/** What a hint has shown of a word. Narrow enough for the longest clue beside its word. */
internal val knownStyle = Type.monoTiny.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold)

@Composable
private fun SolvedClue(word: PlacedWord, slot: Int) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().height(CLUE).padding(horizontal = 11.dp)
        .clearAndSetSemantics { contentDescription = "${word.text}, found" }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Row(Modifier.background(p.wash(p.blocks[slot], .2f), RoundedCornerShape(50)).padding(horizontal = 9.dp, vertical = 3.dp)) {
            Text(word.text, style = Type.label, color = p.text, maxLines = 1, softWrap = false, modifier = Modifier.struck(p.blocks[slot]))
        }
        Text(word.clue, style = Type.label, color = p.faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// Cipher

/** The meter and its three prices. Each key wears the colour its hint leaves on the board. */
@Composable
private fun SurgePanel(session: WordSession, hud: WordHud) {
    val p = LocalPalette.current
    // What a key can still do depends on the engine, which is not observable by itself.
    session.revision
    Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Surge", style = Type.strong, color = p.text)
            Box(Modifier.weight(1f)) {
                SurgeGauge(hud.charge, notches, when {
                    hud.charge >= WordAbility.SOLAR_SWEEP.cost -> p.nova
                    hud.charge >= WordAbility.HINT_LETTER.cost -> p.ember
                    hud.charge >= WordAbility.HINT_FIRST.cost -> p.prism
                    else -> p.subtext
                })
            }
            Text("${hud.charge}", style = Type.stat, color = p.text, modifier = Modifier.widthIn(min = 30.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            AbilityKey(session, WordAbility.HINT_FIRST, session.affords(WordAbility.HINT_FIRST), "PING", Glyph.PING, p.prism, .95f)
            AbilityKey(session, WordAbility.HINT_LETTER, session.affords(WordAbility.HINT_LETTER), "WORD", Glyph.LETTER, p.ember, 1f)
            AbilityKey(session, WordAbility.SOLAR_SWEEP, session.affords(WordAbility.SOLAR_SWEEP), "SWEEP", Glyph.SWEEP, p.nova, 1.08f)
        }
    }
}

@Composable
private fun RowScope.AbilityKey(session: WordSession, ability: WordAbility, enabled: Boolean, name: String, icon: Glyph, tint: Color,
    weight: Float) = KeyButton(name, { session.useAbility(ability) }, Modifier.weight(weight), enabled = enabled, height = 44.dp,
        icon = icon, detail = "${ability.cost}", tint = tint)
