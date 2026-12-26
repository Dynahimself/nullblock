package dev.dyna.nullblock.ui

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.AppGraph
import dev.dyna.nullblock.NullBlockShell
import dev.dyna.nullblock.telemetry.CrystalStatsFilter
import dev.dyna.nullblock.telemetry.StatsFilter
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
import dev.dyna.nullblock.ui.game.NewRunSheet
import dev.dyna.nullblock.ui.game.RESULTS_DELAY_MS
import dev.dyna.nullblock.ui.settings.SettingsScreen
import dev.dyna.nullblock.ui.stats.CrystalLabState
import dev.dyna.nullblock.ui.stats.CrystalLabView
import dev.dyna.nullblock.ui.stats.CrystalTelemetryLab
import dev.dyna.nullblock.ui.stats.ExportFormat
import dev.dyna.nullblock.ui.stats.LabState
import dev.dyna.nullblock.ui.stats.LabView
import dev.dyna.nullblock.ui.stats.TelemetryLab
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.NullBlockTheme
import dev.dyna.nullblock.ui.theme.Type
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
    crystalLab: CrystalLabState = remember { CrystalLabState() }) {
    val settings by graph.settings.settings.collectAsState()
    val session = graph.session
    val crystals = graph.crystalSession
    val game = graph.games.game
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    var sheet by rememberSaveable { mutableStateOf(OpenSheet.NONE) }
    // Settings can open the rules of either game without leaving the one being played.
    var rules by rememberSaveable { mutableStateOf(game) }
    val snackbar = remember { SnackbarHostState() }

    val shown = game.takeIf { tab == Tab.PLAY && sheet == OpenSheet.NONE }
    LaunchedEffect(graph, shown) { graph.show(shown) }
    Notices(session, snackbar)
    Notices(crystals, snackbar)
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

    NullBlockTheme(settings) {
        val p = LocalPalette.current
        BackHandler(tab != Tab.PLAY) { tab = Tab.PLAY }
        Box(Modifier.fillMaxSize().background(p.base)) {
            val ready = if (game == ActiveGame.BLOCK) session.engine != null else crystals.engine != null
            if (!ready && tab == Tab.PLAY) {
                NullBlockShell()
            } else {
                Column(Modifier.fillMaxSize().statusBarsPadding()) {
                    val page = Modifier.weight(1f)
                    when (tab) {
                        Tab.PLAY -> if (game == ActiveGame.BLOCK) {
                            GameScreen(session, settings, pick, { open(OpenSheet.FAIRNESS) }, { open(OpenSheet.NEW_RUN) }, page)
                        } else {
                            CrystalScreen(crystals, settings, pick, { open(OpenSheet.FAIRNESS) }, { open(OpenSheet.NEW_RUN) }, page)
                        }
                        Tab.TELEMETRY -> if (game == ActiveGame.BLOCK) {
                            TelemetryLab(lab, graph.telemetry, export.block, { run ->
                                session.replay(run)
                                play(ActiveGame.BLOCK)
                            }, tell, page, pick)
                        } else {
                            CrystalTelemetryLab(crystalLab, graph.crystalTelemetry, export.crystal, { run ->
                                crystals.replay(run)
                                play(ActiveGame.CRYSTAL)
                            }, tell, page, pick)
                        }
                        Tab.SETTINGS -> SettingsScreen(graph.settings, graph.feedback, game, { which, format ->
                            if (which == ActiveGame.BLOCK) export.block(format, StatsFilter())
                            else export.crystal(format, CrystalStatsFilter())
                        }, { open(OpenSheet.FAIRNESS) }, {
                            lab.openRun = null
                            crystalLab.openRun = null
                            graph.resetAll { ok -> if (ok) tell("All stats deleted") }
                        }, page)
                    }
                    TabBar(tab) { tab = it }
                }
            }
            if (tab == Tab.PLAY) Results(graph, game) { run ->
                if (game == ActiveGame.BLOCK) {
                    lab.view = LabView.RUNS
                    lab.openRun = run
                } else {
                    crystalLab.view = CrystalLabView.RUNS
                    crystalLab.openRun = run
                }
                tab = Tab.TELEMETRY
            }
            val close = { sheet = OpenSheet.NONE }
            when (sheet) {
                OpenSheet.NONE -> Unit
                OpenSheet.FAIRNESS -> Sheet("Seed and fairness", close) {
                    if (tab == Tab.SETTINGS) GameSwitcher(rules, { rules = it }, Modifier.fillMaxWidth().padding(bottom = 14.dp), 40.dp)
                    val another = { sheet = OpenSheet.NEW_RUN }
                    if (rules == ActiveGame.BLOCK) FairnessPage(session, another) else CrystalFairnessPage(crystals, another)
                }
                OpenSheet.NEW_RUN -> if (rules == ActiveGame.BLOCK) NewRunSheet(session, close) { play(ActiveGame.BLOCK) }
                    else CrystalNewRunSheet(crystals, close) { play(ActiveGame.CRYSTAL) }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 64.dp)) {
                Snackbar(it, containerColor = p.raised, contentColor = p.text, shape = RoundedCornerShape(12.dp))
            }
        }
    }
}

/** Both sessions share one snackbar. A newer notice replaces the one on screen. */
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
private fun Results(graph: AppGraph, game: ActiveGame, onInspect: (String) -> Unit) {
    if (game == ActiveGame.BLOCK) {
        val session = graph.session
        val report = session.report ?: return
        val delay = resultsDelay(report, session.resultsHidden) { 0 } ?: return
        GameOverCard(report, session::playAgain, { session.replay(report.info) }, { onInspect(report.info.runId) },
            { session.resultsHidden = true }, { session.notice = "Seed copied" }, delay)
    } else {
        val session = graph.crystalSession
        val report = session.report ?: return
        // Coming back to a finished board, there is no chain left to wait for.
        val delay = resultsDelay(report, session.resultsHidden) { if (session.fx.settled) 0 else report.revealMs } ?: return
        CrystalOverCard(report, delay, session::playAgain, { session.replay(report.info) }, { onInspect(report.info.runId) },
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

@Composable
private fun TabBar(selected: Tab, onSelect: (Tab) -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().background(p.card).navigationBarsPadding().height(56.dp).selectableGroup()) {
        for (tab in Tab.entries) {
            val on = tab == selected
            Column(Modifier.weight(1f).fillMaxHeight().selectable(on, role = Role.Tab) { onSelect(tab) },
                Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                GlyphIcon(tab.glyph, if (on) p.accent else p.subtext, side = 20.dp)
                Text(tab.name, style = Type.tiny, color = if (on) p.text else p.subtext)
            }
        }
    }
}

private class Exporter(val block: (ExportFormat, StatsFilter) -> Unit, val crystal: (ExportFormat, CrystalStatsFilter) -> Unit)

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
    suspend fun write(out: OutputStream, format: ExportFormat) {
        val json = format == ExportFormat.JSON
        if (source == ActiveGame.BLOCK) with(graph.telemetry.exporter) { if (json) json(out, blockFilter) else csv(out, blockFilter) }
        else with(graph.crystalTelemetry.exporter) { if (json) json(out, crystalFilter) else csv(out, crystalFilter) }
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
    })
}

internal fun exportName(game: ActiveGame, format: ExportFormat, date: LocalDate) =
    "nullblock-${game.name.lowercase()}-$date.${format.extension}"
