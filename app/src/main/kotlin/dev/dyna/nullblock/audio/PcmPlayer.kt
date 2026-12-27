package dev.dyna.nullblock.audio

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Message
import android.os.Process
import android.os.SystemClock
import android.util.Log
import dev.dyna.nullblock.Host
import java.io.File

/** One reusable channel to the mixer. Clips are bare 16-bit samples. False from [play] means that it is dead and has to be replaced. */
internal interface Voice {
    fun play(pcm: ByteArray, gain: Float): Boolean
    fun stop()
    fun release()
}

/**
 * Plays clips from memory, straight into the mixer. SoundPool sends even a plain WAV through a media codec, and
 * looking for one crashes the whole process inside Waydroid. Nothing here opens an extractor or a codec.
 *
 * At most [voices] sound at once. A new clip takes a free voice, or the oldest of those that matter no more than
 * it does. All of it happens on one thread that sleeps until it is asked for something: a clip that has
 * been started needs no more help, and silence costs nothing. [play] allocates nothing.
 */
class PcmPlayer internal constructor(private val clips: Array<ByteArray>, private val lift: Lift? = null,
    voices: Int = SoundEngine.STREAMS, private val clock: () -> Long = SystemClock::uptimeMillis,
    private val open: (bytes: Int) -> Voice) {
    private val longest = clips.maxOf { it.size }
    private val channels = arrayOfNulls<Voice>(voices)
    private val startedAt = LongArray(voices)
    private val endsAt = LongArray(voices)
    private val priorities = IntArray(voices)
    private var tunedAt = -TUNE_MS
    private var tunedFull = false
    /** No track could be had at all. Asking again for every tick would only cost time. */
    private var broken = false
    private val thread = HandlerThread("sound", Process.THREAD_PRIORITY_AUDIO).apply { start() }
    private val handler = object : Handler(thread.looper) {
        override fun handleMessage(message: Message) {
            when (message.what) {
                PLAY -> start(message.arg1 and 0xffff, message.arg1 ushr 16, Float.fromBits(message.arg2))
                SILENCE -> hush()
                RELEASE -> {
                    for (i in channels.indices) drop(i)
                    attempt { lift?.release() }
                    thread.quit()
                }
            }
        }
    }
    internal val looper: Looper get() = thread.looper

    fun play(clip: Int, gain: Float, priority: Int) {
        handler.sendMessage(handler.obtainMessage(PLAY, clip or (priority shl 16), gain.toRawBits()))
    }

    /** Whatever was asked for and has not been heard yet is forgotten too. */
    fun silence() {
        handler.removeMessages(PLAY)
        handler.sendEmptyMessage(SILENCE)
    }

    /** The player is of no use afterwards. Its tracks and its thread are gone a moment later. */
    fun release() {
        handler.removeMessages(PLAY)
        handler.sendEmptyMessage(RELEASE)
    }

    private fun start(clip: Int, priority: Int, gain: Float) {
        if (broken) return
        val now = clock()
        val i = pick(now, priority)
        if (i < 0) return
        val full = gain >= 1f
        if (lift != null && (now - tunedAt >= TUNE_MS || full != tunedFull)) {
            tunedAt = now
            tunedFull = full
            attempt { lift.tune(full) }
        }
        // A track dies with the audio server. One new one is worth a try, and it is the last.
        for (attempt in 0..1) {
            val voice = channels[i] ?: attempt { open(longest) }.also { channels[i] = it }
            if (voice == null) {
                broken = true
                return
            }
            if (attempt { voice.play(clips[clip], gain) } == true) {
                startedAt[i] = now
                endsAt[i] = now + clips[clip].size * 1000L / (Synth.RATE * 2) + TAIL_MS
                priorities[i] = priority
                return
            }
            drop(i)
        }
    }

    private fun pick(now: Long, priority: Int): Int {
        var oldest = -1
        for (i in channels.indices) {
            if (now >= endsAt[i]) return i
            if (priorities[i] <= priority && (oldest < 0 || priorities[i] < priorities[oldest] ||
                    priorities[i] == priorities[oldest] && startedAt[i] < startedAt[oldest])) oldest = i
        }
        return oldest
    }

    private fun hush() {
        for (i in channels.indices) {
            attempt { channels[i]?.stop() }
            endsAt[i] = 0L
        }
        attempt { lift?.rest() }
        tunedAt = -TUNE_MS
        broken = false
    }

    private fun drop(i: Int) {
        val voice = channels[i] ?: return
        channels[i] = null
        endsAt[i] = 0L
        attempt { voice.release() }
    }

    /** Sound is never worth a crash, whatever state the audio server is in. */
    private inline fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (ex: RuntimeException) {
        Log.w("NullBlock", "Sound channel failed", ex)
        null
    }

    companion object {
        private const val PLAY = 1
        private const val SILENCE = 2
        private const val RELEASE = 3
        /** The mixer runs a little behind this clock. */
        private const val TAIL_MS = 60L
        /** How long a change of the system volume may go unnoticed while sounds play. Nobody looks while none do. */
        private const val TUNE_MS = 1000L

        /** All voices share one private session, which is what an effect hangs on. Without one they play as they are. */
        fun open(context: Context, clips: Array<ByteArray>): PcmPlayer {
            val audio = context.getSystemService(AudioManager::class.java)
            val session = audio.generateAudioSessionId()
            return PcmPlayer(clips, if (Host.isWaydroid) SessionGain.of(audio, session) else null) {
                TrackVoice(it, if (session > 0) session else AudioManager.AUDIO_SESSION_ID_GENERATE)
            }
        }

        /**
         * The samples of one of [Synth]'s own WAV files: all that follows a header of 44 bytes. They are written
         * in the byte order of every processor that Android runs on.
         */
        internal fun read(file: File): ByteArray = file.readBytes().let { it.copyOfRange(44, it.size and 1.inv()) }
    }
}

/** A static track: the mixer reads a clip out of shared memory by itself, with no buffer to keep filled. */
internal class TrackVoice(bytes: Int, session: Int) : Voice {
    private val track = AudioTrack.Builder().setAudioAttributes(SoundEngine.attributes()).setTransferMode(AudioTrack.MODE_STATIC)
        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(Synth.RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setBufferSizeInBytes(bytes).setSessionId(session).build()
    private val sheet = ByteArray(bytes)
    private var written = 0

    override fun play(pcm: ByteArray, gain: Float): Boolean {
        stop()
        pcm.copyInto(sheet)
        // What a longer clip left behind this one has to go.
        if (written > pcm.size) sheet.fill(0, pcm.size, written)
        val length = maxOf(written, pcm.size)
        written = pcm.size
        if (track.write(sheet, 0, length) != length) return false
        track.setVolume(gain)
        track.play()
        return track.playState == AudioTrack.PLAYSTATE_PLAYING
    }

    /** Also takes the track back to its first sample. Before the first clip there is nothing to stop. */
    override fun stop() {
        if (track.state == AudioTrack.STATE_INITIALIZED) track.stop()
    }

    override fun release() = track.release()
}
