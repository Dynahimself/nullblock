package dev.dyna.nullblock

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { NullBlockShell() }
    }
}

private val mocha = darkColorScheme(
    background = Color(0xFF1E1E2E), onBackground = Color(0xFFCDD6F4),
    primary = Color(0xFFCBA6F7), secondary = Color(0xFF94E2D5)
)

@Composable
fun NullBlockShell() {
    MaterialTheme(colorScheme = mocha) {
        Surface(Modifier.fillMaxSize(), color = mocha.background) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Canvas(Modifier.size(108.dp)) {
                    val unit = size.width / 3f
                    for (i in 0..8) {
                        if (i == 4) continue
                        val fill = if (i == 0 || i == 1 || i == 3) mocha.secondary else mocha.primary
                        drawRoundRect(
                            fill, Offset(i % 3 * unit, i / 3 * unit),
                            Size(unit * .89f, unit * .89f), CornerRadius(unit * .18f)
                        )
                    }
                }
                Spacer(Modifier.height(28.dp))
                Text("NullBlock", fontSize = 39.sp, fontWeight = FontWeight.Black,
                    color = mocha.onBackground, letterSpacing = (-1.5).sp)
                Spacer(Modifier.height(10.dp))
                Text("8 × 8   /   ENGINE PREVIEW", fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp, color = mocha.secondary, letterSpacing = 1.sp)
            }
        }
    }
}
