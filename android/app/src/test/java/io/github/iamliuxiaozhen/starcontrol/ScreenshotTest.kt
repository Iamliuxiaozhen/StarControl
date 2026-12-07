package io.github.iamliuxiaozhen.starcontrol

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import io.github.iamliuxiaozhen.starcontrol.testing.FakePc
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders the real screen to PNG so the Material 3 layout can be reviewed without a device.
 *
 * The images land in `app/build/screenshots/` (ignored by git); this test only asserts that
 * rendering produced a non-empty bitmap, so it stays a review aid rather than a brittle
 * pixel comparison.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenshotTest {

    private lateinit var pc: FakePc

    @Before
    fun setUp() {
        pc = FakePc().start()
        pc.wanted = 3
        pc.mode = "locked"
        pc.locked = 3
    }

    @After
    fun tearDown() {
        pc.close()
    }

    @Test
    fun captureConnectedScreen() = capture("connected")

    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
    fun captureDarkConnectedScreen() = capture("connected-dark")

    private fun capture(name: String) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.findViewById<EditText>(R.id.inputHost).setText("127.0.0.1")
                activity.findViewById<EditText>(R.id.inputPort).setText(pc.port.toString())
                activity.findViewById<MaterialButton>(R.id.buttonConnect).performClick()

                // Wait for the state push that turns the disconnected placeholder into stars.
                val deadline = System.currentTimeMillis() + 8_000
                while (System.currentTimeMillis() < deadline) {
                    shadowOf(Looper.getMainLooper()).idle()
                    val connected = activity.findViewById<MaterialSwitch>(R.id.switchLocked).isEnabled &&
                        activity.findViewById<TextView>(R.id.textLevel).text.toString().contains("3")
                    if (connected) break
                    Thread.sleep(20)
                }
                shadowOf(Looper.getMainLooper()).idle()

                val root = activity.window.decorView
                assertTrue("the activity has no size to render", root.width > 0 && root.height > 0)
                val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                root.draw(Canvas(bitmap))

                val out = File("build/screenshots/$name.png")
                out.parentFile?.mkdirs()
                out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                assertTrue("screenshot was not written", out.length() > 0)
            }
        }
    }
}
