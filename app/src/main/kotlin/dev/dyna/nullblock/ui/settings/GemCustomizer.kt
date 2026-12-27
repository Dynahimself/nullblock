package dev.dyna.nullblock.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.crystal.CrystalColor
import dev.dyna.nullblock.data.CrystalStyle
import dev.dyna.nullblock.data.GemPreset
import dev.dyna.nullblock.data.GemShape
import dev.dyna.nullblock.ui.components.Segmented
import dev.dyna.nullblock.ui.crystal.CrystalArt
import dev.dyna.nullblock.ui.crystal.CrystalGlyph
import dev.dyna.nullblock.ui.crystal.label
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Palette
import dev.dyna.nullblock.ui.theme.Type

/**
 * Six colours, sixteen silhouettes, any pairing. A set to start from, the six gems as they are, and
 * every shape the picked one could take. No shape is ever locked: taking one that another colour
 * wears trades the two.
 */
@Composable
internal fun GemCustomizer(shapes: List<GemShape>, style: CrystalStyle, onPreset: (GemPreset) -> Unit, onShape: (Int, GemShape) -> Unit) {
    val p = LocalPalette.current
    var slot by rememberSaveable { mutableIntStateOf(0) }
    val worn = CrystalColor.entries[slot]
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Segmented(GemPreset.entries, GemPreset.entries.firstOrNull { it.shapes == shapes }, { if (it != null) onPreset(it) },
            Modifier.fillMaxWidth(), style = Type.strong, fitted = true) { it?.title.orEmpty() }
        Row(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(6.dp)) {
            for (color in CrystalColor.entries) GemSlot(color, shapes[color.ordinal], color.ordinal == slot, { slot = color.ordinal }, Modifier.weight(1f))
        }
        Row(Modifier.padding(top = 2.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).background(p.crystals[slot], RoundedCornerShape(50)))
            Text("Choose a shape for ${worn.label}", style = Type.strong, color = p.text)
        }
        Column(Modifier.selectableGroup(), Arrangement.spacedBy(6.dp)) {
            for (row in GemShape.entries.chunked(4)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
                for (shape in row) ShapeCell(shape, slot, shapes.indexOf(shape), style, p, { onShape(slot, shape) }, Modifier.weight(1f))
            }
        }
        Text("A dot marks a shape another gem wears. Tap it and the two trade.", style = Type.label, color = p.subtext)
    }
}

/** One of the six gems in play. */
@Composable
private fun GemSlot(color: CrystalColor, shape: GemShape, on: Boolean, onPick: () -> Unit, modifier: Modifier) {
    val p = LocalPalette.current
    val round = RoundedCornerShape(13.dp)
    Box(modifier.height(54.dp).clip(round).background(if (on) p.wash(p.crystals[color.ordinal], .2f) else p.card)
        .border(if (on) 2.5.dp else 1.dp, if (on) p.accent else p.hairline, round)
        .selectable(on, role = Role.RadioButton, onClick = onPick)
        .semantics { contentDescription = "${color.label} gem"; stateDescription = shape.label }, Alignment.Center) {
        CrystalGlyph(color, 40.dp)
    }
}

/** A silhouette in the picked gem's colour and the current finish. [owner] is the slot that wears it now, or -1. */
@Composable
private fun ShapeCell(shape: GemShape, slot: Int, owner: Int, style: CrystalStyle, p: Palette, onPick: () -> Unit, modifier: Modifier) {
    val on = owner == slot
    val round = RoundedCornerShape(13.dp)
    val side = 40.dp
    val px = with(LocalDensity.current) { side.toPx() }
    val art = remember(p, style, shape, px) { CrystalArt(p, px, style, List(CrystalColor.entries.size) { shape }) }
    Box(modifier.height(66.dp).clip(round).background(if (on) p.wash(p.crystals[slot], .2f) else p.card)
        .border(if (on) 2.5.dp else 1.dp, if (on) p.accent else p.hairline, round)
        .selectable(on, role = Role.RadioButton, onClick = onPick)
        .semantics { if (owner >= 0 && !on) stateDescription = "Worn by ${CrystalColor.entries[owner].label}" }) {
        Column(Modifier.align(Alignment.Center), Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally) {
            Canvas(Modifier.size(side).clearAndSetSemantics { }) { with(art) { drawGem(0f, 0f, slot) } }
            Text(shape.label, style = Type.tiny, color = if (on) p.text else p.subtext, maxLines = 1, softWrap = false,
                overflow = TextOverflow.Ellipsis)
        }
        if (owner >= 0 && !on) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(9.dp).background(p.crystals[owner], RoundedCornerShape(50)))
    }
}
