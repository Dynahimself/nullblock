package dev.dyna.nullblock.ui.theme

import android.app.Activity
import android.util.LruCache
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import dev.dyna.nullblock.data.AppSettings
import dev.dyna.nullblock.ui.crystal.CrystalArt
import dev.dyna.nullblock.ui.game.BlockArt

val LocalPalette = staticCompositionLocalOf { AppSettings().theme.palette }
val LocalBlockStyle = staticCompositionLocalOf { AppSettings().blockStyle }
val LocalCrystalStyle = staticCompositionLocalOf { AppSettings().crystalStyle }
val LocalGemShapes = staticCompositionLocalOf { AppSettings().gemShapes }
val LocalWordTiles = staticCompositionLocalOf { AppSettings().wordTiles }
val LocalBoardSurface = staticCompositionLocalOf { AppSettings().boardSurface }
val LocalJuiceLevel = staticCompositionLocalOf { AppSettings().juice }
/**
 * What a control says when it is tapped, called before it acts. Silent unless the app gives it a voice,
 * and the app alone knows when to keep quiet.
 */
val LocalTap = staticCompositionLocalOf<() -> Unit> { { } }
internal val LocalGlyphArt = staticCompositionLocalOf<LruCache<Float, BlockArt>?> { null }
internal val LocalCrystalGlyphs = staticCompositionLocalOf<LruCache<Float, CrystalArt>?> { null }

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
    /** The BLITZ clock face. Every digit is as wide as the next. */
    val clock = style(21, FontWeight.Bold, line = 1.0.em, family = FontFamily.Monospace)
    val monoTiny = style(10, FontWeight.Medium, family = FontFamily.Monospace)
}

@Composable
fun NullBlockTheme(settings: AppSettings, onTap: () -> Unit = LocalTap.current, content: @Composable () -> Unit) {
    val p = settings.theme.palette
    val scheme = remember(p) {
        (if (p.isLight) lightColorScheme() else darkColorScheme()).copy(
            background = p.base, onBackground = p.text, surface = p.card, onSurface = p.text,
            primary = p.accent, onPrimary = p.ink, secondary = p.data, onSecondary = p.ink,
            error = p.danger, onError = p.ink, surfaceVariant = p.surface, onSurfaceVariant = p.subtext,
            outline = p.hairline, inverseSurface = p.notice, inverseOnSurface = p.onNotice,
            inversePrimary = p.accent
        )
    }
    // A light palette needs dark clock and battery icons. Nothing outside Palette.kt has to know.
    val view = LocalView.current
    LaunchedEffect(view, p.isLight) {
        val window = (view.context as? Activity)?.window ?: return@LaunchedEffect
        with(WindowCompat.getInsetsController(window, view)) {
            isAppearanceLightStatusBars = p.isLight
            isAppearanceLightNavigationBars = p.isLight
        }
    }
    // The mastery table alone has dozens of glyphs but only a few cell sizes.
    // Share their native paths, scoped to this skin and bounded across resizes.
    val style = settings.blockStyle
    val glyphs = remember(p, style) {
        object : LruCache<Float, BlockArt>(8) {
            override fun create(key: Float) = BlockArt(p, style, key)
        }
    }
    val finish = settings.crystalStyle
    val shapes = settings.gemShapes
    val gems = remember(p, finish, shapes) {
        object : LruCache<Float, CrystalArt>(6) {
            override fun create(key: Float) = CrystalArt(p, key, finish, shapes)
        }
    }
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(
            LocalPalette provides p,
            LocalBlockStyle provides style,
            LocalGlyphArt provides glyphs,
            LocalCrystalStyle provides finish,
            LocalGemShapes provides shapes,
            LocalCrystalGlyphs provides gems,
            LocalWordTiles provides settings.wordTiles,
            LocalBoardSurface provides settings.boardSurface,
            LocalJuiceLevel provides settings.juice,
            LocalTap provides onTap,
            LocalTextStyle provides Type.body.copy(color = p.text),
            LocalTextSelectionColors provides TextSelectionColors(p.accent, p.accent.copy(alpha = .35f)),
            content = content
        )
    }
}
