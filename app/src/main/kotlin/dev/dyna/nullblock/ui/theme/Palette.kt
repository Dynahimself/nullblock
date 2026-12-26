package dev.dyna.nullblock.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import dev.dyna.nullblock.data.AppTheme

/**
 * One complete skin, and the only place in the app that names a raw colour. [accent] marks
 * selection and actions, [data] is the single chart hue. Status hues never double as chart
 * series. Every tone below is derived once, not per frame.
 */
@Immutable
class Palette(
    val base: Color,
    val card: Color,
    val crust: Color,
    val well: Color,
    val cell: Color,
    val surface: Color,
    val raised: Color,
    val hairline: Color,
    val text: Color,
    val subtext: Color,
    val faint: Color,
    val accent: Color,
    val data: Color,
    val danger: Color,
    val success: Color,
    val warning: Color,
    val blocks: List<Color>,
    /** Order matches CrystalColor: ruby, amber, emerald, sapphire, amethyst, quartz. */
    val crystals: List<Color>,
    /** Blast core and its cooling edge. */
    val nova: Color,
    val ember: Color,
    /** Beam light, for the block prism and every crystal beam. */
    val prism: Color,
    val amp: Color,
    /** Armour plate, lit and in shadow. */
    val steel: Color,
    val iron: Color,
    /** ZEN and its relief dissolve. */
    val zen: Color,
    /** Hot light: catchlights, flares and beam cores. */
    val specular: Color = Color.White,
    /** The unlit end of every bevel, lip and drop shadow. */
    val umbra: Color = Color.Black,
    /** Laid over the page behind a sheet or dialog. */
    val scrim: Color = umbra.copy(alpha = .64f),
    /** Adds a distinct inner mark to every block hue so identity never rests on colour alone. */
    val patternCues: Boolean = false
) {
    val isLight = base.luminance() > .5f
    /** Text and symbols placed on a saturated fill. */
    val ink = lerp(crust, umbra, .35f)
    /** The dark setting behind a special mark, so it reads on any hue. */
    val plate = lerp(crust, umbra, .25f)
    val highlights = blocks.map { lerp(it, specular, .52f) }
    val shades = blocks.map { lerp(it, umbra, .42f) }
    val facets = blocks.map { lerp(it, specular, .17f) }
    val wireFills = blocks.map { lerp(it, crust, .82f) }
    val crystalHighlights = crystals.map { lerp(it, specular, .58f) }
    val crystalShades = crystals.map { lerp(it, umbra, .46f) }
    val crystalFacets = crystals.map { lerp(it, specular, .24f) }

    /** The darker lip under a raised key. */
    fun lip(face: Color) = lerp(face, umbra, .45f)
    fun wash(color: Color, amount: Float) = lerp(card, color, amount)
}

// Order matches engine.Accent: teal, lavender, peach, pink, green, blue, yellow, mauve.
private fun hues(vararg argb: Long) = argb.map { Color(it) }

private val mocha = Palette(
    base = Color(0xFF1E1E2E), card = Color(0xFF181825), crust = Color(0xFF11111B),
    well = Color(0xFF11111B), cell = Color(0xFF1D1D2C), surface = Color(0xFF313244),
    raised = Color(0xFF45475A), hairline = Color(0xFF313244), text = Color(0xFFCDD6F4),
    subtext = Color(0xFFA6ADC8), faint = Color(0xFF8A8FA8), accent = Color(0xFFCBA6F7),
    data = Color(0xFF94E2D5), danger = Color(0xFFF38BA8), success = Color(0xFFA6E3A1),
    warning = Color(0xFFF9E2AF),
    blocks = hues(0xFF94E2D5, 0xFFB4BEFE, 0xFFFAB387, 0xFFF5C2E7, 0xFFA6E3A1, 0xFF89B4FA,
        0xFFF9E2AF, 0xFFCBA6F7),
    crystals = hues(0xFFF38BA8, 0xFFFAB387, 0xFFA6E3A1, 0xFF89B4FA, 0xFFCBA6F7, 0xFF94E2D5),
    nova = Color(0xFFF9E2AF), ember = Color(0xFFFAB387), prism = Color(0xFF89DCEB), amp = Color(0xFFF5C2E7),
    steel = Color(0xFFCDD6F4), iron = Color(0xFF585B70), zen = Color(0xFFA6E3A1)
)

private val amoled = Palette(
    base = Color(0xFF000000), card = Color(0xFF08080D), crust = Color(0xFF000000),
    well = Color(0xFF12121A), cell = Color(0xFF050508), surface = Color(0xFF1C1C27),
    raised = Color(0xFF30303F), hairline = Color(0xFF262633), text = Color(0xFFF1F1FA),
    subtext = Color(0xFFABABC0), faint = Color(0xFF84849A), accent = Color(0xFFBE7BFF),
    data = Color(0xFF00D9B8), danger = Color(0xFFFF5C7A), success = Color(0xFF3DDC68),
    warning = Color(0xFFFFC928),
    blocks = hues(0xFF00D9B8, 0xFF8C9BFF, 0xFFFF8A3D, 0xFFFF6FC4, 0xFF3DDC68, 0xFF2F9BFF,
        0xFFFFC928, 0xFFB566FF),
    crystals = hues(0xFFFF4D6D, 0xFFFFA03D, 0xFF3DDC68, 0xFF2F9BFF, 0xFFB566FF, 0xFF4DEBE0),
    nova = Color(0xFFFFE08A), ember = Color(0xFFFF8A3D), prism = Color(0xFF6FE6FF), amp = Color(0xFFFF9DEB),
    steel = Color(0xFFE2E6F4), iron = Color(0xFF50586E), zen = Color(0xFF3DDC68)
)

private val nord = Palette(
    base = Color(0xFF2E3440), card = Color(0xFF272C37), crust = Color(0xFF1F242D),
    well = Color(0xFF242933), cell = Color(0xFF2F3542), surface = Color(0xFF3B4252),
    raised = Color(0xFF4C566A), hairline = Color(0xFF3F4758), text = Color(0xFFECEFF4),
    subtext = Color(0xFFC2CAD8), faint = Color(0xFF9AA5B8), accent = Color(0xFF88C0D0),
    data = Color(0xFF8FBCBB), danger = Color(0xFFE0757F), success = Color(0xFFA3BE8C),
    warning = Color(0xFFEBCB8B),
    blocks = hues(0xFF8FBCBB, 0xFF81A1C1, 0xFFD08770, 0xFFBF616A, 0xFFA3BE8C, 0xFF5E81AC,
        0xFFEBCB8B, 0xFFB48EAD),
    crystals = hues(0xFFD0626D, 0xFFE39A6F, 0xFFA3BE8C, 0xFF6F97C6, 0xFFB48EAD, 0xFF9AD4DC),
    nova = Color(0xFFF0D9A4), ember = Color(0xFFD08770), prism = Color(0xFF9CD6E4), amp = Color(0xFFD9B8D4),
    steel = Color(0xFFD8DEE9), iron = Color(0xFF5A657C), zen = Color(0xFFA3BE8C)
)

private val contrast = Palette(
    base = Color(0xFF000000), card = Color(0xFF0C0C0C), crust = Color(0xFF000000),
    well = Color(0xFF141414), cell = Color(0xFF000000), surface = Color(0xFF2A2A2A),
    raised = Color(0xFF4A4A4A), hairline = Color(0xFF5E5E5E), text = Color(0xFFFFFFFF),
    subtext = Color(0xFFE2E2E2), faint = Color(0xFFBDBDBD), accent = Color(0xFFFFE600),
    data = Color(0xFF00F5D4), danger = Color(0xFFFF6B6B), success = Color(0xFF3DFF4E),
    warning = Color(0xFFFFE600),
    blocks = hues(0xFF00F5D4, 0xFFD6DEFF, 0xFFFF8A00, 0xFFFF5CC8, 0xFF3DFF4E, 0xFF3D9BFF,
        0xFFFFE600, 0xFFB98CFF),
    crystals = hues(0xFFFF4D5E, 0xFFFFA800, 0xFF3DFF4E, 0xFF3D8BFF, 0xFFD08CFF, 0xFFB8FFF6),
    nova = Color(0xFFFFF066), ember = Color(0xFFFF8A00), prism = Color(0xFF5CF7FF), amp = Color(0xFFFF9CF5),
    steel = Color(0xFFFFFFFF), iron = Color(0xFF7A7A7A), zen = Color(0xFF3DFF4E),
    patternCues = true
)

val AppTheme.palette: Palette get() = when (this) {
    AppTheme.CATPPUCCIN_MOCHA -> mocha
    AppTheme.AMOLED_BLACK -> amoled
    AppTheme.NORD_SLATE -> nord
    AppTheme.HIGH_CONTRAST -> contrast
}
