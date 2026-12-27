package dev.dyna.nullblock

import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.dyna.nullblock.ui.NullBlockRoot

/** Forwards the lifecycle. All state that must outlive a configuration change is in [AppGraph]. */
class MainActivity : ComponentActivity() {
    private val graph get() = (application as NullBlockApp).graph

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The theme flips the icon colour again if the palette is ever a light one.
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        fitBars(resources.configuration)
        graph.start()
        setContent { NullBlockRoot(graph) }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        fitBars(newConfig)
    }

    /** A wide window belongs to the game from edge to edge. Upright, the clock and the battery stay in sight. */
    private fun fitBars(config: Configuration) {
        with(WindowCompat.getInsetsController(window, window.decorView)) {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (config.orientation == Configuration.ORIENTATION_LANDSCAPE) hide(WindowInsetsCompat.Type.systemBars())
            else show(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onStart() {
        super.onStart()
        graph.haptics.start()
        graph.sound.start()
    }

    override fun onResume() {
        super.onResume()
        graph.setResumed(true)
    }

    override fun onPause() {
        // Banks foreground time and checkpoints.
        graph.setResumed(false)
        super.onPause()
    }

    override fun onStop() {
        // onPause already banked time and queued the checkpoint.
        graph.sound.pause()
        graph.haptics.pause()
        super.onStop()
    }

    override fun onDestroy() {
        if (isFinishing) graph.sound.release()
        super.onDestroy()
    }
}
