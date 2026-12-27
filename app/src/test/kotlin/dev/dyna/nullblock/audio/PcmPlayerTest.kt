package dev.dyna.nullblock.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.SoundPool
import android.media.audiofx.LoudnessEnhancer
import android.os.Looper
import dev.dyna.nullblock.Host
import dev.dyna.nullblock.data.AppSettings
import dev.dyna.nullblock.data.AudioVolume
import dev.dyna.nullblock.data.SoundPack
import dev.dyna.nullblock.ui.pumpUntil
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioTrack
import org.robolectric.util.ReflectionHelpers

/** The desktop's way to make a sound: samples straight to the mixer, and no codec anywhere. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PcmPlayerTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val scopes = mutableListOf<CoroutineScope>()
    private val players = mutableListOf<PcmPlayer>()
    private var now = 10_000L

    @After fun stop() {
        for (player in players) player.release()
        scopes.forEach { it.cancel() }
    }

    private class FakeVoice(private val log: MutableList<String>, val name: Int) : Voice {
        var dead = false
        var released = 0
        val played = mutableListOf<Pair<Int, Float>>()
        override fun play(pcm: ByteArray, gain: Float): Boolean {
            check(released == 0) { "played after its release" }
            if (dead) return false
            played += pcm[0].toInt() to gain
            log += "$name plays ${pcm[0]}"
            return true
        }
        override fun stop() {
            log += "$name stops"
        }
        override fun release() {
            released++
        }
    }

    /** Clip [i] starts with the byte i and lasts [ms]. */
    private fun clip(i: Int, ms: Int) = ByteArray(Synth.RATE * 2 * ms / 1000).also { it[0] = i.toByte() }

    private inner class Rig(clips: Int = 8, ms: Int = 500, lift: Lift? = null, private val fail: () -> Boolean = { false }) {
        val log = mutableListOf<String>()
        val voices = mutableListOf<FakeVoice>()
        val player = PcmPlayer(Array(clips) { clip(it, ms) }, lift, clock = { now }) {
            if (fail()) throw UnsupportedOperationException("no track")
            FakeVoice(log, voices.size).also { voices += it }
        }.also { players += it }
        fun idle() = shadowOf(player.looper).idle()
        fun play(clip: Int, priority: Int = 1, gain: Float = .58f) {
            player.play(clip, gain, priority)
            idle()
        }
    }

    @Test fun aFreeVoiceIsReusedAndNoMoreThanSixAreEverOpen() {
        val rig = Rig()
        assertEquals("nothing is opened before the first sound", 0, rig.voices.size)
        repeat(50) {
            rig.play(it % 8)
            now += 700
        }
        assertEquals("one at a time needs one", 1, rig.voices.size)
        assertEquals(50, rig.voices[0].played.size)
        assertEquals(3 to .58f, rig.voices[0].played[3])
        repeat(400) {
            rig.play(it % 8)
            now += 13
        }
        assertEquals(SoundEngine.STREAMS, rig.voices.size)
        assertEquals("every sound that mattered was heard", 450, rig.voices.sumOf { it.played.size })
        assertTrue(rig.voices.all { it.released == 0 })
    }

    @Test fun aFullHouseGivesUpItsOldestAndNeverARewardForATick() {
        val rig = Rig()
        repeat(6) {
            rig.play(it)
            now += 5
        }
        rig.log.clear()
        rig.play(7, priority = 0)
        assertEquals("a tick waits for nobody and is dropped", emptyList<String>(), rig.log)
        rig.play(6)
        assertEquals(listOf("0 plays 6"), rig.log)
        rig.play(6)
        assertEquals("1 plays 6", rig.log.last())
        // Ticks go first when a reward needs room.
        now += 2000
        rig.play(7, priority = 0)
        repeat(5) { rig.play(it) }
        rig.log.clear()
        rig.play(5)
        assertEquals(listOf("0 plays 5"), rig.log)
    }

    @Test fun silenceForgetsWhatWasAskedForAndStopsWhatPlays() {
        val rig = Rig()
        rig.play(0)
        rig.play(1)
        rig.log.clear()
        // Asked for, and hushed before the sound thread got to it.
        shadowOf(rig.player.looper).pause()
        rig.player.play(2, 1f, 1)
        rig.player.silence()
        rig.idle()
        shadowOf(rig.player.looper).unPause()
        assertEquals(listOf("0 stops", "1 stops"), rig.log)
        rig.play(3)
        assertEquals("the voices are free again", listOf("0 stops", "1 stops", "0 plays 3"), rig.log)
        assertEquals(2, rig.voices.size)
    }

    @Test fun aDeadTrackIsReplacedOnceAndADeadServerIsLeftAlone() {
        var dead = false
        val rig = Rig { dead }
        rig.play(0)
        rig.voices[0].dead = true
        now += 1000
        rig.play(1)
        assertEquals("a new voice takes over at once", 2, rig.voices.size)
        assertEquals(1, rig.voices[0].released)
        assertEquals(1, rig.voices[1].played.single().first)
        // The server is gone for good: no crash, and no storm of attempts.
        rig.voices[1].dead = true
        dead = true
        now += 1000
        repeat(20) { rig.play(2) }
        assertEquals(1, rig.voices[1].released)
        assertEquals(2, rig.voices.size)
        // Coming back to the app is a reason to look again.
        dead = false
        rig.play(3)
        assertEquals(2, rig.voices.size)
        rig.player.silence()
        rig.play(3)
        assertEquals(3, rig.voices.size)
        assertEquals(3, rig.voices[2].played.single().first)
    }

    @Test fun releaseFreesEveryTrackAndEndsTheThread() {
        val lift = FakeLift()
        val rig = Rig(lift = lift)
        repeat(6) { rig.play(it) }
        val thread = rig.player.looper.thread
        assertEquals("sound", thread.name)
        assertTrue(thread.isAlive)
        rig.player.release()
        thread.join(5000)
        assertFalse("the thread outlived its player", thread.isAlive)
        assertTrue(rig.voices.all { it.released == 1 })
        assertEquals(1, lift.released)
    }

    private class FakeLift : Lift {
        var tuned = 0
        var full = false
        var rested = 0
        var released = 0
        override fun tune(full: Boolean) {
            tuned++
            this.full = full
        }
        override fun rest() {
            rested++
        }
        override fun release() {
            released++
        }
    }

    @Test fun theVolumeIsLookedAtOnceASecondAndOnlyWhileThingsPlay() {
        val lift = FakeLift()
        val rig = Rig(ms = 40, lift = lift)
        assertEquals(0, lift.tuned)
        repeat(100) {
            rig.play(it % 8)
            now += 50
        }
        assertEquals("five seconds of sound", 5, lift.tuned)
        rig.player.silence()
        rig.idle()
        assertEquals(1, lift.rested)
        rig.play(0)
        assertEquals("the first sound after a silence", 6, lift.tuned)
    }

    @Test fun aNewVolumeSettingIsHeardFromItsFirstSound() {
        val lift = FakeLift()
        val rig = Rig(ms = 40, lift = lift)
        for ((gain, full) in listOf(.25f to false, 1f to true, 1f to true, .58f to false, .25f to false, 1f to true)) {
            rig.play(0, gain = gain)
            now += 50
            assertEquals("at $gain", full, lift.full)
        }
        assertEquals("only a change that matters asks early", 4, lift.tuned)
    }

    // The real track, as far as Robolectric has one

    @Test fun aRealTrackGetsTheClipAndSilenceWhereALongerOneWas() {
        val written = mutableListOf<ByteArray>()
        val listener = ShadowAudioTrack.OnAudioDataWrittenListener { _, data, _ -> written += data }
        ShadowAudioTrack.addAudioDataListener(listener)
        try {
            val voice = TrackVoice(1000, 7)
            val track = ReflectionHelpers.getField<AudioTrack>(voice, "track")
            voice.stop()
            val long = ByteArray(1000) { 5 }
            val short = ByteArray(400) { 9 }
            assertTrue(voice.play(long, 1f))
            assertTrue(voice.play(short, .25f))
            assertTrue(voice.play(short, .25f))
            assertEquals(listOf(1000, 1000, 400), written.map { it.size })
            assertArrayEquals(long, written[0])
            assertArrayEquals(short + ByteArray(600), written[1])
            assertArrayEquals(short, written[2])
            assertEquals(AudioTrack.PLAYSTATE_PLAYING, track.playState)
            assertEquals(Synth.RATE, track.sampleRate)
            assertEquals(1, track.channelCount)
            assertEquals(AudioFormat.ENCODING_PCM_16BIT, track.audioFormat)
            voice.stop()
            assertEquals(AudioTrack.PLAYSTATE_STOPPED, track.playState)
            voice.release()
            assertEquals(AudioTrack.STATE_UNINITIALIZED, track.state)
        } finally {
            ShadowAudioTrack.removeAudioDataListener(listener)
        }
        assertEquals(AudioAttributes.USAGE_GAME, SoundEngine.attributes().usage)
    }

    // Which way a device goes

    @Test fun onlyComputersGoAroundTheCodecs() {
        val phone = listOf("google", "Google", "shiba", "shiba", "Pixel 8")
        val container = listOf("waydroid", "Waydroid", "waydroid_x86_64", "lineage_waydroid_x86_64", "WayDroid x86_64 Device")
        assertFalse(Host.isWaydroid(phone))
        assertFalse(Host.isWaydroid(listOf(null, "", "samsung")))
        for (name in container) assertTrue(name, Host.isWaydroid(phone + name))
        assertFalse(Host.isX86(listOf("arm64-v8a", "armeabi-v7a")))
        assertFalse(Host.isX86(emptyList()))
        assertTrue(Host.isX86(listOf("x86_64", "arm64-v8a")))
        assertTrue(Host.isX86(listOf("x86")))
    }

    private inner class Engine(audio: AudioVolume, direct: Boolean = true) {
        val made = mutableListOf<Array<ByteArray>>()
        val log = mutableListOf<String>()
        val voices = mutableListOf<FakeVoice>()
        val settings = MutableStateFlow(AppSettings(audio = audio))
        val engine = SoundEngine(app, settings, CoroutineScope(Dispatchers.Main.immediate).also { scopes += it }, enabled = true, direct = direct,
            player = { clips ->
                made += clips
                PcmPlayer(clips, clock = { now }) { FakeVoice(log, voices.size).also { voice -> voices += voice } }.also { players += it }
            })
        val pool get() = ReflectionHelpers.getField<SoundPool?>(engine, "pool")
        val pcm get() = ReflectionHelpers.getField<PcmPlayer?>(engine, "pcm")
        val heard get() = voices.sumOf { it.played.size }
        fun idle() {
            shadowOf(Looper.getMainLooper()).idle()
            pcm?.let { shadowOf(it.looper).idle() }
        }
        fun await(old: PcmPlayer? = null): PcmPlayer {
            pumpUntil("the clips") { pcm != null && pcm !== old }
            return pcm!!
        }
    }

    @Test fun aDesktopNeverBuildsASoundPoolWhateverThePlayerDoes() {
        val rig = Engine(AudioVolume.MEDIUM)
        rig.engine.start()
        rig.engine.play(Sfx.DROP)
        rig.await()
        rig.idle()
        assertEquals("nothing asked for too early is played late", 0, rig.heard)
        val studio = rig.made.single()
        assertEquals(Sfx.entries.size, studio.size)
        for (sfx in Sfx.entries) {
            val wav = Synth.wav(sfx, SoundPack.STUDIO)
            assertArrayEquals("$sfx", wav.copyOfRange(44, wav.size), studio[sfx.ordinal])
        }
        for (sfx in Sfx.entries) {
            rig.engine.play(sfx)
            rig.idle()
            now += 2000
        }
        assertEquals("every clip is there from the start", Sfx.entries.size, rig.heard)
        // Every pack, tapped in the settings, answers with a sample of its own.
        for (pack in SoundPack.entries.drop(1) + SoundPack.STUDIO) {
            val old = rig.pcm!!
            val thread = old.looper.thread
            rig.settings.value = rig.settings.value.copy(soundPack = pack)
            rig.engine.preview(Sfx.CLEAR_3)
            val before = rig.heard
            rig.await(old)
            rig.idle()
            assertEquals("$pack", before + 1, rig.heard)
            assertNull("$pack", rig.pool)
            thread.join(5000)
            assertFalse("$pack left its predecessor's thread behind", thread.isAlive)
        }
        val live = rig.voices.count { it.released == 0 }
        assertTrue("$live tracks open", live <= SoundEngine.STREAMS)
        rig.settings.value = rig.settings.value.copy(audio = AudioVolume.OFF)
        rig.idle()
        assertTrue("stops" in rig.log.last())
        val muted = rig.heard
        rig.engine.play(Sfx.DROP)
        rig.idle()
        assertEquals(muted, rig.heard)
        rig.settings.value = rig.settings.value.copy(audio = AudioVolume.HIGH)
        rig.engine.preview(Sfx.CLEAR_3)
        rig.idle()
        assertEquals(1f, rig.voices.flatMap { it.played }.last().second)
        // Hidden, back again, and gone.
        rig.engine.pause()
        rig.idle()
        rig.engine.play(Sfx.DROP)
        rig.idle()
        assertEquals(muted + 1, rig.heard)
        rig.engine.start()
        rig.engine.play(Sfx.DROP)
        rig.idle()
        assertEquals(muted + 2, rig.heard)
        val thread = rig.pcm!!.looper.thread
        rig.engine.release()
        thread.join(5000)
        assertFalse(thread.isAlive)
        assertNull(rig.pcm)
        assertNull(rig.pool)
        assertTrue(rig.voices.all { it.released == 1 })
    }

    @Test fun aPhoneStillUsesItsSoundPool() {
        val rig = Engine(AudioVolume.MEDIUM, direct = false)
        rig.engine.start()
        pumpUntil("sound pool") { rig.pool != null }
        assertNull(rig.pcm)
        assertTrue(rig.made.isEmpty())
        rig.engine.release()
        assertFalse("this test runs on neither", Host.isWaydroid)
    }

    // Loudness

    @Test fun theGainTakesBackWhatAndroidTookAndNoMore() {
        assertEquals("full volume needs none", 0, SessionGain.makeUp(0f))
        assertEquals("5 of 15", 3230, SessionGain.makeUp(-32.3f), 1)
        assertEquals("3 of 15 on a headset stays 4 dB down", 3600, SessionGain.makeUp(-40f))
        assertEquals("as far down as it goes", 3600, SessionGain.makeUp(-58f))
        for (mute in listOf(-96f, -758f, Float.NEGATIVE_INFINITY, Float.NaN)) assertEquals("muted at $mute", 0, SessionGain.makeUp(mute))
        assertEquals("never a cut", 0, SessionGain.makeUp(3f))
        assertEquals("HIGH asks for more", 3300, SessionGain.makeUp(-30f, full = true))
        assertEquals("within the same limit", 3600, SessionGain.makeUp(-35f, full = true))
        assertEquals("and never out of a mute", 0, SessionGain.makeUp(-96f, full = true))
    }

    /**
     * What Android's LoudnessEnhancer makes of [pcm] on a device turned down by [down] dB: the gain, and then its compressor
     * (AOSP media/libeffects/loudness, knee at -10 dB for any gain over 5, ratio 7, 1 ms up and 15 ms down).
     */
    private fun enhanced(pcm: DoubleArray, down: Float, millibels: Int): DoubleArray {
        val amp = 10.0.pow((down + millibels / 100.0) / 20) * Short.MAX_VALUE
        val knee = ln(10.0) / 20 * (if (millibels > 1398) -10 else -8) + ln(32767.0)
        val attack = exp(-1 / (.001 * Synth.RATE))
        val release = exp(-1 / (.015 * Synth.RATE))
        var state = 0.0
        return DoubleArray(pcm.size) {
            val x = pcm[it] * amp
            val cv = max(ln(max(abs(x), .032767)) - knee, 0.0) * (1 / 7.0 - 1)
            val pace = if (cv <= state) attack else release
            state = pace * state + (1 - pace) * cv
            (x * exp(state) / Short.MAX_VALUE).coerceIn(-1.0, 1.0)
        }
    }

    /** The compressor takes some of every dB back, so what is gained is measured and not assumed. */
    @Test fun highIsLouderOnADesktopAndStillClean() {
        fun clip(sfx: Sfx, pack: SoundPack): DoubleArray {
            val wav = ByteBuffer.wrap(Synth.wav(sfx, pack)).order(ByteOrder.LITTLE_ENDIAN)
            return DoubleArray((wav.capacity() - 44) / 2) { wav.getShort(44 + it * 2) / 32768.0 }
        }
        val won = mutableListOf<Double>()
        val kept = mutableListOf<Double>()
        var flat = 0
        var samples = 0
        for (pack in SoundPack.entries) for (sfx in Sfx.entries) {
            val pcm = clip(sfx, pack)
            val before = enhanced(pcm, -33f, SessionGain.makeUp(-33f))
            val after = enhanced(pcm, -33f, SessionGain.makeUp(-33f, full = true))
            won += Synth.loudness(after) - Synth.loudness(before)
            kept += Synth.loudness(after) - Synth.loudness(pcm)
            flat += after.count { abs(it) >= 1.0 }
            samples += after.size
        }
        println("AUDIT loudness of ${won.size} clips at 5 of 15: HIGH gains %.1f to %.1f dB, %.1f on average, and is %.1f to %.1f dB, %.1f on average, above the clip itself; $flat of $samples samples clipped"
            .format(won.min(), won.max(), won.average(), kept.min(), kept.max(), kept.average()))
        assertTrue("every clip gets louder", won.min() > .3)
        assertTrue("$flat samples clipped", flat < samples / 1000)
    }

    private fun assertEquals(what: String, wanted: Int, got: Int, within: Int) = assertTrue("$what: $got", got in wanted - within..wanted + within)

    private val audio get() = app.getSystemService(AudioManager::class.java)

    /** Session 0 is everybody's sound, and -1 is no session. An effect belongs on neither. */
    @Test fun theEffectOnlyEverHangsOnAPrivateSession() {
        for (session in listOf(0, -1, Int.MIN_VALUE)) assertNull("$session", SessionGain.of(audio, session) { error("built on $it") })
        assertNotNull(SessionGain.of(audio, 1) { error("built before it is needed") })
    }

    @Test fun theEffectFollowsTheVolumeAndChangesNoVolumeItself() {
        val sessions = mutableListOf<Int>()
        val gain = SessionGain.of(audio, 42) {
            sessions += it
            LoudnessEnhancer(it)
        }!!
        val most = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, most, 0)
        gain.tune(false)
        assertEquals("nothing to make up for", emptyList<Int>(), sessions)
        for (index in listOf(most / 3, most / 5, most)) {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, index, 0)
            gain.tune(index == most / 5)
            assertEquals(index, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        }
        assertEquals("one effect for every volume", listOf(42), sessions)
        gain.rest()
        gain.release()
        gain.release()
    }

    @Test fun anImageWithoutTheEffectStillPlays() {
        var tries = 0
        val gain = SessionGain.of(audio, 42) {
            tries++
            throw UnsupportedOperationException("no such effect")
        }!!
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) / 3, 0)
        val rig = Rig(lift = gain)
        repeat(10) {
            rig.play(1)
            now += 1100
        }
        assertEquals("asked once and never again", 1, tries)
        assertEquals(10, rig.voices.single().played.size)
    }

    /** Even an effect that fails while it is being tuned, rested and released costs only itself. */
    @Test fun noEffectCanTakeTheSoundThreadDown() {
        val rig = Rig(lift = object : Lift {
            override fun tune(full: Boolean) = throw IllegalStateException("tune")
            override fun rest() = throw IllegalStateException("rest")
            override fun release() = throw IllegalStateException("release")
        })
        rig.play(1)
        rig.player.silence()
        rig.play(2)
        assertEquals(listOf(1, 2), rig.voices.single().played.map { it.first })
        val thread = rig.player.looper.thread
        rig.player.release()
        thread.join(5000)
        assertFalse(thread.isAlive)
        assertEquals(1, rig.voices.single().released)
    }
}
