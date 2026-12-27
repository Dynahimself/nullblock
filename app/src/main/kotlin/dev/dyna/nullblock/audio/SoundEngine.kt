package dev.dyna.nullblock.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Build
import android.util.Log
import dev.dyna.nullblock.Host
import dev.dyna.nullblock.data.AppSettings
import dev.dyna.nullblock.data.AudioVolume
import dev.dyna.nullblock.data.SoundPack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
 * Clips are synthesized once per pack into the cache and decoded by SoundPool, so playing costs
 * no DSP. Main-thread confined except for the synthesis and file writes.
 * Without an audio stack every call is a no-op.
 *
 * With [direct] the same clips go to a [PcmPlayer], and SoundPool and its codecs are never touched.
 */
class SoundEngine(
    context: Context,
    private val settings: StateFlow<AppSettings>,
    private val scope: CoroutineScope,
    private val enabled: Boolean = !isRobolectric,
    private val direct: Boolean = Host.isDesktop,
    private val player: (Array<ByteArray>) -> PcmPlayer = { PcmPlayer.open(context.applicationContext, it) }
) {
    private val cache = context.applicationContext.cacheDir
    private val clips = IntArray(Sfx.entries.size)
    private val ready = BooleanArray(Sfx.entries.size)
    private val streams = IntArray(STREAMS)
    private var next = 0
    /** One of these two holds the clips once they are loaded, and never both. */
    private var pool: SoundPool? = null
    private var pcm: PcmPlayer? = null
    private val loaded get() = pool != null || pcm != null
    private var loading: Job? = null
    /** The pack behind [pool] or [pcm], or behind [loading] until there is one. */
    private var pack: SoundPack? = null
    private var audible = false

    private var observing: Job? = null
    /** A settings sample that waits for its clip. It outlives a pack switch, but not silence. */
    private var preview: Sfx? = null
    /** One writer at a time: a cancelled load may still be finishing its last clip. */
    private val writing = Mutex()

    /** Observe changes only while started. An OFF launch never touches the audio stack. */
    fun start() {
        if (!enabled || observing?.isActive == true) return
        observing = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            settings.map { (it.audio != AudioVolume.OFF) to it.soundPack }.distinctUntilChanged()
                .collect { (on, chosen) ->
                    if (!on) silence()
                    if (pack != chosen) unload()
                    if (on) enable(chosen)
                }
        }
    }

    private fun enable(chosen: SoundPack) {
        audible = true
        pack = chosen
        if (loaded) playPreview()
        if (loaded || loading?.isActive == true) return
        loading = scope.launch {
            try {
                val files = writing.withLock {
                    withContext(Dispatchers.Default) {
                        for (old in LEGACY) File(cache, old).deleteRecursively()
                        val folder = folder(cache, chosen)
                        // The first launch of a pack is all synthesis, so a few cores share it. The scope
                        // waits for every writer, even when cancelled, before the next load may start.
                        coroutineScope {
                            for (writer in 0 until WRITERS) launch {
                                for (i in writer until Sfx.entries.size step WRITERS) {
                                    ensureActive()
                                    write(folder, chosen, Sfx.entries[i])
                                }
                            }
                        }
                        prepare(folder, chosen) { ensureActive() }
                    }
                }
                if (direct) hold(withContext(Dispatchers.Default) { Array(files.size) { PcmPlayer.read(files[it]) } }) else load(files)
            } catch (ex: java.io.IOException) {
                preview = null
                Log.w("NullBlock", "Sound unavailable: cache is not writable", ex)
            }
        }
    }

    private fun hold(clips: Array<ByteArray>) {
        pcm = player(clips)
        ready.fill(true)
        playPreview()
    }

    private fun load(files: List<File>) {
        val created = SoundPool.Builder().setMaxStreams(STREAMS).setAudioAttributes(attributes()).build()
        pool = created
        created.setOnLoadCompleteListener { _, id, status ->
            val i = clips.indexOf(id)
            if (created === pool && status == 0 && i >= 0) {
                ready[i] = true
                playPreview()
            }
        }
        // SoundPool decodes in order, so a waiting sample goes to the front of the line.
        val first = preview?.ordinal ?: 0
        clips[first] = created.load(files[first].path, 1)
        for (i in files.indices) if (i != first) clips[i] = created.load(files[i].path, 1)
    }

    /**
     * Plays a settings sample in the pack and at the volume just chosen, however long they take to load.
     * The observer may not have seen the choice yet, so a clip of the previous pack never answers for it.
     * Gameplay sounds are never queued.
     */
    fun preview(sfx: Sfx) {
        if (observing == null || settings.value.audio == AudioVolume.OFF) return
        preview = sfx
        playPreview()
    }

    private fun playPreview() {
        val sfx = preview ?: return
        if (!audible || !ready[sfx.ordinal] || pack != settings.value.soundPack) return
        preview = null
        play(sfx)
    }

    fun play(sfx: Sfx) {
        val gain = settings.value.audio.gain
        if (gain == 0f || !audible || !ready[sfx.ordinal]) return
        val priority = if (sfx == Sfx.GRID_TICK || sfx == Sfx.WORD_TICK) 0 else 1
        pcm?.play(sfx.ordinal, gain, priority)
        val target = pool ?: return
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
        stopLoading()
        pcm?.silence()
        val target = pool ?: return
        target.autoPause()
        stopStreams(target)
    }

    /** Lets go of the current pack. A waiting [preview] stays, since it was asked of the next one. */
    private fun unload() {
        stopLoading()
        pack = null
        ready.fill(false)
        clips.fill(0)
        pcm?.release()
        pcm = null
        val target = pool ?: return
        pool = null
        target.setOnLoadCompleteListener(null)
        stopStreams(target)
        target.release()
    }

    private fun stopLoading() {
        loading?.cancel()
        loading = null
    }

    private fun stopStreams(target: SoundPool) {
        for (stream in streams) if (stream != 0) target.stop(stream)
        streams.fill(0)
    }

    fun release() {
        pause()
        unload()
    }

    internal companion object {
        const val STREAMS = 6
        private const val WRITERS = 3
        /** Renamed whenever a clip changes, so an upgrade never plays stale or missing sounds. */
        private const val ROOT = "sfx_v4"
        private val LEGACY = listOf("sfx_v1", "sfx_v2", "sfx_v3")

        fun attributes(): AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()

        fun folder(cache: File, pack: SoundPack) = File(cache, "$ROOT/${pack.name.lowercase()}")

        /** Writes missing clips through a rename, so a killed process never leaves half a file. */
        fun prepare(folder: File, pack: SoundPack = SoundPack.STUDIO, checkActive: () -> Unit = {}): List<File> {
            checkActive()
            return Sfx.entries.map { sfx ->
                checkActive()
                write(folder, pack, sfx)
            }
        }

        private fun write(folder: File, pack: SoundPack, sfx: Sfx): File {
            val file = File(folder, "${sfx.name.lowercase()}.wav")
            if (file.length() > 44) return file
            folder.mkdirs()
            val partial = File(folder, "${file.name}.tmp")
            partial.writeBytes(Synth.wav(sfx, pack))
            if (!partial.renameTo(file)) throw java.io.IOException("Cannot create $file")
            return file
        }
    }
}
