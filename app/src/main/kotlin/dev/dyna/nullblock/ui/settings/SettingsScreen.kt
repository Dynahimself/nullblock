package dev.dyna.nullblock.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.audio.GameFeedback
import dev.dyna.nullblock.audio.Haptic
import dev.dyna.nullblock.audio.Sfx
import dev.dyna.nullblock.crystal.CrystalMode
import dev.dyna.nullblock.data.*
import dev.dyna.nullblock.engine.BlockDealing
import dev.dyna.nullblock.engine.GameMode
import dev.dyna.nullblock.ui.ActiveGame
import dev.dyna.nullblock.ui.GameSwitcher
import dev.dyna.nullblock.ui.components.*
import dev.dyna.nullblock.ui.label
import dev.dyna.nullblock.ui.stats.ExportFormat
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.LocalTap
import dev.dyna.nullblock.ui.theme.Type
import dev.dyna.nullblock.ui.theme.palette
import dev.dyna.nullblock.words.WordMode
import kotlin.math.max

enum class SettingsTab(internal val framed: Boolean) { THEME(false), PIECES(false), FEEL(true), DATA(true) }

/**
 * The look on show stays at the top while every choice below applies, and where possible
 * demonstrates itself, on tap.
 */
@Composable
fun SettingsScreen(repository: SettingsRepository, feedback: GameFeedback, game: ActiveGame,
    onExport: (ActiveGame, ExportFormat) -> Unit, onFairness: () -> Unit, onReset: () -> Unit, modifier: Modifier = Modifier) {
    val s by repository.settings.collectAsState()
    var tab by rememberSaveable { mutableStateOf(SettingsTab.THEME) }
    var confirming by remember { mutableStateOf(false) }
    val tap = LocalTap.current
    // Cards are not segments, so they are given their voice here. Picking what is already picked says nothing.
    val pick = remember(repository, tap) {
        { change: (AppSettings) -> AppSettings ->
            with(repository.settings.value) { if (change(this) != this) tap() }
            repository.update(change)
        }
    }
    var exported by rememberSaveable(game) { mutableStateOf(game) }
    // Each tab keeps its own place.
    val scrolls = SettingsTab.entries.map { rememberScrollState() }
    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(horizontal = 14.dp).padding(top = 10.dp), Arrangement.spacedBy(8.dp)) {
            Showcase(s)
            Segmented(SettingsTab.entries, tab, { tab = it }, Modifier.fillMaxWidth(), strong = true) { it.name }
            Column(Modifier.weight(1f).clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)).verticalScroll(scrolls[tab.ordinal])
                .padding(top = 4.dp, bottom = 18.dp), Arrangement.spacedBy(if (tab.framed) 10.dp else 18.dp)) {
                when (tab) {
                    SettingsTab.THEME -> ThemeTab(s, pick)
                    SettingsTab.PIECES -> PiecesTab(s, repository, pick)
                    SettingsTab.FEEL -> FeelTab(s, repository, feedback, tap)
                    SettingsTab.DATA -> DataTab(exported, { exported = it }, onExport, {
                        tap()
                        onFairness()
                    }) { confirming = true }
                }
            }
        }
        if (confirming) ResetFlow({ confirming = false }) {
            confirming = false
            onReset()
        }
    }
}

@Composable
private fun ThemeTab(s: AppSettings, pick: ((AppSettings) -> AppSettings) -> Unit) {
    val (bright, dark) = remember { AppTheme.entries.partition { it.palette.isLight } }
    val card: @Composable (AppTheme, Modifier) -> Unit = { theme, shape ->
        ThemeCard(theme, theme.palette, s, theme == s.theme, { pick { it.copy(theme = theme) } }, shape)
    }
    Section("Cozy & Bright") { PickGrid(bright, 2, card = card) }
    Section("Dark & Arcade") { PickGrid(dark, 2, card = card) }
    Section("Board surface", "In all three games") {
        PickGrid(BoardSurface.entries, 3) { surface, shape ->
            SurfaceCard(surface, s, surface == s.boardSurface, { pick { it.copy(boardSurface = surface) } }, shape)
        }
    }
}

@Composable
private fun PiecesTab(s: AppSettings, repository: SettingsRepository, pick: ((AppSettings) -> AppSettings) -> Unit) {
    Section("Block texture") {
        PickGrid(BlockStyle.entries, 4) { style, shape ->
            BlockCard(style, style == s.blockStyle, { pick { it.copy(blockStyle = style) } }, shape)
        }
    }
    Section("Gem finish") {
        PickGrid(CrystalStyle.entries, 3) { style, shape ->
            FinishCard(style, s.gemShapes, style == s.crystalStyle, { pick { it.copy(crystalStyle = style) } }, shape)
        }
    }
    Section("Your six gems") {
        GemCustomizer(s.gemShapes, s.crystalStyle, { set -> repository.update { it.copy(gemShapes = set.shapes) } }) { slot, shape ->
            pick { it.withGemShape(slot, shape) }
        }
    }
    Section("Letter tiles") {
        PickGrid(WordTileStyle.entries, 2) { style, shape ->
            LetterCard(style, s, style == s.wordTiles, { pick { it.copy(wordTiles = style) } }, shape)
        }
    }
}

@Composable
private fun FeelTab(s: AppSettings, repository: SettingsRepository, feedback: GameFeedback, tap: () -> Unit) {
    Group("Animation") {
        // The new level answers for itself, so whatever is calm is calm from its very first tap. The showcase above plays it once.
        Choice("All games", MotionPreset.entries, MotionPreset.of(s), { next ->
            if (next != null && next != MotionPreset.of(s)) {
                repository.update(next::on)
                tap()
            }
        }, quiet = true) { it?.title.orEmpty() }
        Text(motionNote(s), style = Type.label, color = LocalPalette.current.subtext)
        Choice("Juice", JuiceLevel.entries, s.juice, { next ->
            repository.update { it.copy(juice = next) }
            if (next != s.juice) tap()
        }, quiet = true) { it.title }
        Choice("Block FX", FxIntensity.entries, s.fxIntensity, { next -> repository.update { it.copy(fxIntensity = next) } }) { it.title }
        Choice("Crystal FX", CrystalFxDensity.entries, s.crystalFx, { next ->
            repository.update { it.copy(crystalFx = next) }
            // A denser setting answers with a deeper chain.
            if (next != CrystalFxDensity.OFF) {
                feedback.play(Sfx.cascade(next.ordinal * 2))
                feedback.play(Haptic.CLEAR)
            }
        }, quiet = true) { it.title }
        Choice("Word FX", WordFxDensity.entries, s.wordFx, { next ->
            repository.update { it.copy(wordFx = next) }
            // And a denser one here with a higher string.
            if (next != WordFxDensity.OFF) {
                feedback.play(Sfx.wordFind(next.ordinal * 2))
                feedback.play(Haptic.CLEAR)
            }
        }, quiet = true) { it.title }
        Choice("Swap hint", SwapHint.entries, s.swapHint, { next -> repository.update { it.copy(swapHint = next) } }) { it.label }
    }
    Group("Block pieces") {
        Choice("Dealing", BlockDealing.entries, s.dealing, { next -> repository.update { it.copy(dealing = next) } }) { it.label }
        Text(when (s.dealing) {
            BlockDealing.WEIGHTED -> "Shapes with room on your board come up more, and every tray can be finished."
            BlockDealing.RANDOM -> "The original shuffled bag. It never looks at your board, so some trays are impossible."
        } + " Applies from your next run. The Daily is always Random, so everyone gets the same pieces.",
            style = Type.label, color = LocalPalette.current.subtext)
    }
    Group("Sound and touch") {
        Choice("Sound pack", SoundPack.entries, s.soundPack, { next ->
            repository.update { it.copy(soundPack = next) }
            feedback.preview(Sfx.CLEAR_3)
        }, quiet = true) { it.title }
        Choice("Sound", AudioVolume.entries, s.audio, { next ->
            repository.update { it.copy(audio = next) }
            feedback.preview(Sfx.CLEAR_3)
        }, quiet = true) { if (it == AudioVolume.MEDIUM) "Med" else it.title }
        Choice("Haptics", HapticLevel.entries, s.haptics, { next ->
            repository.update { it.copy(haptics = next) }
            feedback.play(Haptic.CLEAR)
        }, quiet = true) { it.title }
    }
    Group("Hands and HUD") {
        Choice("Thumb lift", ThumbLift.entries, s.thumbLift, { next -> repository.update { it.copy(thumbLift = next) } }) {
            if (it == ThumbLift.MEDIUM) "Med" else it.title
        }
        Choice("Drop preview", GhostPreview.entries, s.ghostPreview, { next -> repository.update { it.copy(ghostPreview = next) } }) { it.title }
        Choice("Tray", TrayLayout.entries, s.trayLayout, { next -> repository.update { it.copy(trayLayout = next) } }) { it.title }
        Choice("Live stats", LiveHudMode.entries, s.liveHud, { next -> repository.update { it.copy(liveHud = next) } }) { it.title }
    }
}

@Composable
private fun DataTab(exported: ActiveGame, onGame: (ActiveGame) -> Unit, onExport: (ActiveGame, ExportFormat) -> Unit,
    onFairness: () -> Unit, onReset: () -> Unit) {
    val p = LocalPalette.current
    Group("Export runs") {
        GameSwitcher(exported, onGame, Modifier.fillMaxWidth(), 40.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            KeyButton("EXPORT JSON", { onExport(exported, ExportFormat.JSON) }, Modifier.weight(1f), icon = Glyph.EXPORT)
            KeyButton("EXPORT CSV", { onExport(exported, ExportFormat.CSV) }, Modifier.weight(1f), icon = Glyph.EXPORT)
        }
        Text("NullBlock works offline. Your runs stay on this phone unless you export them.", style = Type.label, color = p.subtext)
    }
    Group("How the games work") {
        Text("Where pieces, gems and words come from, and what every move is worth.", style = Type.body, color = p.subtext)
        KeyButton("FAIRNESS AND SCORING", onFairness, Modifier.fillMaxWidth(), icon = Glyph.SEED)
    }
    Group("Start over") {
        Text("Deletes every run and saved board in all three games. It asks twice, and settings stay.", style = Type.body, color = p.subtext)
        KeyButton("RESET ALL STATS", onReset, Modifier.fillMaxWidth(), KeyTone.DANGER)
    }
}

/** Two separate questions. The second button is only reachable after reading the first. */
@Composable
internal fun ResetFlow(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    var sure by remember { mutableStateOf(false) }
    if (!sure) {
        val modes = GameMode.entries.size + CrystalMode.entries.size + WordMode.entries.size
        DecisionDialog("Reset all stats?", "This deletes every run, every recorded move, swap and find, and every saved board across " +
            "Block, Crystal and Words, in all $modes modes. Settings stay as they are. Export first if you want a copy.",
            "CONTINUE", { sure = true }, onDismiss, KeyTone.PRIMARY)
    } else {
        DecisionDialog("Delete everything now?", "There is no undo.", "DELETE ALL", onConfirm, onDismiss)
    }
}

/** A heading over a grid of pictures. The cards are frame enough. */
@Composable
private fun Section(title: String, note: String? = null, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Heading(title, Modifier.padding(horizontal = 2.dp), note)
        content()
    }
}

@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Panel(padding = 14.dp) {
        Text(title, style = Type.heading, color = p.text, modifier = Modifier.padding(bottom = 10.dp).semantics { heading() })
        Column(verticalArrangement = Arrangement.spacedBy(9.dp), content = content)
    }
}

/** The width a name and four words need beside each other, against the size of the words. A length in sp would not grow with them. */
private const val ROOMY = 22

/** A name with its choices beside it, or below it where large text or a small phone leaves the words no room. */
@Composable
private fun <T> Choice(name: String, options: List<T>, selected: T, onSelect: (T) -> Unit, quiet: Boolean = false, label: (T) -> String) {
    val p = LocalPalette.current
    Layout({
        Text(name, style = Type.body, color = p.subtext)
        Segmented(options, selected, onSelect, style = Type.strong, quiet = quiet, label = label)
    }) { (title, picker), constraints ->
        val width = constraints.maxWidth
        val beside = width >= ROOMY * Type.strong.fontSize.toPx()
        val indent = if (beside) 92.dp.roundToPx() else 0
        val words = title.measure(Constraints(maxWidth = if (beside) indent else width))
        val keys = picker.measure(Constraints.fixedWidth(width - indent))
        val top = if (beside) 0 else words.height + 4.dp.roundToPx()
        val height = max(words.height, top + keys.height)
        layout(width, height) {
            words.placeRelative(0, if (beside) Alignment.CenterVertically.align(words.height, height) else 0)
            keys.placeRelative(indent, if (beside) Alignment.CenterVertically.align(keys.height, height) else top)
        }
    }
}
