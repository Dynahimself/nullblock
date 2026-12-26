package dev.dyna.nullblock.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Build
import android.util.Log
import dev.dyna.nullblock.data.AppSettings
import dev.dyna.nullblock.data.AudioVolume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal val isRobolectric = Build.FINGERPRINT.contains("robolectric", ignoreCase = true)

val AudioVolume.gain: Float get() = when (this) {
    AudioVolume.OFF -> 0f
    AudioVolume.LOW -> .25f
    AudioVolume.MEDIUM -> .58f
    AudioVolume.HIGH -> 1f
}

/**
 * Clips are synthesized once per install into the cache and decoded by SoundPool, so
 * playing costs no DSP. Main-thread confined except for the synthesis and file writes.
 * Without an audio stack every call is a no-op.
 */
class SoundEngine(
    context: Context,
    private val settings: StateFlow<AppSettings>,
    private val scope: CoroutineScope,
    private val enabled: Boolean = !isRobolectric
) {
    private val cache = context.applicationContext.cacheDir
    /** Renamed whenever a clip changes, so an upgrade never plays stale or missing sounds. */
    private val folder = File(cache, "sfx_v3")
    private val clips = IntArray(Sfx.entries.size)
    private val ready = BooleanArray(Sfx.entries.size)
    private val streams = IntArray(STREAMS)
    private var next = 0
    private var pool: SoundPool? = null
    private var loading: Job? = null
    private var audible = false

    private var observing: Job? = null
    private var preview: Sfx? = null

    /** Observe changes only while started. An OFF launch never touches the audio stack. */
    fun start() {
        if (!enabled || observing?.isActive == true) return
        observing = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            settings.map { it.audio != AudioVolume.OFF }.distinctUntilChanged().collect { on ->
                if (on) enable() else silence()
            }
        }
    }

    private fun enable() {
        audible = true
        if (pool != null || loading?.isActive == true) return
        loading = scope.launch {
            try {
                val files = withContext(Dispatchers.Default) {
                    // A rapid OFF/ON may overlap the last atomic file rename.
                    synchronized(folder) {
                        for (old in listOf("sfx_v1", "sfx_v2")) File(cache, old).deleteRecursively()
                        prepare(folder) { ensureActive() }
                    }
                }
                if (!audible || settings.value.audio == AudioVolume.OFF) return@launch
                val created = SoundPool.Builder().setMaxStreams(STREAMS).setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build()
                pool = created
                created.setOnLoadCompleteListener { _, id, status ->
                    val i = clips.indexOf(id)
                    if (created === pool && status == 0 && i >= 0) {
                        ready[i] = true
                        preview?.takeIf { it.ordinal == i }?.let {
                            preview = null
                            play(it)
                        }
                    }
                }
                files.forEachIndexed { i, file -> clips[i] = created.load(file.path, 1) }
            } catch (ex: java.io.IOException) {
                Log.w("NullBlock", "Sound unavailable: cache is not writable", ex)
            }
        }
    }

    /** Preserve the settings sample on first enable. Never queue stale gameplay sounds. */
    fun preview(sfx: Sfx) {
        if (observing == null || settings.value.audio == AudioVolume.OFF) return
        if (ready[sfx.ordinal]) play(sfx) else preview = sfx
    }

    fun play(sfx: Sfx) {
        val gain = settings.value.audio.gain
        val target = pool ?: return
        if (gain == 0f || !audible || !ready[sfx.ordinal]) return
        val priority = if (sfx == Sfx.GRID_TICK || sfx == Sfx.WORD_TICK) 0 else 1
        val stream = target.play(clips[sfx.ordinal], gain, gain, priority, 0, 1f)
        if (stream != 0) {
            streams[next] = stream
            next = (next + 1) % STREAMS
        }
    }

    /** Silences and frees every voice so the mixer can sleep while the app is hidden. */
    fun pause() {
        observing?.cancel()
        observing = null
        silence()
    }

    private fun silence() {
        audible = false
        preview = null
        loading?.cancel()
        loading = null
        val target = pool ?: return
        target.autoPause()
        for (i in streams.indices) {
            if (streams[i] != 0) target.stop(streams[i])
            streams[i] = 0
        }
    }

    fun release() {
        pause()
        pool?.release()
        pool = null
        ready.fill(false)
        clips.fill(0)
        streams.fill(0)
    }

    internal companion object {
        const val STREAMS = 6

        /** Writes missing clips through a rename, so a killed process never leaves half a file. */
        fun prepare(folder: File, checkActive: () -> Unit = {}): List<File> {
            checkActive()
            folder.mkdirs()
            return Sfx.entries.map { sfx ->
                checkActive()
                File(folder, "${sfx.name.lowercase()}.wav").also { file ->
                    if (file.length() > 44) return@also
                    val partial = File(folder, "${file.name}.tmp")
                    partial.writeBytes(Synth.wav(sfx))
                    if (!partial.renameTo(file)) throw java.io.IOException("Cannot create $file")
                }
            }
        }
    }
}
