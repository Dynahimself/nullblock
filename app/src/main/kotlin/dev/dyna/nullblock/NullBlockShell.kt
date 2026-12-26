package dev.dyna.nullblock

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type

/** The mark, held for the moment it takes to read the saved board. Continues the system splash. */
@Composable
fun NullBlockShell() {
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize().background(p.base), Arrangement.Center, Alignment.CenterHorizontally) {
        Canvas(Modifier.size(108.dp)) {
            val unit = size.width / 3f
            for (i in 0..8) {
                if (i == 4) continue
                val fill = if (i == 0 || i == 1 || i == 3) p.data else p.accent
                drawRoundRect(fill, Offset(i % 3 * unit, i / 3 * unit), Size(unit * .89f, unit * .89f), CornerRadius(unit * .18f))
            }
        }
        Spacer(Modifier.height(28.dp))
        Text("NullBlock", style = Type.score.copy(fontSize = 39.sp), color = p.text)
    }
}
