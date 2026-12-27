package dev.dyna.nullblock.audio

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.util.Log

/** Something to do about the volume of one player's own sounds. */
internal interface Lift {
    /** Fits it to the volume of the moment. Cheap enough to ask for once a second. [full] is the app's own loudest setting. */
    fun tune(full: Boolean)
    /** Nothing plays any more. */
    fun rest()
    fun release()
}

/**
 * Takes back what Android's media volume takes off, from the sounds of this app alone.
 *
 * A container has a media volume that nobody ever chose: it starts at 5 of 15, which is 32 dB down, or at 3 of 15 on a
 * headset, which is 40. The volume that its owner does set is the one of the computer, and it comes after. So the
 * app asks how far down Android has turned it and adds that much again, up to [MOST]. The effect hears the sound after
 * Android's volume and works in floating point, so at full make-up the mixer gets the clips as they were made. The
 * loudest setting asks for [EXTRA] more, since the clips are mixed for a phone in the hand and not for speakers across a desk.
 * The effect's own compressor holds the peaks. Muting still mutes, and no volume anywhere is changed.
 */
internal class SessionGain private constructor(private val audio: AudioManager, private val session: Int,
    private val build: (session: Int) -> LoudnessEnhancer) : Lift {
    private var effect: LoudnessEnhancer? = null
    private var millibels = 0
    private var broken = false

    override fun tune(full: Boolean) {
        if (broken || Build.VERSION.SDK_INT < 28) return
        try {
            // Every output for media has the same curve, so any of them will do to ask.
            set(makeUp(audio.getStreamVolumeDb(AudioManager.STREAM_MUSIC, audio.getStreamVolume(AudioManager.STREAM_MUSIC),
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER), full))
        } catch (ex: RuntimeException) {
            // An image without the effect plays as quietly as it did before.
            Log.w("NullBlock", "No make-up gain", ex)
            broken = true
            try {
                release()
            } catch (again: RuntimeException) {
                Log.w("NullBlock", "The effect would not even close", again)
            }
        }
    }

    private fun set(wanted: Int) {
        if (wanted == millibels) return
        val target = effect ?: build(session).also { effect = it }
        target.setTargetGain(wanted)
        target.enabled = wanted > 0
        millibels = wanted
    }

    override fun rest() {
        if (millibels == 0) return
        effect?.enabled = false
        millibels = 0
    }

    override fun release() {
        val old = effect
        effect = null
        millibels = 0
        old?.release()
    }

    companion object {
        /** In dB. Enough for any volume a container starts with. Turning it down further than that is somebody's wish. */
        const val MOST = 36f
        /** What the loudest setting adds, in dB. It shares the room under [MOST]. */
        const val EXTRA = 3f
        /** Nothing real is as quiet as this. It is how Android says mute. */
        private const val MUTE = -80f

        /**
         * The gain for a private [session]. Zero is not one: it means the mix of the whole device, and an effect there
         * would change every other app. A negative one is how Android says that it has none to give.
         */
        fun of(audio: AudioManager, session: Int, build: (session: Int) -> LoudnessEnhancer = ::LoudnessEnhancer): SessionGain? =
            if (session > 0) SessionGain(audio, session, build) else null

        /** The gain in millibels for a media volume of [decibels]. */
        fun makeUp(decibels: Float, full: Boolean = false): Int = if (decibels.isNaN() || decibels <= MUTE) 0
            else ((if (full) EXTRA else 0f) - decibels).coerceIn(0f, MOST).times(100).toInt()
    }
}
