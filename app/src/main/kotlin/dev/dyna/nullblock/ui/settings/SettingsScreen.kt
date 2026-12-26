package dev.dyna.nullblock.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.audio.GameFeedback
import dev.dyna.nullblock.audio.Haptic
import dev.dyna.nullblock.audio.Sfx
import dev.dyna.nullblock.crystal.CrystalColor
import dev.dyna.nullblock.crystal.CrystalMode
import dev.dyna.nullblock.data.*
import dev.dyna.nullblock.engine.GameMode
import dev.dyna.nullblock.ui.ActiveGame
import dev.dyna.nullblock.ui.GameSwitcher
import dev.dyna.nullblock.ui.components.*
import dev.dyna.nullblock.ui.crystal.CrystalArt
import dev.dyna.nullblock.ui.game.BlockArt
import dev.dyna.nullblock.ui.stats.ExportFormat
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Palette
import dev.dyna.nullblock.ui.theme.Type
import dev.dyna.nullblock.ui.theme.palette
import dev.dyna.nullblock.ui.words.WordArt
import dev.dyna.nullblock.words.WordDirection
import dev.dyna.nullblock.words.WordMode

/** Every setting is a visible set of choices that applies, and where possible demonstrates itself, on tap. */
@Composable
fun SettingsScreen(repository: SettingsRepository, feedback: GameFeedback, game: ActiveGame,
    onExport: (ActiveGame, ExportFormat) -> Unit, onFairness: () -> Unit, onReset: () -> Unit, modifier: Modifier = Modifier) {
    val s by repository.settings.collectAsState()
    val p = LocalPalette.current
    var confirming by remember { mutableStateOf(false) }
    var exported by rememberSaveable(game) { mutableStateOf(game) }
    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(top = 14.dp, bottom = 16.dp),
            Arrangement.spacedBy(10.dp)) {
            Text("Settings", style = Type.title, color = p.text, modifier = Modifier.padding(bottom = 2.dp).semantics { heading() })
            Group("Appearance") {
                PreviewPicker("Theme", AppTheme.entries, s.theme, { next -> repository.update { it.copy(theme = next) } }, { it.palette },
                    { s.blockStyle }, sampler = true) {
                    when (it) {
                        AppTheme.CATPPUCCIN_MOCHA -> "Mocha"
                        AppTheme.AMOLED_BLACK -> "AMOLED"
                        AppTheme.NORD_SLATE -> "Nord"
                        AppTheme.HIGH_CONTRAST -> "Contrast"
                    }
                }
                PreviewPicker("Block style", BlockStyle.entries, s.blockStyle, { next -> repository.update { it.copy(blockStyle = next) } },
                    { p }, { it }, sampler = false) {
                    when (it) {
                        BlockStyle.BEVEL_TACTILE -> "Bevel"
                        BlockStyle.MINIMAL_FLAT -> "Flat"
                        BlockStyle.NEON_WIRE -> "Wire"
                    }
                }
                Choice("Tray", TrayLayout.entries, s.trayLayout, { next -> repository.update { it.copy(trayLayout = next) } }) { it.title }
            }
            Group("Feel and feedback") {
                Choice("Block FX", FxIntensity.entries, s.fxIntensity, { next -> repository.update { it.copy(fxIntensity = next) } }) { it.title }
                Choice("Crystal FX", CrystalFxDensity.entries, s.crystalFx, { next ->
                    repository.update { it.copy(crystalFx = next) }
                    // A denser setting answers with a deeper chain.
                    if (next != CrystalFxDensity.OFF) {
                        feedback.play(Sfx.cascade(next.ordinal * 2))
                        feedback.play(Haptic.CLEAR)
                    }
                }) { it.title }
                Choice("Word FX", WordFxDensity.entries, s.wordFx, { next ->
                    repository.update { it.copy(wordFx = next) }
                    // And a denser one here with a higher string.
                    if (next != WordFxDensity.OFF) {
                        feedback.play(Sfx.wordFind(next.ordinal * 2))
                        feedback.play(Haptic.CLEAR)
                    }
                }) { it.title }
                Choice("Haptics", HapticLevel.entries, s.haptics, { next ->
                    repository.update { it.copy(haptics = next) }
                    feedback.play(Haptic.CLEAR)
                }) { it.title }
                Choice("Sound", AudioVolume.entries, s.audio, { next ->
                    repository.update { it.copy(audio = next) }
                    feedback.preview(Sfx.CLEAR_3)
                }) { if (it == AudioVolume.MEDIUM) "Med" else it.title }
                Choice("Thumb lift", ThumbLift.entries, s.thumbLift, { next -> repository.update { it.copy(thumbLift = next) } }) {
                    if (it == ThumbLift.MEDIUM) "Med" else it.title
                }
            }
            Group("Gameplay and HUD") {
                Choice("Drop preview", GhostPreview.entries, s.ghostPreview, { next -> repository.update { it.copy(ghostPreview = next) } }) { it.title }
                Choice("Live stats", LiveHudMode.entries, s.liveHud, { next -> repository.update { it.copy(liveHud = next) } }) { it.title }
            }
            Group("Data and transparency") {
                Text("Export runs", style = Type.body, color = p.subtext)
                GameSwitcher(exported, { exported = it }, Modifier.fillMaxWidth(), 40.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    KeyButton("EXPORT JSON", { onExport(exported, ExportFormat.JSON) }, Modifier.weight(1f), icon = Glyph.EXPORT)
                    KeyButton("EXPORT CSV", { onExport(exported, ExportFormat.CSV) }, Modifier.weight(1f), icon = Glyph.EXPORT)
                }
                KeyButton("FAIRNESS AND SCORING", onFairness, Modifier.fillMaxWidth(), icon = Glyph.SEED)
                KeyButton("RESET ALL STATS", { confirming = true }, Modifier.fillMaxWidth(), KeyTone.DANGER)
                Text("NullBlock works offline. Your runs stay on this phone unless you export them.", style = Type.label, color = p.subtext)
            }
        }
        if (confirming) ResetFlow({ confirming = false }) {
            confirming = false
            onReset()
        }
    }
}

private val Enum<*>.title get() = name.lowercase().replaceFirstChar { it.uppercase() }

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

@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Panel(padding = 14.dp) {
        Text(title, style = Type.heading, color = p.text, modifier = Modifier.padding(bottom = 10.dp).semantics { heading() })
        Column(verticalArrangement = Arrangement.spacedBy(9.dp), content = content)
    }
}

@Composable
private fun <T> Choice(name: String, options: List<T>, selected: T, onSelect: (T) -> Unit, label: (T) -> String) {
    val p = LocalPalette.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = Type.body, color = p.subtext, modifier = Modifier.width(92.dp))
        Segmented(options, selected, onSelect, Modifier.weight(1f), style = Type.strong, label = label)
    }
}

/** Options drawn with the real art: a palette is easier to see than to name. A [sampler] shows one piece of every game. */
@Composable
private fun <T> PreviewPicker(name: String, options: List<T>, selected: T, onSelect: (T) -> Unit, palette: (T) -> Palette,
    style: (T) -> BlockStyle, sampler: Boolean, label: (T) -> String) {
    val p = LocalPalette.current
    Column {
        Text(name, style = Type.body, color = p.subtext, modifier = Modifier.padding(bottom = 6.dp))
        Row(Modifier.selectableGroup(), Arrangement.spacedBy(8.dp)) {
            for (option in options) {
                val on = option == selected
                val skin = palette(option)
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(skin.well)
                        .border(if (on) 2.dp else 1.dp, if (on) p.accent else p.hairline, RoundedCornerShape(12.dp))
                        .selectable(on, role = Role.RadioButton) { onSelect(option) }.padding(top = 9.dp, bottom = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (sampler) Sampler(skin, style(option)) else TileStrip(skin, style(option))
                    Text(label(option), style = Type.strong, color = if (on) skin.text else skin.subtext, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun TileStrip(palette: Palette, style: BlockStyle, side: Dp = 20.dp) {
    val px = with(LocalDensity.current) { side.toPx() }
    val art = remember(palette, style, px) { BlockArt(palette, style, px) }
    Canvas(Modifier.size(side * 3, side)) {
        with(art) {
            drawTile(0f, 0f, 7)
            drawTile(px, 0f, 0)
            drawTile(2 * px, 0f, 2)
        }
    }
}

/** A tile, a gem and a found letter, with room between them. */
@Composable
private fun Sampler(palette: Palette, style: BlockStyle, side: Dp = 14.dp) {
    val density = LocalDensity.current
    val px = with(density) { side.toPx() }
    val tile = remember(palette, style, px) { BlockArt(palette, style, px) }
    // Gems leave air around them that tiles do not, so theirs is drawn a little larger.
    val gem = remember(palette, px) { CrystalArt(palette, px * 1.3f) }
    val letter = remember(palette, px, density) { WordArt(palette, px * 1.2f, density.density) }
    Canvas(Modifier.size(side * 4.1f, side * 1.1f)) {
        val top = (size.height - px) / 2
        with(tile) { drawTile(0f, top, 7) }
        with(gem) { drawGem(size.width / 2 - px * .65f, size.height / 2 - px * .65f, CrystalColor.RUBY.ordinal) }
        val x = size.width - px * .55f
        with(letter) {
            pill(x, size.height / 2, WordDirection.E, 0f, px * .55f, palette.blocks[4], .28f)
            pill(x, size.height / 2, WordDirection.E, 0f, px * .55f, palette.blocks[4], .9f, edge)
        }
        with(letter.letters) { letter('W', x, size.height / 2, palette.text) }
    }
}
