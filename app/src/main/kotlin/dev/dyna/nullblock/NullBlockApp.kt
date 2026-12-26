package dev.dyna.nullblock

import android.app.Application
import android.content.Context
import android.os.SystemClock
import dev.dyna.nullblock.audio.DeviceFeedback
import dev.dyna.nullblock.audio.GameFeedback
import dev.dyna.nullblock.audio.HapticEngine
import dev.dyna.nullblock.audio.SoundEngine
import dev.dyna.nullblock.data.CrystalTelemetryRepository
import dev.dyna.nullblock.data.NullBlockDatabase
import dev.dyna.nullblock.data.SettingsRepository
import dev.dyna.nullblock.data.TelemetryRepository
import dev.dyna.nullblock.data.WordTelemetryRepository
import dev.dyna.nullblock.ui.ActiveGame
import dev.dyna.nullblock.ui.GameMemory
import dev.dyna.nullblock.ui.LiveSession
import dev.dyna.nullblock.ui.crystal.CrystalModeMemory
import dev.dyna.nullblock.ui.crystal.CrystalSession
import dev.dyna.nullblock.ui.game.GameSession
import dev.dyna.nullblock.ui.game.ModeMemory
import dev.dyna.nullblock.ui.words.WordModeMemory
import dev.dyna.nullblock.ui.words.WordSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** Process-wide singletons. The database has exactly one writer thread, so it has exactly one owner. */
class NullBlockApp : Application() {
    val graph by lazy { AppGraph(this) }
}

class AppGraph(
    context: Context,
    database: String = "nullblock.db",
    feedback: GameFeedback? = null,
    clock: () -> Long = SystemClock::elapsedRealtime
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val helper = NullBlockDatabase(context, database)
    val telemetry = TelemetryRepository(helper)
    val crystalTelemetry = CrystalTelemetryRepository(helper)
    val wordTelemetry = WordTelemetryRepository(helper)
    val settings = SettingsRepository(context)
    val sound = SoundEngine(context, settings.settings, scope)
    val haptics = HapticEngine(context, settings.settings)
    val feedback: GameFeedback = feedback ?: DeviceFeedback(sound, haptics)
    val games = GameMemory(context)
    val session = GameSession(telemetry, settings.settings, this.feedback, ModeMemory(context), scope, clock)
    val crystalSession = CrystalSession(crystalTelemetry, settings.settings, this.feedback, CrystalModeMemory(context), scope, clock)
    val wordSession = WordSession(wordTelemetry, settings.settings, this.feedback, WordModeMemory(context), scope, clock)

    init {
        show(games.game)
    }

    fun live(game: ActiveGame): LiveSession = when (game) {
        ActiveGame.BLOCK -> session
        ActiveGame.CRYSTAL -> crystalSession
        ActiveGame.WORDS -> wordSession
    }

    fun start() {
        session.start()
        crystalSession.start()
        wordSession.start()
    }

    fun setResumed(value: Boolean) {
        for (game in ActiveGame.entries) live(game).setResumed(value)
    }

    /**
     * The one board on screen, or null while a page or sheet covers it. The other boards bank their
     * time, save and fall silent before this one starts, so at most one clock ever runs.
     */
    fun show(game: ActiveGame?) {
        for (other in ActiveGame.entries) if (other != game) with(live(other)) {
            setVisible(false)
            stopFx()
        }
        if (game != null) live(game).setVisible(true)
    }

    /** Wipes all three games. [done] hears true only when nothing at all is left. */
    fun resetAll(done: (Boolean) -> Unit) {
        // They are wiped one after another. None of them plays on while it waits for its turn.
        for (game in ActiveGame.entries) live(game).stopFx()
        session.resetAll { block ->
            crystalSession.resetAll { crystal -> wordSession.resetAll { words -> done(block && crystal && words) } }
        }
    }

    /** For short-lived hosts such as the screenshot harness. Activities share the live graph. */
    internal suspend fun close() {
        scope.cancel()
        sound.release()
        haptics.cancel()
        wordTelemetry.close()
        crystalTelemetry.close()
        telemetry.close()
    }
}
