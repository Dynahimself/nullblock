package dev.dyna.nullblock.audio

import android.media.SoundPool
import android.os.Vibrator
import dev.dyna.nullblock.data.AppSettings
import dev.dyna.nullblock.data.AudioVolume
import dev.dyna.nullblock.data.HapticLevel
import dev.dyna.nullblock.data.SettingsRepository
import dev.dyna.nullblock.data.SoundPack
import dev.dyna.nullblock.ui.pumpUntil
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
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

    private val app get() = RuntimeEnvironment.getApplication()
    private val scopes = mutableListOf<CoroutineScope>()

    @After fun stop() = scopes.forEach { it.cancel() }

    private fun each(check: (name: String, sfx: Sfx, pack: SoundPack) -> Unit) {
        for (pack in SoundPack.entries) for (sfx in Sfx.entries) check("$pack $sfx", sfx, pack)
    }

    private fun peak(pcm: ShortArray) = pcm.maxOf { abs(it.toInt()) }

    @Test fun everyClipOfEveryPackIsValidPcmThatStartsAndEndsInSilence() {
        assertEquals(52, Sfx.entries.size)
        assertEquals(listOf(Sfx.NEW_BEST, Sfx.UI_POP), Sfx.entries.takeLast(2))
        var clips = 0
        each { name, sfx, pack ->
            clips++
            val pcm = clip(sfx, pack)
            assertTrue(name, pcm.size in Synth.RATE / 100..Synth.RATE * 3 / 2)
            assertEquals(name, 0, pcm.first().toInt())
            assertTrue(name, abs(pcm.last().toInt()) < 8)
            assertTrue("$name opens with a step", (0..5).all { abs(pcm[it + 1] - pcm[it]) < 3500 })
            assertTrue("$name ends with a step", (pcm.size - 40 until pcm.size).all { abs(pcm[it].toInt()) < 400 })
            assertTrue("$name peaks at ${peak(pcm)}", peak(pcm) in 2500..30_000)
            assertTrue("$name has an offset", abs(pcm.average()) < 330)
            assertTrue("$name is nearly silent", sqrt(pcm.sumOf { it.toDouble() * it } / pcm.size) > 400)

            val wav = ByteBuffer.wrap(Synth.wav(sfx, pack)).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(name, 44 + pcm.size * 2, wav.capacity())
            assertEquals("RIFF", String(wav.array(), 0, 4))
            assertEquals("WAVEfmt ", String(wav.array(), 8, 8))
            assertEquals("data", String(wav.array(), 36, 4))
            assertEquals(wav.capacity() - 8, wav.getInt(4))
            assertEquals("PCM", 1, wav.getShort(20).toInt())
            assertEquals("mono", 1, wav.getShort(22).toInt())
            assertEquals(Synth.RATE, wav.getInt(24))
            assertEquals("bits", 16, wav.getShort(34).toInt())
            assertEquals(pcm.size * 2, wav.getInt(40))
            for (i in pcm.indices) if (pcm[i] != wav.getShort(44 + i * 2)) fail("$name sample $i")
        }
        assertEquals(208, clips)
        val all = SoundPack.entries.flatMap { pack -> Sfx.entries.map { clip(it, pack).toList() } }
        assertEquals("one clip per name and pack", 208, all.toSet().size)
        assertArrayEquals("Studio is the default", clip(Sfx.DROP, SoundPack.STUDIO), Synth.render(Sfx.DROP))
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

    private fun assertClimbs(what: String, notes: List<Double>, clip: (Int) -> ShortArray) {
        for (step in 1..8) {
            val pcm = clip(step)
            assertEquals("$what $step", step - 1, notes.indices.maxBy { tone(pcm, notes[it]) })
        }
    }

    @Test fun clearsClimbAPentatonicScaleWithTheStreak() {
        val notes = listOf(523.25, 587.33, 659.25, 783.99, 880.0, 1046.5, 1174.66, 1318.51)
        for (pack in SoundPack.entries) {
            // The felt piano plays the same scale an octave down.
            val root = if (pack == SoundPack.COZY) .5 else 1.0
            assertClimbs("$pack clear", notes.map { it * root }) { clip(Sfx.clear(it), pack) }
        }
        assertEquals(Sfx.CLEAR_1, Sfx.clear(0))
        assertEquals(Sfx.CLEAR_8, Sfx.clear(40))
    }

    @Test fun cascadesClimbTheirOwnGlassScale() {
        val notes = listOf(587.33, 659.25, 739.99, 880.0, 987.77, 1108.73, 1318.51, 1479.98)
        for (pack in SoundPack.entries) assertClimbs("$pack cascade", notes) { clip(Sfx.cascade(it), pack) }
        for (depth in 1..8) {
            val pcm = clip(Sfx.cascade(depth), SoundPack.STUDIO)
            // Marimba bars ring at 3.93 times the fundamental, glass rims at 2.76.
            assertTrue("depth $depth", tone(pcm, notes[depth - 1] * 2.756) > 4 * tone(pcm, notes[depth - 1] * 3.93))
        }
        assertEquals(Sfx.CRYSTAL_CASCADE_1, Sfx.cascade(0))
        assertEquals(Sfx.CRYSTAL_CASCADE_8, Sfx.cascade(40))
    }

    @Test fun wordsClimbTheirOwnHarpScale() {
        val notes = listOf(349.23, 392.0, 440.0, 523.25, 587.33, 698.46, 783.99, 880.0)
        for (pack in SoundPack.entries) assertClimbs("$pack word", notes) { clip(Sfx.wordFind(it), pack) }
        for (streak in 1..8) {
            val pcm = clip(Sfx.wordFind(streak), SoundPack.STUDIO)
            // A string's overtones are whole numbers. A marimba's 3.93 and a glass rim's 2.76 are not in it.
            assertTrue("streak $streak", tone(pcm, notes[streak - 1] * 3) > 4 * tone(pcm, notes[streak - 1] * 2.756))
            assertTrue("streak $streak", tone(pcm, notes[streak - 1] * 3) > 4 * tone(pcm, notes[streak - 1] * 3.93))
        }
        assertEquals(Sfx.WORD_FIND_1, Sfx.wordFind(0))
        assertEquals(Sfx.WORD_FIND_8, Sfx.wordFind(40))
        val words = Sfx.entries.filter { it.name.startsWith("WORD_") }
        assertEquals("tick, eight finds, a miss, a rune, a hint, a wave and the end", 14, words.size)
        // The one clip that repeats under the finger stays shorter and quieter than everything it leads to.
        for (pack in SoundPack.entries) {
            val tick = clip(Sfx.WORD_TICK, pack)
            for (sfx in words - Sfx.WORD_TICK) {
                val pcm = clip(sfx, pack)
                assertTrue("$pack $sfx", tick.size * 5 < pcm.size)
                assertTrue("$pack $sfx", loudest(tick) + 6 < loudest(pcm))
            }
        }
    }

    /** Plain RMS of the loudest 50 ms in dB. Knows nothing of the weighting that Synth levels with. */
    private fun loudest(pcm: ShortArray): Double {
        val window = Synth.RATE / 20
        var sum = 0.0
        var top = 0.0
        for (i in pcm.indices) {
            sum += (pcm[i] / 32768.0).pow(2)
            if (i >= window) sum -= (pcm[i - window] / 32768.0).pow(2)
            top = max(top, sum)
        }
        return 10 * log10(top / window)
    }

    @Test fun packsAreEquallyLoudAndNeverHarsh() {
        for (sfx in Sfx.entries) {
            val heard = SoundPack.entries.map { pack -> clip(sfx, pack).let { pcm -> Synth.loudness(DoubleArray(pcm.size) { pcm[it] / 32767.0 }) } }
            assertTrue("$sfx $heard", heard.max() - heard.min() < 1)
        }
        val mean = SoundPack.entries.map { pack -> Sfx.entries.map { loudest(clip(it, pack)) }.average() }
        assertTrue("$mean", mean.max() - mean.min() < 2)
        each { name, sfx, pack ->
            val bands = spectrum(clip(sfx, pack), 0, clip(sfx, pack).size)
            val sharp = (BANDS_FROM_5K until BANDS).sumOf { bands[it] * bands[it] } / bands.sumOf { it * it }
            assertTrue("$name puts ${sharp * 100}% above 5 kHz", sharp < .16)
        }
    }

    /** Amplitude in sixth-octave bands from 80 Hz over part of a clip. */
    private fun spectrum(pcm: ShortArray, from: Int, to: Int): DoubleArray {
        val length = min(to, pcm.size) - from
        val bands = DoubleArray(BANDS)
        if (length < 64) return bands
        val size = max(16_384, Integer.highestOneBit(length - 1) * 2)
        val re = DoubleArray(size)
        val im = DoubleArray(size)
        for (i in 0 until length) re[i] = pcm[from + i] * (.5 - .5 * cos(2 * PI * i / (length - 1)))
        fft(re, im)
        for (k in 1 until size / 2) {
            val band = kotlin.math.floor(6 * kotlin.math.log2(k.toDouble() * Synth.RATE / size / 80)).toInt()
            if (band in 0 until BANDS) bands[band] += re[k] * re[k] + im[k] * im[k]
        }
        return DoubleArray(BANDS) { sqrt(bands[it]) }
    }

    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        val shift = 32 - Integer.numberOfTrailingZeros(n)
        for (i in 0 until n) {
            val j = Integer.reverse(i) ushr shift
            if (j > i) {
                re[i] = re[j].also { re[j] = re[i] }
                im[i] = im[j].also { im[j] = im[i] }
            }
        }
        var half = 1
        while (half < n) {
            for (k in 0 until half) {
                val c = cos(PI * k / half)
                val s = -sin(PI * k / half)
                for (i in k until n step half * 2) {
                    val x = re[i + half] * c - im[i + half] * s
                    val y = re[i + half] * s + im[i + half] * c
                    re[i + half] = re[i] - x
                    im[i + half] = im[i] - y
                    re[i] += x
                    im[i] += y
                }
            }
            half *= 2
        }
    }

    /** How the spectrum evolves: five slices, short at the strike and long in the tail. */
    private fun fingerprint(pcm: ShortArray): List<DoubleArray> =
        listOf(.0, .02, .06, .14, .3, 1.5).map { (it * Synth.RATE).toInt() }.zipWithNext { a, b -> spectrum(pcm, a, b) }

    /** Best match over an octave of transposition either way. One instrument retuned scores close to 1. */
    private fun likeness(a: List<DoubleArray>, b: List<DoubleArray>): Double {
        val norm = sqrt(a.sumOf { s -> s.sumOf { it * it } } * b.sumOf { s -> s.sumOf { it * it } })
        return (-6..6).maxOf { shift ->
            a.indices.sumOf { s -> (0 until BANDS).sumOf { a[s][it] * (b[s].getOrNull(it + shift) ?: 0.0) } } / norm
        }
    }

    @Test fun packsAreDifferentInstrumentsAndNotOneRetuned() {
        val samples = listOf(Sfx.DROP, Sfx.CLEAR_4, Sfx.CRYSTAL_SWAP, Sfx.CRYSTAL_CASCADE_4, Sfx.WORD_FIND_4, Sfx.NEW_BEST, Sfx.UI_POP)
        val packs = SoundPack.entries
        for (sfx in samples) {
            val prints = packs.map { fingerprint(clip(sfx, it)) }
            var pairs = 0
            for (i in packs.indices) for (j in 0 until i) {
                pairs++
                val name = "$sfx ${packs[i]} and ${packs[j]}"
                val alike = likeness(prints[i], prints[j])
                assertTrue("$name sound $alike alike", alike < .93)
                val a = clip(sfx, packs[i])
                val b = clip(sfx, packs[j])
                fun power(pcm: ShortArray) = pcm.sumOf { it.toDouble() * it }
                val same = abs((0 until min(a.size, b.size)).sumOf { a[it].toDouble() * b[it] }) / sqrt(power(a) * power(b))
                assertTrue("$name share $same of a waveform", same < .85)
            }
            assertEquals(6, pairs)
        }
        // The yardstick itself: the same drop resampled a fourth up is recognised as the same instrument.
        val drop = clip(Sfx.DROP, SoundPack.STUDIO)
        val retuned = ShortArray(drop.size * 3 / 4) { drop[it * 4 / 3] }
        assertTrue(likeness(fingerprint(drop), fingerprint(retuned)) > .95)
    }

    @Test fun clipsAreWrittenOnceAndHalfWrittenOnesAreReplaced() {
        for (pack in SoundPack.entries) {
            val folder = SoundEngine.folder(temp.root, pack)
            assertEquals(File(temp.root, "sfx_v4/${pack.name.lowercase()}"), folder)
            val files = SoundEngine.prepare(folder, pack)
            assertEquals(Sfx.entries.map { "${it.name.lowercase()}.wav" }, files.map { it.name })
            assertEquals("no leftovers", Sfx.entries.size, folder.listFiles()!!.size)
            assertArrayEquals(Synth.wav(Sfx.CLEAR_3, pack), files[Sfx.CLEAR_3.ordinal].readBytes())
        }
        assertEquals(4, File(temp.root, "sfx_v4").listFiles()!!.size)
        val folder = SoundEngine.folder(temp.root, SoundPack.STUDIO)
        val files = SoundEngine.prepare(folder)
        val marker = ByteArray(100) { 7 }
        files[0].writeBytes(marker)
        files[1].writeBytes(ByteArray(0))
        SoundEngine.prepare(folder)
        assertArrayEquals("cached clip was rewritten", marker, files[0].readBytes())
        assertArrayEquals(Synth.wav(Sfx.entries[1]), files[1].readBytes())
    }

    @Test fun anInterruptedWriteLeavesOnlyWholeClips() {
        val folder = File(temp.root, "cut")
        var checks = 0
        try {
            SoundEngine.prepare(folder, SoundPack.RETRO) { if (++checks > 6) throw InterruptedException() }
            fail("kept going")
        } catch (_: InterruptedException) {
        }
        val written = folder.listFiles()!!
        assertEquals(5, written.size)
        for (file in written) assertEquals(file.name, file.length() - 8, ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).getInt(4).toLong())
        // A process killed halfway through a write leaves its scratch file, which the next run takes over.
        File(folder, "ui_pop.wav.tmp").writeBytes(ByteArray(10))
        assertEquals(52, SoundEngine.prepare(folder, SoundPack.RETRO).size)
        assertEquals(52, folder.listFiles()!!.size)
    }

    @Test fun soundIsASilentNoOpWithoutAnAudioStack() {
        val engine = SoundEngine(app, MutableStateFlow(AppSettings()), CoroutineScope(Dispatchers.Unconfined))
        repeat(2) {
            engine.start()
            Sfx.entries.forEach(engine::play)
            engine.pause()
            engine.release()
        }
        assertFalse(File(app.cacheDir, "sfx_v4").exists())
        assertEquals(listOf(0f, .25f, .58f, 1f), AudioVolume.entries.map { it.gain })
    }

    /** An engine with a real pool behind Robolectric's shadow. Clips only finish loading when told to. */
    private inner class Rig(audio: AudioVolume, dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate) {
        val settings = MutableStateFlow(AppSettings(audio = audio))
        val engine = SoundEngine(app, settings, CoroutineScope(dispatcher).also { scopes += it }, enabled = true)
        val pool get() = ReflectionHelpers.getField<SoundPool?>(engine, "pool")
        val loading get() = ReflectionHelpers.getField<kotlinx.coroutines.Job?>(engine, "loading")
        val waiting get() = ReflectionHelpers.getField<Sfx?>(engine, "preview")
        val streams get() = ReflectionHelpers.getField<IntArray>(engine, "streams")
        val ready get() = ReflectionHelpers.getField<BooleanArray>(engine, "ready")

        fun path(sfx: Sfx, pack: SoundPack) = File(SoundEngine.folder(app.cacheDir, pack), "${sfx.name.lowercase()}.wav").path
        fun await(old: SoundPool? = null): SoundPool {
            pumpUntil("sound pool") { pool != null && pool !== old }
            return pool!!
        }
        fun loaded(sfx: Sfx, pack: SoundPack) = shadowOf(pool!!).notifyPathLoaded(path(sfx, pack), true)
        fun plays(sfx: Sfx, pack: SoundPack, from: SoundPool = pool!!) = shadowOf(from).getPathPlaybacks(path(sfx, pack)).size
        /** What the settings screen does on a tap. */
        fun tap(pack: SoundPack) {
            settings.value = settings.value.copy(soundPack = pack)
            engine.preview(Sfx.CLEAR_3)
        }
    }

    @Test fun mutedStartupEnableMuteAndStop() {
        val rig = Rig(AudioVolume.OFF)
        val engine = rig.engine
        val stale = listOf("sfx_v1", "sfx_v2", "sfx_v3").map { File(app.cacheDir, it).apply { mkdirs() } }
        for (folder in stale) File(folder, "drop.wav").writeBytes(ByteArray(100))
        engine.start()
        rig.tap(SoundPack.COZY)
        rig.tap(SoundPack.STUDIO)
        assertNull(rig.loading)
        assertNull(rig.pool)
        assertNull("a muted tap is not saved for later", rig.waiting)
        assertFalse(File(app.cacheDir, "sfx_v4").exists())
        assertTrue("a muted launch leaves the disk alone", stale.all { it.exists() })
        rig.settings.value = AppSettings(audio = AudioVolume.LOW)
        engine.preview(Sfx.CLEAR_3)
        val sounds = shadowOf(rig.await())
        for (folder in stale) assertFalse("the ${folder.name} cache is cleaned up", folder.exists())
        val path = rig.path(Sfx.CLEAR_3, SoundPack.STUDIO)
        assertEquals(File(app.cacheDir, "sfx_v4/studio/clear_3.wav").path, path)
        sounds.notifyPathLoaded(path, true)
        assertTrue(sounds.wasPathPlayed(path))
        assertTrue(rig.streams.any { it != 0 })
        rig.settings.value = AppSettings(audio = AudioVolume.OFF)
        assertTrue(rig.streams.all { it == 0 })
        sounds.clearPlayed()
        engine.play(Sfx.CLEAR_3)
        assertFalse(sounds.wasPathPlayed(path))
        rig.settings.value = AppSettings(audio = AudioVolume.HIGH)
        engine.play(Sfx.CLEAR_3)
        assertTrue(sounds.wasPathPlayed(path))
        engine.pause()
        assertTrue(rig.streams.all { it == 0 })
        sounds.clearPlayed()
        engine.play(Sfx.CLEAR_3)
        assertFalse(sounds.wasPathPlayed(path))
        engine.release()
        assertNull(rig.pool)
    }

    /** On Main the observer runs after the tap is over, on Main.immediate in the middle of it. Both must work. */
    @Test fun aTappedPackAnswersWithItsOwnSample() {
        for (dispatcher in listOf(Dispatchers.Main, Dispatchers.Main.immediate)) {
            val rig = Rig(AudioVolume.MEDIUM, dispatcher)
            rig.engine.start()
            val studio = rig.await()
            rig.loaded(Sfx.CLEAR_3, SoundPack.STUDIO)
            rig.engine.play(Sfx.CLEAR_3)
            assertEquals(1, rig.plays(Sfx.CLEAR_3, SoundPack.STUDIO))

            rig.tap(SoundPack.COZY)
            assertEquals("the old pack never answers", 1, rig.plays(Sfx.CLEAR_3, SoundPack.STUDIO, studio))
            val cozy = rig.await(studio)
            assertEquals(Sfx.CLEAR_3, rig.waiting)
            assertTrue("nothing is ready in a new pool", rig.ready.none { it })
            rig.loaded(Sfx.DROP, SoundPack.COZY)
            assertEquals(0, rig.plays(Sfx.CLEAR_3, SoundPack.COZY))
            rig.loaded(Sfx.CLEAR_3, SoundPack.COZY)
            assertEquals(1, rig.plays(Sfx.CLEAR_3, SoundPack.COZY))
            assertNull(rig.waiting)

            // Tapping the pack that is already loaded answers at once, from the same pool.
            rig.tap(SoundPack.COZY)
            assertEquals(2, rig.plays(Sfx.CLEAR_3, SoundPack.COZY))
            assertSame(cozy, rig.pool)
            rig.engine.release()
        }
    }

    @Test fun rapidTapsSettleOnTheLastPack() {
        for (dispatcher in listOf(Dispatchers.Main, Dispatchers.Main.immediate)) {
            val rig = Rig(AudioVolume.MEDIUM, dispatcher)
            rig.engine.start()
            // Still loading the first pack, and then each one after it.
            val jobs = mutableListOf(rig.loading!!)
            for (pack in listOf(SoundPack.ARCADE, SoundPack.COZY, SoundPack.ARCADE, SoundPack.RETRO)) {
                rig.tap(pack)
                shadowOf(android.os.Looper.getMainLooper()).idle()
                jobs += rig.loading!!
            }
            assertTrue("superseded loads are cancelled", jobs.dropLast(1).all { it.isCancelled })
            rig.await()
            assertEquals(Sfx.CLEAR_3, rig.waiting)
            rig.loaded(Sfx.CLEAR_3, SoundPack.RETRO)
            assertEquals(1, rig.plays(Sfx.CLEAR_3, SoundPack.RETRO))
            for (pack in SoundPack.entries) {
                val left = SoundEngine.folder(app.cacheDir, pack).listFiles().orEmpty()
                assertTrue("$pack", left.none { it.name.endsWith(".tmp") })
            }
            rig.engine.release()
        }
    }

    @Test fun volumeAndPackChangesInAnyOrder() {
        for (dispatcher in listOf(Dispatchers.Main, Dispatchers.Main.immediate)) {
            val rig = Rig(AudioVolume.MEDIUM, dispatcher)
            fun idle() = shadowOf(android.os.Looper.getMainLooper()).idle()
            fun volume(audio: AudioVolume) {
                rig.settings.value = rig.settings.value.copy(audio = audio)
                rig.engine.preview(Sfx.CLEAR_3)
            }
            rig.engine.start()
            // Muted while loading: nothing arrives later, and a sample asked for before it is forgotten.
            rig.engine.preview(Sfx.CLEAR_3)
            volume(AudioVolume.OFF)
            idle()
            assertNull(rig.waiting)
            Thread.sleep(50)
            idle()
            assertNull("a cancelled load never builds a pool", rig.pool)
            volume(AudioVolume.LOW)
            val studio = rig.await()
            rig.loaded(Sfx.CLEAR_3, SoundPack.STUDIO)
            assertEquals(1, rig.plays(Sfx.CLEAR_3, SoundPack.STUDIO))
            // Off and on again keeps the pool, and the sample answers from it.
            volume(AudioVolume.OFF)
            idle()
            volume(AudioVolume.HIGH)
            idle()
            assertSame(studio, rig.pool)
            assertEquals(2, rig.plays(Sfx.CLEAR_3, SoundPack.STUDIO))
            // A pack chosen in silence loads nothing until the sound is back.
            volume(AudioVolume.OFF)
            idle()
            rig.tap(SoundPack.ARCADE)
            idle()
            assertNull(rig.pool)
            assertNull(rig.loading)
            volume(AudioVolume.MEDIUM)
            rig.await()
            rig.loaded(Sfx.CLEAR_3, SoundPack.ARCADE)
            assertEquals(1, rig.plays(Sfx.CLEAR_3, SoundPack.ARCADE))
            // A pack chosen while the app is hidden is picked up on return.
            rig.engine.pause()
            rig.settings.value = rig.settings.value.copy(soundPack = SoundPack.COZY)
            val hidden = rig.pool
            rig.engine.start()
            rig.await(hidden)
            rig.loaded(Sfx.DROP, SoundPack.COZY)
            assertEquals("nothing is played unasked", 0, rig.plays(Sfx.DROP, SoundPack.COZY))
            rig.engine.release()
            assertNull(rig.pool)
            assertTrue(rig.ready.none { it } && rig.streams.all { it == 0 })
        }
    }

    @Test fun theChosenPackIsRemembered() {
        assertEquals(SoundPack.STUDIO, SettingsRepository(app).settings.value.soundPack)
        for (pack in SoundPack.entries.reversed()) {
            SettingsRepository(app).update { it.copy(soundPack = pack) }
            assertEquals(pack, SettingsRepository(app).settings.value.soundPack)
        }
        val prefs = app.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
        assertEquals("STUDIO", prefs.getString("sound_pack", null))
        prefs.edit().putString("sound_pack", "THEREMIN").commit()
        assertEquals(SoundPack.STUDIO, SettingsRepository(app).settings.value.soundPack)
    }

    @Test fun hapticsFollowTheirLevel() {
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

    private companion object {
        const val BANDS = 42
        /** 80 Hz * 2^(36 / 6) = 5120 Hz. */
        const val BANDS_FROM_5K = 36
        private val rendered = HashMap<Pair<Sfx, SoundPack>, ShortArray>()
        fun clip(sfx: Sfx, pack: SoundPack): ShortArray = rendered.getOrPut(sfx to pack) { Synth.render(sfx, pack) }
    }
}
