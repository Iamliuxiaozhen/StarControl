package io.github.iamliuxiaozhen.starcontrol

import android.os.Looper
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import io.github.iamliuxiaozhen.starcontrol.testing.FakePc
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Two-step intents must reach the PC in the order the user made them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RequestOrderTest {

    private lateinit var pc: FakePc

    @Before
    fun setUp() {
        pc = FakePc().start()
    }

    @After
    fun tearDown() {
        pc.close()
    }

    private fun pump() = shadowOf(Looper.getMainLooper()).idle()

    private fun await(timeoutMs: Long = 8_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            pump()
            if (condition()) return
            Thread.sleep(20)
        }
        assertTrue("condition was not met within ${timeoutMs}ms", condition())
    }

    private fun connect(activity: MainActivity) {
        activity.findViewById<EditText>(R.id.inputHost).setText("127.0.0.1")
        activity.findViewById<EditText>(R.id.inputPort).setText(pc.port.toString())
        activity.findViewById<MaterialButton>(R.id.buttonConnect).performClick()
        await { activity.findViewById<MaterialSwitch>(R.id.switchLocked).isEnabled }
    }

    @Test
    fun leavingNeverModeAndSettingALevelHappensInOrder() {
        pc.mode = "never"
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                connect(activity)
                await { activity.findViewById<MaterialSwitch>(R.id.switchNever).isChecked }

                // Tapping a star while never-wanted is on: mode off first, then set_level.
                val group = activity.findViewById<android.view.ViewGroup>(R.id.levelSelector)
                (group.getChildAt(2) as MaterialButton).performClick()

                await {
                    val cmds = pc.requests.map { it.optString("cmd") }
                    cmds.contains("set_mode") && cmds.contains("set_level")
                }

                val commands = pc.requests.map { it.optString("cmd") }
                val modeIndex = commands.indexOf("set_mode")
                val levelIndex = commands.indexOf("set_level")
                assertTrue("set_mode must come before set_level", modeIndex in 0 until levelIndex)
                assertEquals("normal", pc.requests[modeIndex].getString("mode"))
                assertEquals(2, pc.requests[levelIndex].getInt("level"))
            }
        }
    }
}
