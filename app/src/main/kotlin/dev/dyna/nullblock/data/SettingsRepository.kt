package dev.dyna.nullblock.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AppTheme { CATPPUCCIN_MOCHA, AMOLED_BLACK, NORD_SLATE, HIGH_CONTRAST }
enum class BlockStyle { BEVEL_TACTILE, MINIMAL_FLAT, NEON_WIRE }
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
    val wordFx: WordFxDensity = WordFxDensity.RICH
)

class SettingsRepository(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private inline fun <reified T : Enum<T>> Map<String, *>.read(key: String, default: T): T {
        val value = this[key] ?: return default
        return kotlin.enums.enumEntries<T>().firstOrNull { it.name == value } ?: default
    }

    private val state = MutableStateFlow(with(AppSettings()) {
        with(prefs.all) {
            AppSettings(read("theme", theme), read("blocks", blockStyle), read("fx", fxIntensity),
                read("haptics", haptics), read("audio", audio), read("lift", thumbLift),
                read("ghost", ghostPreview), read("hud", liveHud), read("tray", trayLayout),
                read("crystal_fx", crystalFx), read("word_fx", wordFx))
        }
    })
    val settings: StateFlow<AppSettings> = state.asStateFlow()

    @Synchronized fun update(change: (AppSettings) -> AppSettings) {
        val next = change(state.value)
        if (next == state.value) return
        with(next) {
            prefs.edit().putString("theme", theme.name).putString("blocks", blockStyle.name)
                .putString("fx", fxIntensity.name).putString("haptics", haptics.name)
                .putString("audio", audio.name).putString("lift", thumbLift.name)
                .putString("ghost", ghostPreview.name).putString("hud", liveHud.name)
                .putString("tray", trayLayout.name).putString("crystal_fx", crystalFx.name)
                .putString("word_fx", wordFx.name).apply()
        }
        state.value = next
    }
}
