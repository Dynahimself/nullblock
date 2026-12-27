package dev.dyna.nullblock.data

import android.content.Context
import dev.dyna.nullblock.engine.BlockDealing
import dev.dyna.nullblock.ui.settings.MotionPreset
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Settings outlive the process, a renamed option and a mangled file. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    /** A new process reading what the last one left. */
    private fun reopened() = SettingsRepository(context).settings.value

    @Before fun clean() {
        prefs.edit().clear().commit()
    }

    @Test fun defaultsKeepTheLookPlayersKnow() = with(reopened()) {
        assertEquals(AppSettings(), this)
        assertEquals(AppTheme.CATPPUCCIN_MOCHA, theme)
        assertEquals(BlockStyle.BEVEL_TACTILE, blockStyle)
        assertEquals(CrystalStyle.FACETED, crystalStyle)
        assertEquals(listOf(GemShape.DIAMOND, GemShape.HEX, GemShape.TEARDROP, GemShape.OCTAGON, GemShape.PRISM_BAR, GemShape.STAR), gemShapes)
        assertEquals(WordTileStyle.CLEAN_INK, wordTiles)
        assertEquals(BoardSurface.RECESSED, boardSurface)
        assertEquals(SoundPack.STUDIO, soundPack)
        assertEquals(JuiceLevel.LIVELY, juice)
        assertEquals(SwapHint.OFF, swapHint)
        assertEquals(BlockDealing.WEIGHTED, dealing)
    }

    private fun <T : Enum<T>> roundTrips(key: String, options: List<T>, write: (AppSettings, T) -> AppSettings, read: (AppSettings) -> T) {
        for (option in options) {
            SettingsRepository(context).update { write(it, option) }
            assertEquals(option, read(reopened()))
            // The default is written too, unless nothing was ever changed.
            prefs.getString(key, null)?.let { assertEquals(option.name, it) }
        }
        for (broken in listOf("", "NOT_AN_OPTION", options.last().name.lowercase())) {
            prefs.edit().putString(key, broken).commit()
            assertEquals("$key = \"$broken\"", read(AppSettings()), read(reopened()))
        }
        // Another type under the same key must not crash the start either.
        prefs.edit().putInt(key, 3).commit()
        assertEquals(read(AppSettings()), read(reopened()))
        prefs.edit().clear().commit()
    }

    @Test fun everyNewChoiceRoundTripsAndFallsBack() {
        roundTrips("theme", AppTheme.entries, { s, v -> s.copy(theme = v) }) { it.theme }
        roundTrips("blocks", BlockStyle.entries, { s, v -> s.copy(blockStyle = v) }) { it.blockStyle }
        roundTrips("crystal_style", CrystalStyle.entries, { s, v -> s.copy(crystalStyle = v) }) { it.crystalStyle }
        roundTrips("word_tiles", WordTileStyle.entries, { s, v -> s.copy(wordTiles = v) }) { it.wordTiles }
        roundTrips("surface", BoardSurface.entries, { s, v -> s.copy(boardSurface = v) }) { it.boardSurface }
        roundTrips("sound_pack", SoundPack.entries, { s, v -> s.copy(soundPack = v) }) { it.soundPack }
        roundTrips("juice", JuiceLevel.entries, { s, v -> s.copy(juice = v) }) { it.juice }
        roundTrips("swap_hint", SwapHint.entries, { s, v -> s.copy(swapHint = v) }) { it.swapHint }
        roundTrips("dealing", BlockDealing.entries, { s, v -> s.copy(dealing = v) }) { it.dealing }
    }

    /** What a player of 4.2 has on the phone. The new level and the presets are offers, and take nothing over. */
    @Test fun anUpdateKeepsEveryDialWhereItWas() {
        val old = listOf(
            Triple("CALM", "MINIMAL", "OFF") to MotionPreset.STILL,
            Triple("LIVELY", "FULL", "RICH") to MotionPreset.LIVELY,
            Triple("JUICY", "FULL", "HYPER") to null,
            Triple("CALM", "FULL", "RICH") to null)
        for ((dials, preset) in old) {
            prefs.edit().clear().putString("juice", dials.first).putString("fx", dials.second).putString("crystal_fx", dials.third)
                .putString("word_fx", dials.third).commit()
            with(reopened()) {
                assertEquals(listOf(dials.first, dials.second, dials.third, dials.third), listOf(juice.name, fxIntensity.name, crystalFx.name, wordFx.name))
                assertEquals("$dials", preset, MotionPreset.of(this))
            }
        }
        assertEquals("nothing saved is nothing changed", MotionPreset.LIVELY, MotionPreset.of(AppSettings()))
    }

    @Test fun aPresetTurnsItsFourDialsAndNoOther() {
        val mine = AppSettings(theme = AppTheme.NORD_SLATE, swapHint = SwapHint.CALM_15S, soundPack = SoundPack.COZY, blockStyle = BlockStyle.NEON_WIRE)
        for (preset in MotionPreset.entries) {
            val s = preset.on(mine)
            assertEquals(preset, MotionPreset.of(s))
            assertEquals(mine, s.copy(juice = mine.juice, fxIntensity = mine.fxIntensity, crystalFx = mine.crystalFx, wordFx = mine.wordFx))
            SettingsRepository(context).update { s }
            assertEquals("$preset survives the process", s, reopened())
            assertNull("$preset, one dial off", MotionPreset.of(s.copy(juice = JuiceLevel.JUICY)))
        }
        assertEquals(listOf("CALM", "LIVELY", "JUICY", "ARCADE"), JuiceLevel.entries.map { it.name })
    }

    @Test fun oneBrokenKeyLeavesTheRestAlone() {
        SettingsRepository(context).update { it.copy(theme = AppTheme.SAKURA_CREAM, juice = JuiceLevel.JUICY, wordTiles = WordTileStyle.WOOD_TILES) }
        prefs.edit().putString("juice", "FIZZY").commit()
        with(reopened()) {
            assertEquals(JuiceLevel.LIVELY, juice)
            assertEquals(AppTheme.SAKURA_CREAM, theme)
            assertEquals(WordTileStyle.WOOD_TILES, wordTiles)
        }
    }

    @Test fun gemShapesRoundTrip() {
        for (preset in GemPreset.entries) {
            SettingsRepository(context).update { it.copy(gemShapes = preset.shapes) }
            assertEquals(preset.shapes, reopened().gemShapes)
        }
        val mixed = listOf(GemShape.PAW, GemShape.SHIELD, GemShape.HEX, GemShape.SPARKLE, GemShape.CROWN, GemShape.CUSHION)
        SettingsRepository(context).update { it.copy(gemShapes = mixed) }
        assertEquals(mixed, reopened().gemShapes)
    }

    @Test fun everyPresetHasSixDifferentShapes() {
        for (preset in GemPreset.entries) {
            assertEquals("$preset", 6, preset.shapes.size)
            assertEquals("$preset", 6, preset.shapes.toSet().size)
        }
        assertEquals(16, GemShape.entries.size)
        assertEquals("four presets, four sets", 4, GemPreset.entries.map { it.shapes }.toSet().size)
    }

    @Test fun takingAnotherGemsShapeTradesTheTwo() {
        val start = AppSettings()
        // Free: only that slot changes.
        assertEquals(start.gemShapes.toMutableList().also { it[2] = GemShape.HEART }, start.withGemShape(2, GemShape.HEART).gemShapes)
        // Taken: the two trade, and nothing else moves.
        assertEquals(listOf(GemShape.STAR, GemShape.HEX, GemShape.TEARDROP, GemShape.OCTAGON, GemShape.PRISM_BAR, GemShape.DIAMOND),
            start.withGemShape(0, GemShape.STAR).gemShapes)
        // Its own: nothing to do.
        assertEquals(start, start.withGemShape(3, GemShape.OCTAGON))
        assertEquals(start, start.withGemShape(6, GemShape.HEART))
        assertEquals(start, start.withGemShape(-1, GemShape.HEART))
        // However long someone plays with it, six gems stay six shapes.
        var s = start
        for (i in 0 until 400) {
            val shape = GemShape.entries[i * 7 % 16]
            s = s.withGemShape(i * 5 % 6, shape)
            assertEquals(shape, s.gemShapes[i * 5 % 6])
            assertEquals(6, s.gemShapes.toSet().size)
        }
    }

    private fun stored(shapes: String): List<GemShape> {
        prefs.edit().putString("gem_shapes", shapes).commit()
        return reopened().gemShapes
    }

    @Test fun brokenGemShapesHealToSixDifferentOnes() {
        val classic = GemPreset.CLASSIC.shapes
        for (nonsense in listOf("", ",", ",,,,,,,,", "???", "diamond,hex", "ROCK,PAPER,SCISSORS")) assertEquals(nonsense, classic, stored(nonsense))
        // What can be read stays where it was, and the holes take their defaults.
        assertEquals(listOf(GemShape.PAW, GemShape.HEX, GemShape.HEART, GemShape.OCTAGON, GemShape.PRISM_BAR, GemShape.STAR), stored("PAW, ??? ,HEART"))
        // The first of two twins keeps the shape.
        assertEquals(listOf(GemShape.PAW, GemShape.HEX, GemShape.TEARDROP, GemShape.OCTAGON, GemShape.PRISM_BAR, GemShape.STAR), stored("PAW,PAW,PAW,PAW,PAW,PAW"))
        // A hole whose default is worn elsewhere takes a free one.
        with(stored("HEX,NOPE,DIAMOND,STAR,PAW")) {
            assertEquals(listOf(GemShape.HEX, GemShape.DIAMOND, GemShape.STAR, GemShape.PAW), listOf(this[0], this[2], this[3], this[4]))
            assertEquals(6, toSet().size)
        }
        // More than six is cut to six.
        assertEquals(GemShape.entries.take(6), stored(GemShape.entries.joinToString(",") { it.name }))
        prefs.edit().remove("gem_shapes").putInt("gem_shapes", 4).commit()
        assertEquals(classic, reopened().gemShapes)
    }

    @Test fun anInvalidSetNeverReachesTheGame() {
        val repository = SettingsRepository(context)
        repository.update { it.copy(gemShapes = listOf(GemShape.PAW, GemShape.PAW)) }
        val now = repository.settings.value.gemShapes
        assertEquals(6, now.size)
        assertEquals(6, now.toSet().size)
        assertEquals(GemShape.PAW, now[0])
        assertEquals(now, reopened().gemShapes)
    }
}
