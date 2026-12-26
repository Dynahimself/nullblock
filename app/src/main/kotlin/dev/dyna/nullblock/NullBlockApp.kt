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
import dev.dyna.nullblock.ui.game.GameSession
import dev.dyna.nullblock.ui.game.ModeMemory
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
    val settings = SettingsRepository(context)
    val sound = SoundEngine(context, settings.settings, scope)
    val haptics = HapticEngine(context, settings.settings)
    val feedback: GameFeedback = feedback ?: DeviceFeedback(sound, haptics)
    val session = GameSession(telemetry, settings.settings, this.feedback, ModeMemory(context), scope, clock)

    /** For short-lived hosts such as the screenshot harness. Activities share the live graph. */
    internal suspend fun close() {
        scope.cancel()
        sound.release()
        haptics.cancel()
        crystalTelemetry.close()
        telemetry.close()
    }
}
