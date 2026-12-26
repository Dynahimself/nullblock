package dev.dyna.nullblock

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import dev.dyna.nullblock.ui.GraphTest
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class NativeScreenshotTest : GraphTest() {
    @Test fun shell() {
        val file = captureNativePng("shell") { NullBlockShell() }
        assertArrayEquals(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10),
            file.inputStream().use { it.readNBytes(8) })
        val image = android.graphics.BitmapFactory.decodeFile(file.path)
        assertEquals(1080, image.width)
        assertEquals(2400, image.height)
        val background = image.getPixel(0, 0)
        assertEquals(0xff1e1e2e.toInt(), background)
        var foreground = 0
        var teal = 0
        for (y in 0 until image.height step 4) {
            for (x in 0 until image.width step 4) {
                val pixel = image.getPixel(x, y)
                if (pixel != background) foreground++
                if (pixel == 0xff94e2d5.toInt()) teal++
            }
        }
        assertTrue("Only $foreground foreground samples", foreground > 4000)
        assertTrue("Missing logo", teal > 1000)
    }
}

/** Use in an API 35 NATIVE Robolectric test on the main thread. */
internal fun captureNativePng(name: String, content: @Composable () -> Unit): File {
    val target = File(System.getProperty("screenshots"), "$name.png")
    target.parentFile!!.mkdirs()
    Robolectric.buildActivity(MainActivity::class.java).setup().use { activity ->
        val view = ComposeView(activity.get())
        activity.get().setContentView(view)
        view.setContent(content)
        shadowOf(Looper.getMainLooper()).idle()
        fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
        view.measure(exact(1080), exact(2400))
        view.layout(0, 0, 1080, 2400)
        val bitmap = Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        target.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }
    return target
}
