package dev.dyna.nullblock.ui.stats

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.data.CrystalTelemetryRepository
import dev.dyna.nullblock.data.TelemetryRepository
import dev.dyna.nullblock.telemetry.*
import dev.dyna.nullblock.ui.ActiveGame
import dev.dyna.nullblock.ui.GameSwitcher
import dev.dyna.nullblock.ui.components.*
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type

enum class LabView { OVERVIEW, BOARD, CADENCE, PIECES, RUNS }
enum class CrystalLabView { OVERVIEW, BOARD, CADENCE, GEMS, RUNS }
enum class ExportFormat(val mime: String, val extension: String) { JSON("application/json", "json"), CSV("text/csv", "csv") }

private val ModeFilter.label get() = if (this == ModeFilter.PURE_DAILY) "DAILY" else name
private val TimeWindow.label get() = when (this) {
    TimeWindow.TODAY -> "TODAY"
    TimeWindow.DAYS_7 -> "7D"
    TimeWindow.DAYS_30 -> "30D"
    TimeWindow.ALL_TIME -> "ALL"
}

/** Survives tab switches, so returning to the lab returns to the same question. */
@Stable
class LabState(view: LabView = LabView.OVERVIEW, mode: ModeFilter = ModeFilter.ALL,
    window: TimeWindow = TimeWindow.ALL_TIME) {
    var view by mutableStateOf(view)
    var mode by mutableStateOf(mode)
    var window by mutableStateOf(window)
    var openRun by mutableStateOf<String?>(null)
}

@Stable
class CrystalLabState(view: CrystalLabView = CrystalLabView.OVERVIEW, mode: CrystalModeFilter = CrystalModeFilter.ALL,
    window: TimeWindow = TimeWindow.ALL_TIME) {
    var view by mutableStateOf(view)
    var mode by mutableStateOf(mode)
    var window by mutableStateOf(window)
    var openRun by mutableStateOf<String?>(null)
}

@Composable
fun TelemetryLab(state: LabState, telemetry: TelemetryRepository, onExport: (ExportFormat, StatsFilter) -> Unit,
    onReplay: (RunSummaryItem) -> Unit, onNotice: (String) -> Unit, modifier: Modifier = Modifier,
    onGame: (ActiveGame) -> Unit = {}) {
    val version by telemetry.dataVersion.collectAsState()
    val filter = remember(state.mode, state.window) { StatsFilter(state.mode, state.window) }
    val queries = key(telemetry, filter, version) {
        val scope = rememberCoroutineScope()
        remember { LabQueries(telemetry, filter, scope) }
    }
    val open = state.openRun
    if (open != null) return RunPostMortemScreen(open, telemetry, { state.openRun = null }, onReplay, onNotice, modifier)
    Column(modifier.fillMaxSize().padding(top = 6.dp)) {
        Column(Modifier.padding(horizontal = 14.dp), Arrangement.spacedBy(6.dp)) {
            LabTop(ActiveGame.BLOCK, onGame) { onExport(it, filter) }
            Choices(ModeFilter.entries, state.mode, { state.mode = it }) { it.label }
            Choices(TimeWindow.entries, state.window, { state.window = it }) { it.label }
            Tabs(LabView.entries, state.view) { state.view = it }
        }
        when (state.view) {
            LabView.OVERVIEW -> OverviewView(queries)
            LabView.BOARD -> BoardView(queries)
            LabView.CADENCE -> CadenceView(queries)
            LabView.PIECES -> PiecesView(queries)
            LabView.RUNS -> RunsView(queries) { state.openRun = it }
        }
    }
}

@Composable
fun CrystalTelemetryLab(state: CrystalLabState, telemetry: CrystalTelemetryRepository,
    onExport: (ExportFormat, CrystalStatsFilter) -> Unit, onReplay: (CrystalRunSummary) -> Unit, onNotice: (String) -> Unit,
    modifier: Modifier = Modifier, onGame: (ActiveGame) -> Unit = {}) {
    val version by telemetry.dataVersion.collectAsState()
    val filter = remember(state.mode, state.window) { CrystalStatsFilter(state.mode, state.window) }
    val queries = key(telemetry, filter, version) {
        val scope = rememberCoroutineScope()
        remember { CrystalLabQueries(telemetry, filter, scope) }
    }
    val open = state.openRun
    if (open != null) return CrystalPostMortemScreen(open, telemetry, { state.openRun = null }, onReplay, onNotice, modifier)
    Column(modifier.fillMaxSize().padding(top = 6.dp)) {
        Column(Modifier.padding(horizontal = 14.dp), Arrangement.spacedBy(6.dp)) {
            LabTop(ActiveGame.CRYSTAL, onGame) { onExport(it, filter) }
            Choices(CrystalModeFilter.entries, state.mode, { state.mode = it }) { it.name }
            Choices(TimeWindow.entries, state.window, { state.window = it }) { it.label }
            Tabs(CrystalLabView.entries, state.view) { state.view = it }
        }
        when (state.view) {
            CrystalLabView.OVERVIEW -> CrystalOverviewView(queries)
            CrystalLabView.BOARD -> CrystalBoardView(queries)
            CrystalLabView.CADENCE -> CrystalCadenceView(queries)
            CrystalLabView.GEMS -> CrystalGemsView(queries)
            CrystalLabView.RUNS -> CrystalRunsView(queries) { state.openRun = it }
        }
    }
}

/** Which game, and its data to go. The tab bar already says that this is Telemetry. */
@Composable
private fun LabTop(game: ActiveGame, onGame: (ActiveGame) -> Unit, onExport: (ExportFormat) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        GameSwitcher(game, onGame, Modifier.weight(1f), height = 38.dp)
        for (format in ExportFormat.entries) KeyButton(format.name, { onExport(format) },
            Modifier.semantics { contentDescription = "Export ${format.name}" }, height = 40.dp, icon = Glyph.EXPORT)
    }
}

@Composable
private fun <T> Choices(options: List<T>, selected: T, onSelect: (T) -> Unit, label: (T) -> String) =
    Segmented(options, selected, onSelect, Modifier.fillMaxWidth(), height = 32.dp, style = Type.label, fitted = true, label = label)

@Composable
private fun <T : Enum<T>> Tabs(options: List<T>, selected: T, onSelect: (T) -> Unit) =
    Segmented(options, selected, onSelect, Modifier.fillMaxWidth(), height = 36.dp, strong = true, style = Type.label,
        fitted = true) { it.name }

@Composable
internal fun LabScroll(stale: Boolean, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).alpha(if (stale) .55f else 1f)
        .padding(horizontal = 14.dp).padding(top = 8.dp, bottom = 14.dp), Arrangement.spacedBy(8.dp), content = content)
}

/** True when a wider filter could still show something. */
internal val StatsFilter.narrow get() = mode != ModeFilter.ALL || window != TimeWindow.ALL_TIME
internal val CrystalStatsFilter.narrow get() = mode != CrystalModeFilter.ALL || window != TimeWindow.ALL_TIME

/** Nothing to plot yet, or nothing under this filter. Says which, and what to do. */
@Composable
internal fun EmptyLab(narrow: Boolean, failed: Boolean = false) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize().padding(36.dp), Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        Alignment.CenterHorizontally) {
        GlyphIcon(Glyph.PLAY, p.raised, side = 64.dp)
        Text(if (failed) "Stats could not be read" else "No finished runs here", style = Type.heading, color = p.text,
            modifier = Modifier.padding(top = 10.dp))
        Text(
            when {
                failed -> "Close and reopen the app, then try again. Your saved runs were not changed."
                narrow ->
                    "Widen the mode or time filter, or finish a run that matches it."
                else -> "Finish a run and every move you made will be charted here."
            }, style = Type.body, color = p.subtext, textAlign = TextAlign.Center)
    }
}
