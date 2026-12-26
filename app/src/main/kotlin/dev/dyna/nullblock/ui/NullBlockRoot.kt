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
import dev.dyna.nullblock.telemetry.StatsFilter
import dev.dyna.nullblock.ui.components.Glyph
import dev.dyna.nullblock.ui.components.GlyphIcon
import dev.dyna.nullblock.ui.game.FairnessSheet
import dev.dyna.nullblock.ui.game.GameOverCard
import dev.dyna.nullblock.ui.game.GameScreen
import dev.dyna.nullblock.ui.game.NewRunSheet
import dev.dyna.nullblock.ui.settings.SettingsScreen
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
import java.time.LocalDate

enum class Tab(val glyph: Glyph) { PLAY(Glyph.PLAY), TELEMETRY(Glyph.TELEMETRY), SETTINGS(Glyph.SETTINGS) }
enum class OpenSheet { NONE, FAIRNESS, NEW_RUN }

@Composable
fun NullBlockRoot(graph: AppGraph, initialTab: Tab = Tab.PLAY, lab: LabState = remember { LabState() }) {
    val settings by graph.settings.settings.collectAsState()
    val session = graph.session
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    var sheet by rememberSaveable { mutableStateOf(OpenSheet.NONE) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val boardShown = tab == Tab.PLAY && sheet == OpenSheet.NONE
    LaunchedEffect(session, boardShown) { session.setVisible(boardShown) }
    val notice = session.notice
    LaunchedEffect(notice) {
        if (notice != null) {
            snackbar.currentSnackbarData?.dismiss()
            scope.launch { snackbar.showSnackbar(notice, duration = SnackbarDuration.Short) }
            session.notice = null
        }
    }
    val export = rememberExporter(graph) { session.notice = it }

    NullBlockTheme(settings) {
        val p = LocalPalette.current
        BackHandler(tab != Tab.PLAY) { tab = Tab.PLAY }
        Box(Modifier.fillMaxSize().background(p.base)) {
            if (session.engine == null && tab == Tab.PLAY) {
                NullBlockShell()
            } else {
                Column(Modifier.fillMaxSize().statusBarsPadding()) {
                    val page = Modifier.weight(1f)
                    when (tab) {
                        Tab.PLAY -> GameScreen(session, settings, { sheet = OpenSheet.FAIRNESS }, { sheet = OpenSheet.NEW_RUN }, page)
                        Tab.TELEMETRY -> TelemetryLab(lab, graph.telemetry, export, { run ->
                            session.replay(run)
                            tab = Tab.PLAY
                        }, { session.notice = it }, page)
                        Tab.SETTINGS -> SettingsScreen(graph.settings, graph.feedback, { export(it, StatsFilter()) },
                            { sheet = OpenSheet.FAIRNESS }, {
                                lab.openRun = null
                                session.resetAll { ok -> if (ok) session.notice = "All stats deleted" }
                            }, page)
                    }
                    TabBar(tab) { tab = it }
                }
            }
            val report = session.report
            if (tab == Tab.PLAY && report != null && !session.resultsHidden) {
                GameOverCard(report, session::playAgain, { session.replay(report.info) }, {
                    lab.view = LabView.RUNS
                    lab.openRun = report.info.runId
                    tab = Tab.TELEMETRY
                }, { session.resultsHidden = true }, { session.notice = "Seed copied" })
            }
            when (sheet) {
                OpenSheet.NONE -> Unit
                OpenSheet.FAIRNESS -> FairnessSheet(session, { sheet = OpenSheet.NEW_RUN }, { sheet = OpenSheet.NONE })
                OpenSheet.NEW_RUN -> NewRunSheet(session) {
                    sheet = OpenSheet.NONE
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 64.dp)) {
                Snackbar(it, containerColor = p.raised, contentColor = p.text, shape = RoundedCornerShape(12.dp))
            }
        }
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

/** System file picker, then a stream straight from SQLite to the chosen document. */
@Composable
private fun rememberExporter(graph: AppGraph, report: (String) -> Unit): (ExportFormat, StatsFilter) -> Unit {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf(StatsFilter()) }
    val launchers = ExportFormat.entries.map { format ->
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(format.mime)) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                val message = try {
                    withContext(Dispatchers.IO) {
                        val out = resolver.openOutputStream(uri, "wt") ?: throw IOException("No stream for $uri")
                        out.use { if (format == ExportFormat.JSON) graph.telemetry.exporter.json(it, pending) else graph.telemetry.exporter.csv(it, pending) }
                    }
                    "${format.name} exported"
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
    return { format, filter ->
        pending = filter
        try {
            launchers[format.ordinal].launch("nullblock-${LocalDate.now()}.${format.extension}")
        } catch (ex: android.content.ActivityNotFoundException) {
            report("No file picker is installed on this device.")
        }
    }
}
