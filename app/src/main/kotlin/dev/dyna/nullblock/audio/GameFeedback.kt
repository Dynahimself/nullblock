package dev.dyna.nullblock.audio

/** The one seam between game events and the device's speaker and motor. */
interface GameFeedback {
    fun play(sfx: Sfx)
    fun play(haptic: Haptic)
    fun preview(sfx: Sfx) = play(sfx)
}

class DeviceFeedback(private val sound: SoundEngine, private val haptics: HapticEngine) : GameFeedback {
    override fun preview(sfx: Sfx) = sound.preview(sfx)
    override fun play(sfx: Sfx) = sound.play(sfx)
    override fun play(haptic: Haptic) = haptics.play(haptic)
}
