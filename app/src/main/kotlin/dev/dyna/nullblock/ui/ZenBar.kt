package dev.dyna.nullblock.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.ui.components.SmallPill
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type

/**
 * The only way out of a mode that never ends. FINISH asks once more in place, because the bar
 * sits where a thumb rests. It keeps its height before the first move, so the board never shifts.
 */
@Composable
internal fun ZenBar(runId: String, status: String, canFinish: Boolean, onFinish: () -> Unit) {
    val p = LocalPalette.current
    var asking by remember(runId) { mutableStateOf(false) }
    val sure = asking && canFinish
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp).height(44.dp)
            .background(if (sure) p.wash(p.zen, .2f) else p.card, RoundedCornerShape(12.dp)).padding(start = 13.dp, end = 8.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically
    ) {
        if (!sure) Box(Modifier.size(8.dp).background(p.zen, RoundedCornerShape(50)))
        Text(if (sure) "End and save this run?" else status, style = if (sure) Type.strong else Type.body,
            color = if (sure) p.text else p.subtext, maxLines = 1, modifier = Modifier.weight(1f))
        if (sure) {
            SmallPill("KEEP PLAYING", { asking = false })
            SmallPill("END RUN", {
                asking = false
                onFinish()
            }, fill = p.zen)
        } else if (canFinish) SmallPill("FINISH", { asking = true })
    }
}
