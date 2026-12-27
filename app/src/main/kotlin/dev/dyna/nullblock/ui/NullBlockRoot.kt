package dev.dyna.nullblock.ui

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.AppGraph
import dev.dyna.nullblock.NullBlockShell
import dev.dyna.nullblock.audio.Sfx
import dev.dyna.nullblock.data.AudioVolume
import dev.dyna.nullblock.data.JuiceLevel
import dev.dyna.nullblock.telemetry.CrystalStatsFilter
import dev.dyna.nullblock.telemetry.StatsFilter
import dev.dyna.nullblock.telemetry.WordStatsFilter
import dev.dyna.nullblock.ui.components.Glyph
import dev.dyna.nullblock.ui.components.GlyphIcon
import dev.dyna.nullblock.ui.components.Sheet
import dev.dyna.nullblock.ui.crystal.CrystalFairnessPage
import dev.dyna.nullblock.ui.crystal.CrystalNewRunSheet
import dev.dyna.nullblock.ui.crystal.CrystalOverCard
import dev.dyna.nullblock.ui.crystal.CrystalScreen
import dev.dyna.nullblock.ui.game.FairnessPage
import dev.dyna.nullblock.ui.game.GameOverCard
import dev.dyna.nullblock.ui.game.GameScreen
import dev.dyna.nullblock.ui.game.Kick
import dev.dyna.nullblock.ui.game.LocalRunId
import dev.dyna.nullblock.ui.game.NewRunSheet
import dev.dyna.nullblock.ui.game.RESULTS_DELAY_MS
import dev.dyna.nullblock.ui.game.Strike
import dev.dyna.nullblock.ui.settings.SettingsScreen
import dev.dyna.nullblock.ui.stats.CrystalLabState
import dev.dyna.nullblock.ui.stats.CrystalLabView
import dev.dyna.nullblock.ui.stats.CrystalTelemetryLab
import dev.dyna.nullblock.ui.stats.ExportFormat
import dev.dyna.nullblock.ui.stats.LabState
import dev.dyna.nullblock.ui.stats.LabView
import dev.dyna.nullblock.ui.stats.TelemetryLab
import dev.dyna.nullblock.ui.stats.WordLabState
import dev.dyna.nullblock.ui.stats.WordLabView
import dev.dyna.nullblock.ui.stats.WordTelemetryLab
import dev.dyna.nullblock.ui.theme.LocalJuiceLevel
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.NullBlockTheme
import dev.dyna.nullblock.ui.theme.Type
import dev.dyna.nullblock.ui.words.WordFairnessPage
import dev.dyna.nullblock.ui.words.WordNewRunSheet
import dev.dyna.nullblock.ui.words.WordOverCard
import dev.dyna.nullblock.ui.words.WordScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDate

enum class Tab(val glyph: Glyph) { PLAY(Glyph.PLAY), TELEMETRY(Glyph.TELEMETRY), SETTINGS(Glyph.SETTINGS) }
enum class OpenSheet { NONE, FAIRNESS, NEW_RUN }

@Composable
fun NullBlockRoot(graph: AppGraph, initialTab: Tab = Tab.PLAY, lab: LabState = remember { LabState() },
    crystalLab: CrystalLabState = remember { CrystalLabState() }, wordLab: WordLabState = remember { WordLabState() }) {
    val settings by graph.settings.settings.collectAsState()
    val session = graph.session
    val crystals = graph.crystalSession
    val words = graph.wordSession
    val game = graph.games.game
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    var sheet by rememberSaveable { mutableStateOf(OpenSheet.NONE) }
    // Settings can open the rules of any game without leaving the one being played.
    var rules by rememberSaveable { mutableStateOf(game) }
    val snackbar = remember { SnackbarHostState() }

    val shown = game.takeIf { tab == Tab.PLAY && sheet == OpenSheet.NONE }
    LaunchedEffect(graph, shown) { graph.show(shown) }
    Notices(session, snackbar)
    Notices(crystals, snackbar)
    Notices(words, snackbar)
    val tell = { text: String -> session.notice = text }
    val export = rememberExporter(graph, tell)
    val pick = { next: ActiveGame -> graph.games.game = next }
    val play = { next: ActiveGame ->
        graph.games.game = next
        sheet = OpenSheet.NONE
        tab = Tab.PLAY
    }
    val open = { next: OpenSheet ->
        rules = game
        sheet = next
    }

    val tap = remember(graph) { { graph.tap() } }

    NullBlockTheme(settings, tap) {
        val p = LocalPalette.current
        BackHandler(tab != Tab.PLAY) { tab = Tab.PLAY }
        StageBox(Modifier.fillMaxSize().background(p.base)) {
            val ready = when (game) {
                ActiveGame.BLOCK -> session.engine != null
                ActiveGame.CRYSTAL -> crystals.engine != null
                ActiveGame.WORDS -> words.engine != null
            }
            if (!ready && tab == Tab.PLAY) {
                NullBlockShell()
            } else {
                Shell({
                    TabBar(tab) {
                        if (it != tab) tap()
                        tab = it
                    }
                }, if (tab == Tab.PLAY) Dp.Unspecified else 780.dp) {
                    val page = Modifier.turned(tab, game)
                    val seeds = { open(OpenSheet.FAIRNESS) }
                    val fresh = { open(OpenSheet.NEW_RUN) }
                    when (tab) {
                        Tab.PLAY -> CompositionLocalProvider(LocalRunId provides when (game) {
                            ActiveGame.BLOCK -> session.engine?.info?.runId
                            ActiveGame.CRYSTAL -> crystals.engine?.info?.runId
                            ActiveGame.WORDS -> words.engine?.info?.runId
                        }) {
                            when (game) {
                                ActiveGame.BLOCK -> GameScreen(session, settings, pick, seeds, fresh, page)
                                ActiveGame.CRYSTAL -> CrystalScreen(crystals, settings, pick, seeds, fresh, page)
                                ActiveGame.WORDS -> WordScreen(words, settings, pick, seeds, fresh, page)
                            }
                        }
                        Tab.TELEMETRY -> when (game) {
                            ActiveGame.BLOCK -> TelemetryLab(lab, graph.telemetry, export.block, { run ->
                                session.replay(run)
                                play(ActiveGame.BLOCK)
                            }, tell, page, pick)
                            ActiveGame.CRYSTAL -> CrystalTelemetryLab(crystalLab, graph.crystalTelemetry, export.crystal, { run ->
                                crystals.replay(run)
                                play(ActiveGame.CRYSTAL)
                            }, tell, page, pick)
                            ActiveGame.WORDS -> WordTelemetryLab(wordLab, graph.wordTelemetry, export.words, { run ->
                                words.replay(run)
                                play(ActiveGame.WORDS)
                            }, tell, page, pick)
                        }
                        Tab.SETTINGS -> SettingsScreen(graph.settings, graph.feedback, game, { which, format ->
                            when (which) {
                                ActiveGame.BLOCK -> export.block(format, StatsFilter())
                                ActiveGame.CRYSTAL -> export.crystal(format, CrystalStatsFilter())
                                ActiveGame.WORDS -> export.words(format, WordStatsFilter())
                            }
                        }, seeds, {
                            lab.openRun = null
                            crystalLab.openRun = null
                            wordLab.openRun = null
                            graph.resetAll { ok -> if (ok) tell("All stats deleted") }
                        }, page)
                    }
                }
            }
            if (tab == Tab.PLAY) Results(graph, game) { run ->
                when (game) {
                    ActiveGame.BLOCK -> {
                        lab.view = LabView.RUNS
                        lab.openRun = run
                    }
                    ActiveGame.CRYSTAL -> {
                        crystalLab.view = CrystalLabView.RUNS
                        crystalLab.openRun = run
                    }
                    ActiveGame.WORDS -> {
                        wordLab.view = WordLabView.RUNS
                        wordLab.openRun = run
                    }
                }
                tab = Tab.TELEMETRY
            }
            val close = { sheet = OpenSheet.NONE }
            when (sheet) {
                OpenSheet.NONE -> Unit
                OpenSheet.FAIRNESS -> Sheet("Seed and fairness", close) {
                    if (tab == Tab.SETTINGS) GameSwitcher(rules, { rules = it }, Modifier.fillMaxWidth().padding(bottom = 14.dp), 40.dp)
                    val another = {
                        tap()
                        sheet = OpenSheet.NEW_RUN
                    }
                    when (rules) {
                        ActiveGame.BLOCK -> FairnessPage(session, another)
                        ActiveGame.CRYSTAL -> CrystalFairnessPage(crystals, another)
                        ActiveGame.WORDS -> WordFairnessPage(words, another)
                    }
                }
                OpenSheet.NEW_RUN -> {
                    val begin = {
                        tap()
                        play(rules)
                    }
                    when (rules) {
                        ActiveGame.BLOCK -> NewRunSheet(session, close, begin)
                        ActiveGame.CRYSTAL -> CrystalNewRunSheet(crystals, close, begin)
                        ActiveGame.WORDS -> WordNewRunSheet(words, close, begin)
                    }
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 64.dp)) {
                Snackbar(it, containerColor = p.notice, contentColor = p.onNotice, shape = RoundedCornerShape(12.dp))
            }
        }
    }
}

/**
 * What a tap on a control sounds like. Nothing on a CALM or muted phone, and nothing over a board that is
 * still ringing: whoever walks out on a cascade leaves in silence, and there the pop would be lost anyway.
 */
private fun AppGraph.tap() {
    val s = settings.settings.value
    if (s.juice == JuiceLevel.CALM || s.audio == AudioVolume.OFF) return
    if (session.fx.clockMs >= 0f || crystalSession.fx.clockMs >= 0f || wordSession.fx.clockMs >= 0f) return
    feedback.play(Sfx.UI_POP)
}

/** All sessions share one snackbar. A newer notice replaces the one on screen. */
@Composable
private fun Notices(source: LiveSession, snackbar: SnackbarHostState) {
    val scope = rememberCoroutineScope()
    val notice = source.notice
    LaunchedEffect(source, notice) {
        if (notice != null) {
            snackbar.currentSnackbarData?.dismiss()
            scope.launch { snackbar.showSnackbar(notice, duration = SnackbarDuration.Short) }
            source.notice = null
        }
    }
}

@Composable
private fun Results(graph: AppGraph, game: ActiveGame, onInspect: (String) -> Unit) = when (game) {
    ActiveGame.BLOCK -> {
        val session = graph.session
        val report = session.report ?: return
        val delay = resultsDelay(report, session.resultsHidden) {
            session.fx.encoreMs
        } ?: return
        GameOverCard(report, session::playAgain, { session.replay(report.info) }, { onInspect(report.info.runId) },
            { session.resultsHidden = true }, { session.notice = "Seed copied" }, delay)
    }
    ActiveGame.CRYSTAL -> {
        val session = graph.crystalSession
        val report = session.report ?: return
        // Coming back to a finished board, there is no chain left to wait for.
        val delay = resultsDelay(report, session.resultsHidden) { if (session.fx.settled) 0 else report.revealMs } ?: return
        CrystalOverCard(report, delay, session::playAgain, { session.replay(report.info) }, { onInspect(report.info.runId) },
            { session.resultsHidden = true }, { session.notice = "Seed copied" })
    }
    ActiveGame.WORDS -> {
        val session = graph.wordSession
        val report = session.report ?: return
        // A solved board glows first. Its length is zero again once that has been seen.
        val delay = resultsDelay(report, session.resultsHidden) { session.fx.durationMs.toInt() } ?: return
        WordOverCard(report, delay, session::playAgain, { session.replay(report.info) }, { onInspect(report.info.runId) },
            { session.resultsHidden = true }, { session.notice = "Seed copied" })
    }
}

/**
 * How long this opening of the results waits, or null while they are [hidden]. The first one lets the
 * board finish, [playingMs] of it. Once dismissed, they are only ever asked for, so they come at once.
 */
@Composable
private fun resultsDelay(report: Any, hidden: Boolean, playingMs: () -> Int): Int? {
    val asked = remember(report) { booleanArrayOf(false) }
    return if (hidden) {
        SideEffect { asked[0] = true }
        null
    } else {
        // Forgotten with every dismissal, so each opening is timed afresh.
        remember(report) { if (asked[0]) 0 else RESULTS_DELAY_MS + playingMs() }
    }
}

/** Along the bottom of a phone, down the left edge of a wide window. */
@Composable
private fun TabBar(selected: Tab, onSelect: (Tab) -> Unit) {
    val p = LocalPalette.current
    if (LocalStage.current.wide) Column(Modifier.width(64.dp).fillMaxHeight().background(p.card).selectableGroup(),
        Arrangement.spacedBy(6.dp, Alignment.CenterVertically)) {
        for (tab in Tab.entries) TabKey(tab, tab == selected, onSelect, Modifier.fillMaxWidth().height(72.dp))
    } else Row(Modifier.fillMaxWidth().background(p.card).navigationBarsPadding().height(56.dp).selectableGroup()) {
        for (tab in Tab.entries) TabKey(tab, tab == selected, onSelect, Modifier.weight(1f).fillMaxHeight())
    }
}

private val tabHop = Kick(.34f, .42f, 640f)

@Composable
private fun TabKey(tab: Tab, on: Boolean, onSelect: (Tab) -> Unit, modifier: Modifier) {
    val p = LocalPalette.current
    val lively = LocalJuiceLevel.current == JuiceLevel.ARCADE
    val hop = remember { Strike() }
    val was = remember { booleanArrayOf(on) }
    LaunchedEffect(on) {
        val chosen = on && !was[0]
        was[0] = on
        if (chosen && lively) hop.hit(tabHop)
    }
    Column(modifier.selectable(on, role = Role.Tab) { onSelect(tab) },
        Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Box(if (!lively) Modifier else Modifier.graphicsLayer {
            scaleX = 1 + hop.value
            scaleY = 1 + hop.value
            translationY = -hop.value * 12.dp.toPx()
        }) { GlyphIcon(tab.glyph, if (on) p.accent else p.subtext, side = 20.dp) }
        Text(tab.name, style = Type.tiny, color = if (on) p.text else p.subtext)
    }
}

/**
 * In ARCADE a page swings in from the side its tab lies on, and a game from the side of its name. It takes a finger all
 * the while, and nothing is composed for it. Everywhere else pages change at once.
 */
@Composable
private fun Modifier.turned(tab: Tab, game: ActiveGame): Modifier {
    val lively = LocalJuiceLevel.current == JuiceLevel.ARCADE
    val place = tab.ordinal * ActiveGame.entries.size + if (tab == Tab.PLAY) game.ordinal else 0
    val before = remember { intArrayOf(place, 0) }
    // Decided while composing, so that the new page is never seen in its place before it swings in.
    val turn = remember(place) {
        before[1] = place.compareTo(before[0])
        before[0] = place
        Animatable(if (lively && before[1] != 0) 0f else 1f)
    }
    LaunchedEffect(turn) { if (turn.value < 1f) turn.animateTo(1f, tween(300, easing = LinearOutSlowInEasing)) }
    if (!lively) return this
    return graphicsLayer {
        val left = 1 - turn.value
        translationX = before[1] * left * 72.dp.toPx()
        alpha = 1 - left * left
        scaleX = 1 - .05f * left
        scaleY = scaleX
    }
}

private class Exporter(val block: (ExportFormat, StatsFilter) -> Unit, val crystal: (ExportFormat, CrystalStatsFilter) -> Unit,
    val words: (ExportFormat, WordStatsFilter) -> Unit)

/** System file picker, then a stream straight from SQLite to the chosen document. */
@Composable
private fun rememberExporter(graph: AppGraph, report: (String) -> Unit): Exporter {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    // The picker is another app, and this process may die behind it. Then the right game still
    // exports, with every run in it.
    var source by rememberSaveable { mutableStateOf(ActiveGame.BLOCK) }
    var blockFilter by remember { mutableStateOf(StatsFilter()) }
    var crystalFilter by remember { mutableStateOf(CrystalStatsFilter()) }
    var wordFilter by remember { mutableStateOf(WordStatsFilter()) }
    suspend fun write(out: OutputStream, format: ExportFormat) {
        val json = format == ExportFormat.JSON
        when (source) {
            ActiveGame.BLOCK -> with(graph.telemetry.exporter) { if (json) json(out, blockFilter) else csv(out, blockFilter) }
            ActiveGame.CRYSTAL -> with(graph.crystalTelemetry.exporter) { if (json) json(out, crystalFilter) else csv(out, crystalFilter) }
            ActiveGame.WORDS -> with(graph.wordTelemetry.exporter) { if (json) json(out, wordFilter) else csv(out, wordFilter) }
        }
    }
    val launchers = ExportFormat.entries.map { format ->
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(format.mime)) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                val message = try {
                    withContext(Dispatchers.IO) {
                        val out = resolver.openOutputStream(uri, "wt") ?: throw IOException("No stream for $uri")
                        out.use { write(it, format) }
                    }
                    "${source.title} ${format.name} exported"
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    Log.e("NullBlock", "Export failed", ex)
                    "Export failed. Pick another folder and try again."
                }
                report(message)
            }
        }
    }
    fun launch(game: ActiveGame, format: ExportFormat) {
        source = game
        try {
            launchers[format.ordinal].launch(exportName(game, format, LocalDate.now()))
        } catch (ex: android.content.ActivityNotFoundException) {
            report("No file picker is installed on this device.")
        }
    }
    return Exporter({ format, filter ->
        blockFilter = filter
        launch(ActiveGame.BLOCK, format)
    }, { format, filter ->
        crystalFilter = filter
        launch(ActiveGame.CRYSTAL, format)
    }, { format, filter ->
        wordFilter = filter
        launch(ActiveGame.WORDS, format)
    })
}

internal fun exportName(game: ActiveGame, format: ExportFormat, date: LocalDate) =
    "nullblock-${game.name.lowercase()}-$date.${format.extension}"
