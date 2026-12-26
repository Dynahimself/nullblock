package dev.dyna.nullblock.audio

import android.media.SoundPool
import android.os.Vibrator
import dev.dyna.nullblock.data.AppSettings
import dev.dyna.nullblock.data.AudioVolume
import dev.dyna.nullblock.data.HapticLevel
import dev.dyna.nullblock.ui.pumpUntil
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AudioTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun everyClipIsValidPcmThatStartsAndEndsInSilence() {
        for (sfx in Sfx.entries) {
            val pcm = Synth.render(sfx)
            val name = sfx.name
            assertTrue(name, pcm.size in Synth.RATE / 100..Synth.RATE * 3 / 2)
            assertEquals(name, 0, pcm.first().toInt())
            assertTrue(name, abs(pcm.last().toInt()) < 8)
            assertTrue("$name opens with a step", (0..5).all { abs(pcm[it + 1] - pcm[it]) < 3500 })
            assertTrue(name, pcm.maxOf { abs(it.toInt()) } in 4000..30_000)

            val wav = ByteBuffer.wrap(Synth.wav(sfx)).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(name, 44 + pcm.size * 2, wav.capacity())
            assertEquals("RIFF", String(wav.array(), 0, 4))
            assertEquals("WAVEfmt ", String(wav.array(), 8, 8))
            assertEquals(wav.capacity() - 8, wav.getInt(4))
            assertEquals("mono", 1, wav.getShort(22).toInt())
            assertEquals(Synth.RATE, wav.getInt(24))
            assertEquals("bits", 16, wav.getShort(34).toInt())
            assertEquals(pcm.size * 2, wav.getInt(40))
            assertEquals(pcm[pcm.size / 3], wav.getShort(44 + pcm.size / 3 * 2))
        }
    }

    /** Strength of one frequency in a clip. */
    private fun tone(pcm: ShortArray, hz: Double): Double {
        var re = 0.0
        var im = 0.0
        for (i in pcm.indices) {
            re += pcm[i] * cos(2 * PI * hz * i / Synth.RATE)
            im += pcm[i] * sin(2 * PI * hz * i / Synth.RATE)
        }
        return hypot(re, im)
    }

    @Test fun clearsClimbAPentatonicScaleWithTheStreak() {
        val notes = listOf(523.25, 587.33, 659.25, 783.99, 880.0, 1046.5, 1174.66, 1318.51)
        for (step in 1..8) {
            val pcm = Synth.render(Sfx.clear(step))
            assertEquals("step $step", step - 1, notes.indices.maxBy { tone(pcm, notes[it]) })
        }
        assertEquals(Sfx.CLEAR_1, Sfx.clear(0))
        assertEquals(Sfx.CLEAR_8, Sfx.clear(40))
    }

    @Test fun cascadesClimbTheirOwnGlassScale() {
        val notes = listOf(587.33, 659.25, 739.99, 880.0, 987.77, 1108.73, 1318.51, 1479.98)
        for (depth in 1..8) {
            val pcm = Synth.render(Sfx.cascade(depth))
            assertEquals("depth $depth", depth - 1, notes.indices.maxBy { tone(pcm, notes[it]) })
            // Marimba bars ring at 3.93 times the fundamental, glass rims at 2.76.
            assertTrue("depth $depth", tone(pcm, notes[depth - 1] * 2.756) > 4 * tone(pcm, notes[depth - 1] * 3.93))
        }
        assertEquals(Sfx.CRYSTAL_CASCADE_1, Sfx.cascade(0))
        assertEquals(Sfx.CRYSTAL_CASCADE_8, Sfx.cascade(40))
        assertEquals("one clip per name", Sfx.entries.size, Sfx.entries.map { Synth.render(it).toList() }.toSet().size)
    }

    @Test fun wordsClimbTheirOwnHarpScale() {
        val notes = listOf(349.23, 392.0, 440.0, 523.25, 587.33, 698.46, 783.99, 880.0)
        for (streak in 1..8) {
            val pcm = Synth.render(Sfx.wordFind(streak))
            assertEquals("streak $streak", streak - 1, notes.indices.maxBy { tone(pcm, notes[it]) })
            // A string's overtones are whole numbers. A marimba's 3.93 and a glass rim's 2.76 are not in it.
            assertTrue("streak $streak", tone(pcm, notes[streak - 1] * 3) > 4 * tone(pcm, notes[streak - 1] * 2.756))
            assertTrue("streak $streak", tone(pcm, notes[streak - 1] * 3) > 4 * tone(pcm, notes[streak - 1] * 3.93))
        }
        assertEquals(Sfx.WORD_FIND_1, Sfx.wordFind(0))
        assertEquals(Sfx.WORD_FIND_8, Sfx.wordFind(40))
        val words = Sfx.entries.filter { it.name.startsWith("WORD_") }
        assertEquals("tick, eight finds, a miss, a rune, a hint, a wave and the end", 14, words.size)
        // The one clip that repeats under the finger stays shorter and quieter than everything it leads to.
        val tick = Synth.render(Sfx.WORD_TICK)
        for (sfx in words - Sfx.WORD_TICK) {
            val pcm = Synth.render(sfx)
            assertTrue(sfx.name, tick.size * 5 < pcm.size)
            assertTrue(sfx.name, tick.maxOf { abs(it.toInt()) } * 2 < pcm.maxOf { abs(it.toInt()) })
        }
    }

    @Test fun clipsAreWrittenOnceAndHalfWrittenOnesAreReplaced() {
        val folder = File(temp.root, "sfx_v3")
        val files = SoundEngine.prepare(folder)
        assertEquals(Sfx.entries.size, files.size)
        assertEquals("no leftovers", Sfx.entries.size, folder.listFiles()!!.size)
        val marker = ByteArray(100) { 7 }
        files[0].writeBytes(marker)
        files[1].writeBytes(ByteArray(0))
        SoundEngine.prepare(folder)
        assertArrayEquals("cached clip was rewritten", marker, files[0].readBytes())
        assertArrayEquals(Synth.wav(Sfx.entries[1]), files[1].readBytes())
    }

    @Test fun soundIsASilentNoOpWithoutAnAudioStack() {
        val app = RuntimeEnvironment.getApplication()
        val engine = SoundEngine(app, MutableStateFlow(AppSettings()), CoroutineScope(Dispatchers.Unconfined))
        repeat(2) {
            engine.start()
            Sfx.entries.forEach(engine::play)
            engine.pause()
            engine.release()
        }
        assertFalse(File(app.cacheDir, "sfx_v3").exists())
        assertEquals(listOf(0f, .25f, .58f, 1f), AudioVolume.entries.map { it.gain })
    }

    @Test fun mutedStartupEnableMuteAndStop() {
        val app = RuntimeEnvironment.getApplication()
        val settings = MutableStateFlow(AppSettings(audio = AudioVolume.OFF))
        val engine = SoundEngine(app, settings, CoroutineScope(Dispatchers.Main.immediate), enabled = true)
        fun pool() = ReflectionHelpers.getField<SoundPool?>(engine, "pool")
        fun streams() = ReflectionHelpers.getField<IntArray>(engine, "streams")
        engine.start()
        assertNull(ReflectionHelpers.getField<Any?>(engine, "loading"))
        assertNull(pool())
        assertFalse(File(app.cacheDir, "sfx_v3").exists())
        val stale = listOf("sfx_v1", "sfx_v2").map { File(app.cacheDir, it).apply { mkdirs() } }
        for (folder in stale) File(folder, "drop.wav").writeBytes(ByteArray(100))
        settings.value = AppSettings(audio = AudioVolume.LOW)
        engine.preview(Sfx.CLEAR_3)
        pumpUntil("sound pool") { pool() != null }
        val path = File(app.cacheDir, "sfx_v3/clear_3.wav").path
        for (folder in stale) assertFalse("the ${folder.name} cache is cleaned up", folder.exists())
        val sounds = shadowOf(pool()!!)
        sounds.notifyPathLoaded(path, true)
        assertTrue(sounds.wasPathPlayed(path))
        assertTrue(streams().any { it != 0 })
        settings.value = AppSettings(audio = AudioVolume.OFF)
        assertTrue(streams().all { it == 0 })
        sounds.clearPlayed()
        engine.play(Sfx.CLEAR_3)
        assertFalse(sounds.wasPathPlayed(path))
        settings.value = AppSettings(audio = AudioVolume.HIGH)
        engine.play(Sfx.CLEAR_3)
        assertTrue(sounds.wasPathPlayed(path))
        engine.pause()
        assertTrue(streams().all { it == 0 })
        sounds.clearPlayed()
        engine.play(Sfx.CLEAR_3)
        assertFalse(sounds.wasPathPlayed(path))
        engine.release()
        assertNull(pool())
    }

    @Test fun hapticsFollowTheirLevel() {
        val app = RuntimeEnvironment.getApplication()
        @Suppress("DEPRECATION") val motor = shadowOf(app.getSystemService(Vibrator::class.java))
        val settings = MutableStateFlow(AppSettings(haptics = HapticLevel.OFF))
        motor.setHasVibrator(false)
        HapticEngine(app, settings).also { silent -> Haptic.entries.forEach(silent::play) }
        motor.setHasVibrator(true)
        val engine = HapticEngine(app, settings)
        Haptic.entries.forEach(engine::play)
        assertFalse(motor.isVibrating)
        for (level in listOf(HapticLevel.SUBTLE, HapticLevel.STRONG)) {
            settings.value = AppSettings(haptics = level)
            Haptic.entries.forEach(engine::play)
            assertTrue(motor.isVibrating)
            engine.cancel()
        }
    }
}
