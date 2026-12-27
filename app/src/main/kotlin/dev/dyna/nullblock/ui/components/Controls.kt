package dev.dyna.nullblock.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.LocalTap
import dev.dyna.nullblock.ui.theme.Type

/**
 * The app's only kind of value picker: every choice visible, one tap to change. [quiet] is for choices
 * that answer with a sound of their own.
 */
@Composable
fun <T> Segmented(
    options: List<T>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier, height: Dp = 40.dp,
    strong: Boolean = false, style: TextStyle = Type.key, fitted: Boolean = false, icon: ((T) -> Glyph)? = null,
    quiet: Boolean = false, label: (T) -> String
) {
    Row(modifier.height(height).segments().selectableGroup(), Arrangement.spacedBy(2.dp)) {
        for (option in options) Segment(option, option == selected, onSelect, strong, style, fitted, icon, quiet, label)
    }
}

/** The same picker for more choices than one row can hold: [columns] to a row, in one frame. */
@Composable
fun <T> SegmentedRows(
    options: List<T>, selected: T, onSelect: (T) -> Unit, columns: Int, modifier: Modifier = Modifier, rowHeight: Dp = 34.dp,
    strong: Boolean = false, style: TextStyle = Type.key, label: (T) -> String
) {
    Column(modifier.segments().selectableGroup(), Arrangement.spacedBy(2.dp)) {
        for (row in options.chunked(columns)) Row(Modifier.fillMaxWidth().height(rowHeight), Arrangement.spacedBy(2.dp)) {
            for (option in row) Segment(option, option == selected, onSelect, strong, style, true, null, false, label)
        }
    }
}

@Composable
private fun Modifier.segments(): Modifier {
    val p = LocalPalette.current
    return background(p.crust, RoundedCornerShape(11.dp)).border(1.dp, p.hairline, RoundedCornerShape(11.dp)).padding(3.dp)
}

@Composable
private fun <T> RowScope.Segment(option: T, on: Boolean, onSelect: (T) -> Unit, strong: Boolean, style: TextStyle, fitted: Boolean,
    icon: ((T) -> Glyph)?, quiet: Boolean, label: (T) -> String) {
    val p = LocalPalette.current
    val tap = LocalTap.current
    // Fitted segments share the row by word length, so the longest one keeps its margins. An icon is worth six letters.
    val share = if (!fitted) 1f else label(option).length + if (icon == null) 3.2f else 9.2f
    Box(
        Modifier.weight(share).fillMaxHeight().clip(RoundedCornerShape(8.dp))
            .then(if (!on) Modifier else if (strong) Modifier.background(p.accent) else Modifier.background(p.chosen, RoundedCornerShape(8.dp))
                .border(1.dp, p.raised, RoundedCornerShape(8.dp)))
            .selectable(on, role = Role.RadioButton) {
                if (!on && !quiet) tap()
                onSelect(option)
            },
        contentAlignment = Alignment.Center
    ) {
        val ink = if (!on) p.subtext else if (strong) p.ink else p.text
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) GlyphIcon(icon(option), if (on && !strong) p.accent else ink, side = 14.dp)
            Text(label(option), style = style, maxLines = 1, softWrap = false, color = ink)
        }
    }
}

enum class KeyTone { PRIMARY, NEUTRAL, DANGER }

/**
 * A button built like the game's own tiles: a face over a darker lip that sinks when pressed.
 */
@Composable
fun KeyButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, tone: KeyTone = KeyTone.NEUTRAL,
    enabled: Boolean = true, height: Dp = 48.dp, icon: Glyph? = null, detail: String? = null, tint: Color? = null
) {
    val p = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val face = when {
        !enabled -> p.surface.copy(alpha = .45f)
        tint != null -> p.legible(tint)
        tone == KeyTone.PRIMARY -> p.accent
        tone == KeyTone.DANGER -> p.danger
        else -> p.surface
    }
    val filled = enabled && (tint != null || tone != KeyTone.NEUTRAL)
    val lipTone = if (enabled) p.lip(face) else Color.Transparent
    val ink = if (!enabled) p.faint else if (filled) p.ink else p.text
    val sink = if (pressed && enabled) 3.dp else 0.dp
    Row(
        modifier.height(height).widthIn(min = 48.dp)
            .clickable(source, null, enabled, role = Role.Button, onClick = onClick)
            .drawBehind {
                val lip = 4.dp.toPx()
                val corner = CornerRadius(11.dp.toPx())
                drawRoundRect(lipTone, Offset(0f, lip), Size(size.width, size.height - lip), corner)
                drawRoundRect(face, Offset(0f, sink.toPx()), Size(size.width, size.height - lip), corner)
            }
            .padding(start = 6.dp, end = 6.dp, top = sink, bottom = 4.dp - sink),
        horizontalArrangement = Arrangement.spacedBy(if (detail == null) 8.dp else 5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) GlyphIcon(icon, ink, side = if (detail == null) 18.dp else 16.dp)
        Text(text, style = Type.key, color = ink, maxLines = 1, softWrap = false)
        if (detail != null) Text(detail, style = Type.key, color = if (filled && p.isLight) ink else ink.copy(alpha = .78f), maxLines = 1, softWrap = false)
    }
}

@Composable
fun IconKey(glyph: Glyph, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, side: Dp = 40.dp) {
    val p = LocalPalette.current
    val tap = LocalTap.current
    Box(
        modifier.size(side).clip(RoundedCornerShape(11.dp)).background(p.surface)
            .clickable(role = Role.Button) {
                tap()
                onClick()
            }.semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) { GlyphIcon(glyph, p.text, side = 20.dp) }
}

/** A small action inside a bar. The touch area is grown past the drawn pill. */
@Composable
internal fun SmallPill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, fill: Color? = null) {
    val p = LocalPalette.current
    Box(modifier.height(28.dp).clip(RoundedCornerShape(8.dp)).background(fill ?: p.crust)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 11.dp), contentAlignment = Alignment.Center) {
        Text(text, style = Type.key, color = if (fill == null) p.text else p.ink, maxLines = 1, softWrap = false)
    }
}

/** One fixed-height line of state with an action at its end. */
@Composable
internal fun StatusLine(text: String, fill: Color, ink: Color, modifier: Modifier = Modifier, height: Dp = 32.dp,
    action: @Composable RowScope.() -> Unit) {
    Row(modifier.fillMaxWidth().height(height).background(fill, RoundedCornerShape(10.dp)).padding(start = 11.dp, end = 4.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Text(text, style = Type.key, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        action()
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, padding: Dp = 14.dp, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Column(
        modifier.fillMaxWidth().background(p.card, RoundedCornerShape(16.dp))
            .border(1.dp, p.hairline.copy(alpha = .7f), RoundedCornerShape(16.dp)).padding(padding),
        content = content
    )
}

@Composable
fun Heading(text: String, modifier: Modifier = Modifier, trailing: String? = null) {
    val p = LocalPalette.current
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = Type.heading, color = p.text, modifier = Modifier.weight(1f).semantics { heading() },
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (trailing != null) Text(trailing, style = Type.label, color = p.subtext, maxLines = 1)
    }
}

fun Context.copySeed(code: String) {
    getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("NullBlock seed", code))
}

@Composable
fun SeedChip(code: String, onCopied: () -> Unit, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val context = LocalContext.current
    Row(
        modifier.height(40.dp).clip(RoundedCornerShape(11.dp)).background(p.crust)
            .border(1.dp, p.hairline, RoundedCornerShape(11.dp))
            .clickable(role = Role.Button, onClickLabel = "Copy seed") {
                context.copySeed(code)
                onCopied()
            }.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(code, style = Type.mono, color = p.text, maxLines = 1, softWrap = false, modifier = Modifier.weight(1f))
        GlyphIcon(Glyph.COPY, p.subtext, side = 16.dp)
    }
}

/** Keeps a tap on a card from reaching the scrim behind it. */
fun Modifier.absorbTouches() = pointerInput(Unit) { detectTapGestures { } }

/** Runs one short entrance and then holds still. */
@Composable
fun rememberEntrance(key: Any?, delayMs: Int = 0, durationMs: Int = 200): Animatable<Float, *> {
    val progress = remember(key) { Animatable(0f) }
    LaunchedEffect(key) { progress.animateTo(1f, tween(durationMs, delayMs, LinearOutSlowInEasing)) }
    return progress
}

/** An in-window sheet. Being part of the tree keeps insets, themes and tests ordinary. */
@Composable
fun Sheet(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    val entrance = rememberEntrance(Unit)
    BackHandler(onBack = onDismiss)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = entrance.value }.background(p.scrim)
            .clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Close", onClick = onDismiss))
        Column(
            // Wider than any phone held upright, and no wider than its lines are easy to read.
            Modifier.widthIn(max = 620.dp).fillMaxWidth().statusBarsPadding().padding(top = 24.dp).graphicsLayer {
                translationY = (1 - entrance.value) * 56.dp.toPx()
                alpha = entrance.value
            }.background(p.base, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                .border(1.dp, p.hairline, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                .absorbTouches()
                .semantics { paneTitle = title }
                .imePadding().navigationBarsPadding()
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = Type.title, color = p.text, modifier = Modifier.weight(1f).semantics { heading() })
                IconKey(Glyph.CLOSE, "Close", onDismiss)
            }
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp), content = content)
        }
    }
}

/** A centred card that asks for one decision. */
@Composable
fun DecisionDialog(title: String, body: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit,
    tone: KeyTone = KeyTone.DANGER) {
    val p = LocalPalette.current
    val entrance = rememberEntrance(title, durationMs = 140)
    BackHandler(onBack = onDismiss)
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = entrance.value }.background(p.scrim),
        contentAlignment = Alignment.Center) {
        // A clickable parent would try to merge the dialog's unmergeable pane title.
        Box(Modifier.matchParentSize().clickable(remember { MutableInteractionSource() }, null,
            onClickLabel = "Close", onClick = onDismiss))
        Column(
            Modifier.padding(24.dp).widthIn(max = 420.dp).background(p.card, RoundedCornerShape(20.dp))
                .border(1.dp, p.hairline, RoundedCornerShape(20.dp))
                .absorbTouches()
                .semantics { paneTitle = title }.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, style = Type.title, color = p.text)
            Text(body, style = Type.body, color = p.subtext)
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KeyButton("CANCEL", onDismiss, Modifier.weight(1f))
                KeyButton(confirm, onConfirm, Modifier.weight(1f), tone)
            }
        }
    }
}
