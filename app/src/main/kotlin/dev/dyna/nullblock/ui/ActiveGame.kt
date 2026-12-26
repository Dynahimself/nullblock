package dev.dyna.nullblock.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.ui.components.Glyph
import dev.dyna.nullblock.ui.components.IconKey
import dev.dyna.nullblock.ui.components.Segmented

/** Names are persisted. */
enum class ActiveGame {
    BLOCK, CRYSTAL, WORDS;
    val title get() = name.lowercase().replaceFirstChar { it.uppercase() }
}

/** Remembers which game was on the table last. */
@Stable
class GameMemory(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("session", Context.MODE_PRIVATE)
    private var current by mutableStateOf(
        ActiveGame.entries.firstOrNull { it.name == prefs.getString("game", null) } ?: ActiveGame.BLOCK)
    var game: ActiveGame
        get() = current
        set(value) {
            if (value == current) return
            current = value
            prefs.edit().putString("game", value.name).apply()
        }
}

private val ActiveGame.glyph get() = when (this) {
    ActiveGame.BLOCK -> Glyph.BLOCK
    ActiveGame.CRYSTAL -> Glyph.CRYSTAL
    ActiveGame.WORDS -> Glyph.WORDS
}

/** One tap between the three games, wherever a page belongs to one of them. */
@Composable
fun GameSwitcher(game: ActiveGame, onGame: (ActiveGame) -> Unit, modifier: Modifier = Modifier, height: Dp = 36.dp) =
    Segmented(ActiveGame.entries, game, onGame, modifier, height = height, fitted = true, icon = { it.glyph }) { it.name }

/** The first row of every board: which game, its seed, and a fresh start. */
@Composable
internal fun GameHeader(game: ActiveGame, onGame: (ActiveGame) -> Unit, onSeed: () -> Unit, onNewRun: () -> Unit) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        GameSwitcher(game, onGame, Modifier.weight(1f))
        IconKey(Glyph.SEED, "Seed and fairness", onSeed, side = 36.dp)
        IconKey(Glyph.RESTART, "New run", onNewRun, side = 36.dp)
    }
}
