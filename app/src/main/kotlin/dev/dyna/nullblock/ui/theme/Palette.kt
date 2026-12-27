package dev.dyna.nullblock.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import dev.dyna.nullblock.data.AppTheme
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * One complete skin, and the only place in the app that names a raw colour. [accent] marks
 * selection and actions, [data] is the single chart hue. Status hues never double as chart
 * series. Every tone below is derived once, not per frame.
 *
 * On paper the roles turn over: hues are deep instead of bright, so they still stand off the page
 * as text, take white [ink] as fills, and are what glows where the dark skins glow white.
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
    /** The unlit end of every bevel, lip and drop shadow. Light skins tint it, or their shadows turn to soot. */
    val umbra: Color = Color.Black,
    /** Laid over the page behind a sheet or dialog. */
    val scrim: Color = umbra.copy(alpha = if (base.luminance() > .5f) .46f else .64f),
    /** Sawn timber, for wooden blocks and letter tiles. */
    val oak: Color = Color(0xFF9A6634),
    /** Adds a distinct inner mark to every block hue so identity never rests on colour alone. */
    val patternCues: Boolean = false
) {
    val isLight = base.luminance() > .5f
    /** Text and symbols placed on a saturated fill. */
    val ink = if (isLight) specular else lerp(crust, umbra, .35f)
    /** The dark setting behind a special mark, so it reads on any hue. */
    val plate = if (isLight) lerp(umbra, Color.Black, .6f) else lerp(crust, umbra, .25f)
    val highlights = blocks.map { lerp(it, specular, if (isLight) .4f else .52f) }
    val shades = blocks.map { lerp(it, umbra, if (isLight) .34f else .42f) }
    val facets = blocks.map { lerp(it, specular, .17f) }
    val wireFills = blocks.map { if (isLight) lerp(it, specular, .8f) else lerp(it, crust, .82f) }
    val crystalHighlights = crystals.map { lerp(it, specular, if (isLight) .52f else .58f) }
    val crystalShades = crystals.map { lerp(it, umbra, if (isLight) .38f else .46f) }
    val crystalFacets = crystals.map { lerp(it, specular, .24f) }

    /** Light thrown over the open board. White would vanish on a pale floor, so there it is the hue itself that glows. */
    val blockGlows = if (isLight) blocks else highlights
    val crystalGlows = if (isLight) crystals else crystalHighlights
    /** The hot heart of a [halo] over the open board. */
    fun core(halo: Color) = if (isLight) halo else specular

    /** Marks set in the [plate] stand in the dark on any skin, so there they burn as bright as they do at night. */
    val novaMark = if (isLight) Color(0xFFFFD66B) else nova
    val prismMark = if (isLight) Color(0xFF7FE9FF) else prism
    val ampMark = if (isLight) Color(0xFFFFA3DC) else amp
    val steelMark = if (isLight) Color(0xFFE8E6F0) else steel
    /** The plating around an enamel pin. */
    val gilt = if (isLight) Color(0xFFE0A63A) else lerp(nova, ember, .3f)

    /**
     * The cold and the warm sheen of holo foil. In the dark they are light laid over the stone. On paper
     * light would only bleach it, so there the stone's own hue leans each way instead, a little deeper and
     * every bit as vivid. [crystalFoil] is what lies between the two.
     */
    val crystalCold = crystals.map { if (isLight) foil(it, lean(it, -1), .06f) else lerp(it, prismMark, .62f) }
    val crystalWarm = crystals.map { if (isLight) foil(it, lean(it, 1), .065f) else lerp(it, ampMark, .62f) }
    val crystalFoil = if (isLight) crystals.map { foil(it, 0f, .06f) } else crystals

    /** How far a hue may go round the wheel, [way] being -1 or 1: a third of the way to the next gem's at most. */
    private fun lean(hue: Color, way: Int): Float {
        val room = crystals.filter { it != hue }.minOf { ((it.angle() - hue.angle()) * way + 720f) % 360f }
        return way * minOf(26f, room / 3)
    }

    /** A passing word at the foot of the screen, turned over on paper so that it stands off the page. */
    val notice = if (isLight) text else lerp(surface, raised, .5f)
    val onNotice = if (isLight) base else text

    /** The picked option in a row of quiet ones: a lit key in the dark, a slip of white paper in the light. */
    val chosen = if (isLight) card else raised

    /** Under a piece in the air. */
    val dropAlpha = if (isLight) .2f else .34f
    /** Over a finished board, behind its results. */
    val veil = if (isLight) scrim else crust.copy(alpha = .8f)

    /** Letter tiles: a soft card, a wooden one with its burnt-in letter, and a key cap. */
    val softTile = if (isLight) card else lerp(cell, surface, .8f)
    val woodTile = if (isLight) Color(0xFFEBC993) else lerp(Color(0xFF5C361C), cell, .22f)
    val woodInk = if (isLight) Color(0xFF2E1A0B) else Color(0xFFFFF7EA)
    val capTile = if (isLight) lerp(card, accent, .07f) else lerp(lerp(cell, surface, .4f), accent, .08f)
    /** The letters of a board carry pills, swipes and tiles underneath, so they are inked harder than running text. */
    val tileInk = if (isLight) lerp(text, umbra, .4f) else lerp(text, specular, .6f)

    /** The darker lip under a raised key. */
    fun lip(face: Color) = lerp(face, umbra, if (isLight) .24f else .45f)
    fun wash(color: Color, amount: Float) = lerp(card, color, amount)
    fun lit(color: Color, amount: Float) = lerp(color, specular, amount)
    fun shaded(color: Color, amount: Float) = lerp(color, umbra, amount)
    /** A hue as painted timber, with more of the oak showing the more [bare] it is, and as coloured stone. */
    fun wooden(color: Color, bare: Float = .15f) = lerp(color, oak, bare)
    fun stony(color: Color) = lerp(color, steel, if (isLight) .14f else .3f)
    /** Whichever ink reads best on [fill]. */
    fun on(fill: Color) = listOf(ink, text, plate).maxBy { contrast(it, fill) }
    /**
     * [color] as small text on [ground], which is whatever really lies behind it. Most of the dark skins'
     * hues already read. The others deepen on a pale ground and brighten on a dark one, only as far as they must.
     */
    fun legible(color: Color, ground: Color = card): Color {
        val end = if (contrast(umbra, ground) > contrast(specular, ground)) umbra else specular
        var tone = color
        var step = 0
        while (contrast(tone, ground) < LEGIBLE && step < 20) tone = lerp(color, end, ++step / 20f)
        return tone
    }
}

/** WCAG asks 4.5 of small text. The rest is margin for blending and rounding. */
private const val LEGIBLE = 5f

/** Where a colour lies on the Oklab wheel, in degrees. */
private fun Color.angle() = convert(ColorSpaces.Oklab).let { atan2(it.blue, it.green) } * 180 / PI.toFloat()

/** [color] moved [degrees] round the wheel and [depth] darker, but no greyer for it. Mixing in a shadow would muddy it. */
private fun foil(color: Color, degrees: Float, depth: Float): Color {
    val lab = color.convert(ColorSpaces.Oklab)
    val a = (color.angle() + degrees) * PI.toFloat() / 180
    val chroma = hypot(lab.green, lab.blue) * 1.08f
    return Color(lab.red - depth, chroma * cos(a), chroma * sin(a), 1f, ColorSpaces.Oklab).convert(ColorSpaces.Srgb)
}

/** WCAG contrast, 1 to 21. */
internal fun contrast(a: Color, b: Color): Float {
    val x = a.luminance() + .05f
    val y = b.luminance() + .05f
    return if (x > y) x / y else y / x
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

private val stark = Palette(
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

/** Blush paper and cherry blossom. */
private val sakura = Palette(
    base = Color(0xFFFDEFEB), card = Color(0xFFFFFBF9), crust = Color(0xFFF8E1E1),
    well = Color(0xFFF3D2D8), cell = Color(0xFFFFF8F5), surface = Color(0xFFF6DADF),
    raised = Color(0xFFE6B4C1), hairline = Color(0xFFEDC9D1), text = Color(0xFF4A1D31),
    subtext = Color(0xFF77445A), faint = Color(0xFF946577), accent = Color(0xFFCB3365),
    data = Color(0xFFA8407E), danger = Color(0xFFC3272F), success = Color(0xFF2F7D46),
    warning = Color(0xFFB35309),
    blocks = hues(0xFF2E9C90, 0xFF7D80DE, 0xFFE66B3D, 0xFFE4588A, 0xFF5D9E5F, 0xFF3F94CF,
        0xFFC18300, 0xFFA66BCF),
    crystals = hues(0xFFDB3E63, 0xFFE26F23, 0xFF4E9F5B, 0xFF3C8FD6, 0xFF9D63D2, 0xFF1F9C9C),
    nova = Color(0xFFC67400), ember = Color(0xFFDB5E2C), prism = Color(0xFF1F8FB0), amp = Color(0xFFCC4F9A),
    steel = Color(0xFF86808F), iron = Color(0xFF6A5563), zen = Color(0xFF37854C), umbra = Color(0xFF431026)
)

/** Latte as published. Its orange, yellow and pink sit a step deeper, where they stand off a white cell. */
private val latte = Palette(
    base = Color(0xFFEFF1F5), card = Color(0xFFFAFBFD), crust = Color(0xFFE6E9EF),
    well = Color(0xFFD5DAE5), cell = Color(0xFFF6F7FA), surface = Color(0xFFDCE0E8),
    raised = Color(0xFFBCC0CC), hairline = Color(0xFFCCD0DA), text = Color(0xFF4C4F69),
    subtext = Color(0xFF5C5F77), faint = Color(0xFF6B6D83), accent = Color(0xFF8839EF),
    data = Color(0xFF12797F), danger = Color(0xFFD20F39), success = Color(0xFF33831F),
    warning = Color(0xFFB05E00),
    blocks = hues(0xFF179299, 0xFF7084FA, 0xFFF45B00, 0xFFD664B9, 0xFF40A02B, 0xFF1E66F5,
        0xFFCB7B00, 0xFF8839EF),
    crystals = hues(0xFFD20F39, 0xFFF45B00, 0xFF40A02B, 0xFF1E66F5, 0xFF8839EF, 0xFF199BB1),
    nova = Color(0xFFC47500), ember = Color(0xFFED5400), prism = Color(0xFF0795AB), amp = Color(0xFFCF5DB2),
    steel = Color(0xFF7C7F93), iron = Color(0xFF5C5F77), zen = Color(0xFF258803), umbra = Color(0xFF1E1E3A)
)

/** Oat cream and tea leaves. */
private val matcha = Palette(
    base = Color(0xFFF3F1E1), card = Color(0xFFFCFBF2), crust = Color(0xFFE8E9D3),
    well = Color(0xFFD5DEBC), cell = Color(0xFFF9FAEE), surface = Color(0xFFDFE5C9),
    raised = Color(0xFFBACA9C), hairline = Color(0xFFCDD7B3), text = Color(0xFF1E3424),
    subtext = Color(0xFF44604A), faint = Color(0xFF627760), accent = Color(0xFF3E7D36),
    data = Color(0xFF1F7566), danger = Color(0xFFBE3A2B), success = Color(0xFF2C7F4B),
    warning = Color(0xFF9C6200),
    blocks = hues(0xFF2B9483, 0xFF7C7CCB, 0xFFD9703F, 0xFFD3607F, 0xFF609E3A, 0xFF3C86BA,
        0xFFB8860A, 0xFF9E5FAE),
    crystals = hues(0xFFCB3F4F, 0xFFD77628, 0xFF589A3A, 0xFF3B82BD, 0xFF9160B8, 0xFF1F9A8C),
    nova = Color(0xFFBB7A00), ember = Color(0xFFCF6632), prism = Color(0xFF23899C), amp = Color(0xFFC15A92),
    steel = Color(0xFF7F8776), iron = Color(0xFF56604F), zen = Color(0xFF478529), umbra = Color(0xFF14281A)
)

/** Sunlit linen and sea glass. */
private val ocean = Palette(
    base = Color(0xFFEFF7F4), card = Color(0xFFFCFFFD), crust = Color(0xFFDEEDEA),
    well = Color(0xFFC6E1DE), cell = Color(0xFFF5FBF9), surface = Color(0xFFD3E7E4),
    raised = Color(0xFFA4CCC9), hairline = Color(0xFFBEDBD8), text = Color(0xFF0F333E),
    subtext = Color(0xFF3A606B), faint = Color(0xFF587A83), accent = Color(0xFF0C7391),
    data = Color(0xFF19727C), danger = Color(0xFFC9324A), success = Color(0xFF1F7F57),
    warning = Color(0xFFAE5A06),
    blocks = hues(0xFF12A092, 0xFF6D7DE6, 0xFFED653C, 0xFFE45C94, 0xFF43A04F, 0xFF1C86DA,
        0xFFBF8400, 0xFF9C64DB),
    crystals = hues(0xFFE0425B, 0xFFE26F10, 0xFF38A05A, 0xFF1E84DD, 0xFF8F62DD, 0xFF0B9EAD),
    nova = Color(0xFFC07700), ember = Color(0xFFE0602A), prism = Color(0xFF0E8FB4), amp = Color(0xFFD1569B),
    steel = Color(0xFF748893), iron = Color(0xFF4C646E), zen = Color(0xFF108663), umbra = Color(0xFF08262F)
)

/** The last light over the boardwalk. */
private val sunset = Palette(
    base = Color(0xFF2A1530), card = Color(0xFF221028), crust = Color(0xFF190A1F),
    well = Color(0xFF1C0C22), cell = Color(0xFF2D1735), surface = Color(0xFF45264F),
    raised = Color(0xFF64406F), hairline = Color(0xFF4C2B56), text = Color(0xFFFFF0E6),
    subtext = Color(0xFFDCBCC8), faint = Color(0xFFAD8B9C), accent = Color(0xFFFF8A66),
    data = Color(0xFF4FDDE3), danger = Color(0xFFFF6680), success = Color(0xFF93E368),
    warning = Color(0xFFFFC64A),
    blocks = hues(0xFF3FDCD0, 0xFFAE9BFF, 0xFFFF9A4D, 0xFFFF6DBB, 0xFF9BE05F, 0xFF5FAEFF,
        0xFFFFD350, 0xFFD57DFF),
    crystals = hues(0xFFFF5C7D, 0xFFFFA63F, 0xFF7FDF69, 0xFF58A9FF, 0xFFCE7DFF, 0xFF62EBE2),
    nova = Color(0xFFFFDC7A), ember = Color(0xFFFF8F4A), prism = Color(0xFF74E8FF), amp = Color(0xFFFF9BD6),
    steel = Color(0xFFEADDEB), iron = Color(0xFF6E5377), zen = Color(0xFF93E368)
)

/** A berry-dark night with every star out. */
private val starlight = Palette(
    base = Color(0xFF1D1545), card = Color(0xFF181039), crust = Color(0xFF100A2B),
    well = Color(0xFF130C31), cell = Color(0xFF221A4E), surface = Color(0xFF342A6B),
    raised = Color(0xFF50428F), hairline = Color(0xFF3B3076), text = Color(0xFFF6F0FF),
    subtext = Color(0xFFC0B6E4), faint = Color(0xFF978DC4), accent = Color(0xFFFF9AC6),
    data = Color(0xFF7DEFC9), danger = Color(0xFFFF7493), success = Color(0xFF86E8A6),
    warning = Color(0xFFFFD873),
    blocks = hues(0xFF72EBCB, 0xFFA4ABFF, 0xFFFFB089, 0xFFFF8FC1, 0xFF9AE88F, 0xFF6CB6FF,
        0xFFFFDC70, 0xFFCB95FF),
    crystals = hues(0xFFFF7096, 0xFFFFB765, 0xFF7FE6A0, 0xFF74ABFF, 0xFFC894FF, 0xFF93F1EE),
    nova = Color(0xFFFFE08A), ember = Color(0xFFFFA06E), prism = Color(0xFF9BE8FF), amp = Color(0xFFFFB5E4),
    steel = Color(0xFFE6E3FA), iron = Color(0xFF5B5192), zen = Color(0xFF86E8A6)
)

val AppTheme.palette: Palette get() = when (this) {
    AppTheme.CATPPUCCIN_MOCHA -> mocha
    AppTheme.AMOLED_BLACK -> amoled
    AppTheme.NORD_SLATE -> nord
    AppTheme.HIGH_CONTRAST -> stark
    AppTheme.SAKURA_CREAM -> sakura
    AppTheme.CATPPUCCIN_LATTE -> latte
    AppTheme.MATCHA_GARDEN -> matcha
    AppTheme.OCEAN_BREEZE -> ocean
    AppTheme.SUNSET_ARCADE -> sunset
    AppTheme.STARLIGHT_BERRY -> starlight
}
