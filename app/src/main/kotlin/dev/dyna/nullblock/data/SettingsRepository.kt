package dev.dyna.nullblock.data

import android.content.Context
import androidx.compose.runtime.Immutable
import dev.dyna.nullblock.engine.BlockDealing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// Names of every enum here are persisted.

enum class AppTheme {
    CATPPUCCIN_MOCHA, AMOLED_BLACK, NORD_SLATE, HIGH_CONTRAST,
    SAKURA_CREAM, CATPPUCCIN_LATTE, MATCHA_GARDEN, OCEAN_BREEZE,
    SUNSET_ARCADE, STARLIGHT_BERRY
}
/** What a block is made of. */
enum class BlockStyle { BEVEL_TACTILE, GLOSSY_JELLY, WOOD_GRAIN, CRYSTAL_GLASS, MARBLE_STONE, QUILT_SOFT, MINIMAL_FLAT, NEON_WIRE }
/** How a gem is finished, whatever its silhouette. */
enum class CrystalStyle { FACETED, GLOSSY_CANDY, ENAMEL_PIN, HOLO_PRISM, PIXEL_GEM, MINIMAL_SILK }
enum class GemShape {
    DIAMOND, HEX, TEARDROP, OCTAGON, PRISM_BAR, STAR,
    HEART, BLOSSOM, CRESCENT, CLOVER, CROWN, PAW, SPARKLE, CUSHION, SHELL, SHIELD
}
/** What the letters of the word board stand on. */
enum class WordTileStyle { CLEAN_INK, SOFT_TILES, WOOD_TILES, CANDY_CAPS }
/** The floor of the board, in every game. */
enum class BoardSurface { RECESSED, CHECKER, SOFT_GLOW }
enum class SoundPack { STUDIO, ARCADE, COZY, RETRO }
/** How much everything moves. Up to JUICY things spring where they stand. In ARCADE they leap, tumble and fly as well. */
enum class JuiceLevel { CALM, LIVELY, JUICY, ARCADE }
/** How long Crystal or Words (except Cipher) waits before showing a one-shot idle hint. */
enum class SwapHint { OFF, FAST_8S, CALM_15S }
enum class FxIntensity { FULL, REDUCED, MINIMAL }
enum class HapticLevel { STRONG, SUBTLE, OFF }
enum class AudioVolume { OFF, LOW, MEDIUM, HIGH }
enum class ThumbLift { LOW, MEDIUM, HIGH }
enum class GhostPreview { FULL, FOOTPRINT, OFF }
enum class LiveHudMode { OFF, MINIMAL, NERD }
enum class TrayLayout { STANDARD, COMPACT }
/** Particle and screen effects of the crystal board. */
enum class CrystalFxDensity { OFF, SUBTLE, RICH, HYPER }
/** The same for the word search board. */
enum class WordFxDensity { OFF, SUBTLE, RICH, HYPER }

/** Six silhouettes that suit each other, in CrystalColor order. */
enum class GemPreset(vararg shapes: GemShape) {
    CLASSIC(GemShape.DIAMOND, GemShape.HEX, GemShape.TEARDROP, GemShape.OCTAGON, GemShape.PRISM_BAR, GemShape.STAR),
    COZY(GemShape.HEART, GemShape.BLOSSOM, GemShape.CLOVER, GemShape.TEARDROP, GemShape.CRESCENT, GemShape.PAW),
    CANDY(GemShape.CUSHION, GemShape.HEART, GemShape.STAR, GemShape.SHELL, GemShape.SPARKLE, GemShape.CROWN),
    CELESTIAL(GemShape.STAR, GemShape.CRESCENT, GemShape.SPARKLE, GemShape.DIAMOND, GemShape.CROWN, GemShape.SHIELD);

    val shapes: List<GemShape> = shapes.toList()
}

@Immutable
data class AppSettings(
    val theme: AppTheme = AppTheme.CATPPUCCIN_MOCHA,
    val blockStyle: BlockStyle = BlockStyle.BEVEL_TACTILE,
    val fxIntensity: FxIntensity = FxIntensity.FULL,
    val haptics: HapticLevel = HapticLevel.SUBTLE,
    val audio: AudioVolume = AudioVolume.MEDIUM,
    val thumbLift: ThumbLift = ThumbLift.MEDIUM,
    val ghostPreview: GhostPreview = GhostPreview.FULL,
    val liveHud: LiveHudMode = LiveHudMode.MINIMAL,
    val trayLayout: TrayLayout = TrayLayout.STANDARD,
    val crystalFx: CrystalFxDensity = CrystalFxDensity.RICH,
    val wordFx: WordFxDensity = WordFxDensity.RICH,
    val soundPack: SoundPack = SoundPack.STUDIO,
    val crystalStyle: CrystalStyle = CrystalStyle.FACETED,
    /** One silhouette per CrystalColor, by ordinal. All six differ, so identity never rests on colour alone. */
    val gemShapes: List<GemShape> = GemPreset.CLASSIC.shapes,
    val wordTiles: WordTileStyle = WordTileStyle.CLEAN_INK,
    val boardSurface: BoardSurface = BoardSurface.RECESSED,
    val juice: JuiceLevel = JuiceLevel.LIVELY,
    val swapHint: SwapHint = SwapHint.OFF,
    /** For the next Block run. The one in progress keeps the deal it started with. */
    val dealing: BlockDealing = BlockDealing.WEIGHTED
) {
    /** Gives [slot] this [shape]. A slot that already wears it takes the old one in exchange. */
    fun withGemShape(slot: Int, shape: GemShape): AppSettings {
        if (slot !in gemShapes.indices) return this
        val next = gemShapes.toMutableList()
        val other = next.indexOf(shape)
        if (other >= 0) next[other] = next[slot]
        next[slot] = shape
        return copy(gemShapes = next)
    }
}

/**
 * Six different silhouettes from whatever was stored. A slot keeps its shape unless an earlier slot
 * has it. The rest get their default, or the first free shape when that is taken.
 */
internal fun settledShapes(stored: List<GemShape?>): List<GemShape> {
    val defaults = GemPreset.CLASSIC.shapes
    val slots = arrayOfNulls<GemShape>(defaults.size)
    for (i in slots.indices) stored.getOrNull(i)?.let { if (it !in slots) slots[i] = it }
    for (i in slots.indices) if (slots[i] == null) slots[i] = (listOf(defaults[i]) + defaults).first { it !in slots }
    return slots.map { it!! }
}

class SettingsRepository(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private inline fun <reified T : Enum<T>> named(value: Any?): T? = kotlin.enums.enumEntries<T>().firstOrNull { it.name == value }
    private inline fun <reified T : Enum<T>> Map<String, *>.read(key: String, default: T): T = named<T>(this[key]) ?: default

    private val state = MutableStateFlow(with(AppSettings()) {
        with(prefs.all) {
            AppSettings(read("theme", theme), read("blocks", blockStyle), read("fx", fxIntensity),
                read("haptics", haptics), read("audio", audio), read("lift", thumbLift),
                read("ghost", ghostPreview), read("hud", liveHud), read("tray", trayLayout),
                read("crystal_fx", crystalFx), read("word_fx", wordFx), read("sound_pack", soundPack),
                read("crystal_style", crystalStyle),
                settledShapes((this["gem_shapes"] as? String).orEmpty().split(',').map { named<GemShape>(it.trim()) }),
                read("word_tiles", wordTiles), read("surface", boardSurface), read("juice", juice), read("swap_hint", swapHint),
                read("dealing", dealing))
        }
    })
    val settings: StateFlow<AppSettings> = state.asStateFlow()

    @Synchronized fun update(change: (AppSettings) -> AppSettings) {
        val next = change(state.value).let { it.copy(gemShapes = settledShapes(it.gemShapes)) }
        if (next == state.value) return
        with(next) {
            prefs.edit().putString("theme", theme.name).putString("blocks", blockStyle.name)
                .putString("fx", fxIntensity.name).putString("haptics", haptics.name)
                .putString("audio", audio.name).putString("lift", thumbLift.name)
                .putString("ghost", ghostPreview.name).putString("hud", liveHud.name)
                .putString("tray", trayLayout.name).putString("crystal_fx", crystalFx.name)
                .putString("word_fx", wordFx.name).putString("sound_pack", soundPack.name)
                .putString("crystal_style", crystalStyle.name).putString("gem_shapes", gemShapes.joinToString(",") { it.name })
                .putString("word_tiles", wordTiles.name).putString("surface", boardSurface.name)
                .putString("juice", juice.name).putString("swap_hint", swapHint.name)
                .putString("dealing", dealing.name).apply()
        }
        state.value = next
    }
}
