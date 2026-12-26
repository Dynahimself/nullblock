package dev.dyna.nullblock.ui.theme

import android.util.LruCache
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.dyna.nullblock.data.AppSettings
import dev.dyna.nullblock.data.BlockStyle
import dev.dyna.nullblock.ui.game.BlockArt

val LocalPalette = staticCompositionLocalOf { AppSettings().theme.palette }
val LocalBlockStyle = staticCompositionLocalOf { BlockStyle.BEVEL_TACTILE }
internal val LocalGlyphArt = staticCompositionLocalOf<LruCache<Float, BlockArt>?> { null }

/**
 * Every style asks for tabular figures, so scores, timers and columns never jitter.
 * [mono] is reserved for seed codes and the live HUD, where characters are compared.
 */
object Type {
    private fun style(size: Int, weight: FontWeight, line: TextUnit = 1.25.em, spacing: TextUnit = 0.em,
        family: FontFamily = FontFamily.Default) = TextStyle(
        fontFamily = family, fontSize = size.sp, fontWeight = weight, lineHeight = line,
        letterSpacing = spacing, fontFeatureSettings = "tnum",
        platformStyle = PlatformTextStyle(includeFontPadding = false),
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)
    )

    val score = style(46, FontWeight.Black, line = 1.0.em, spacing = (-.035).em)
    val hero = style(30, FontWeight.Black, line = 1.05.em, spacing = (-.025).em)
    val title = style(21, FontWeight.Bold, spacing = (-.01).em)
    val heading = style(15, FontWeight.Bold)
    val stat = style(17, FontWeight.Bold, line = 1.15.em, spacing = (-.01).em)
    val body = style(13, FontWeight.Normal, line = 1.4.em)
    val strong = style(13, FontWeight.SemiBold)
    val key = style(12, FontWeight.Bold, spacing = .03.em)
    val label = style(11, FontWeight.Medium)
    val tiny = style(10, FontWeight.Medium)
    val mono = style(12, FontWeight.Medium, family = FontFamily.Monospace)
    val monoTiny = style(10, FontWeight.Medium, family = FontFamily.Monospace)
}

@Composable
fun NullBlockTheme(settings: AppSettings, content: @Composable () -> Unit) {
    val p = settings.theme.palette
    val scheme = remember(p) {
        darkColorScheme(
            background = p.base, onBackground = p.text, surface = p.card, onSurface = p.text,
            primary = p.accent, onPrimary = p.ink, secondary = p.data, onSecondary = p.ink,
            error = p.danger, onError = p.ink, surfaceVariant = p.surface, onSurfaceVariant = p.subtext,
            outline = p.hairline, inverseSurface = p.raised, inverseOnSurface = p.text,
            inversePrimary = p.accent
        )
    }
    // The mastery table alone has dozens of glyphs but only a few cell sizes.
    // Share their native paths, scoped to this skin and bounded across resizes.
    val style = settings.blockStyle
    val glyphs = remember(p, style) {
        object : LruCache<Float, BlockArt>(8) {
            override fun create(key: Float) = BlockArt(p, style, key)
        }
    }
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(
            LocalPalette provides p,
            LocalBlockStyle provides style,
            LocalGlyphArt provides glyphs,
            LocalTextStyle provides Type.body.copy(color = p.text),
            LocalTextSelectionColors provides TextSelectionColors(p.accent, p.accent.copy(alpha = .35f)),
            content = content
        )
    }
}
