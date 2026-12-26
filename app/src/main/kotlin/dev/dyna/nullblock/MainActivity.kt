package dev.dyna.nullblock

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.dyna.nullblock.ui.NullBlockRoot

/** Forwards the lifecycle. All state that must outlive a configuration change is in [AppGraph]. */
class MainActivity : ComponentActivity() {
    private val graph get() = (application as NullBlockApp).graph

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Every palette is dark, so the bars always want light icons.
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        graph.session.start()
        setContent { NullBlockRoot(graph) }
    }

    override fun onStart() {
        super.onStart()
        graph.haptics.start()
        graph.sound.start()
    }

    override fun onResume() {
        super.onResume()
        graph.session.setResumed(true)
    }

    override fun onPause() {
        // Banks foreground time and checkpoints.
        graph.session.setResumed(false)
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
