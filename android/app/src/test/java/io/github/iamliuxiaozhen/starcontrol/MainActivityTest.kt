package io.github.iamliuxiaozhen.starcontrol

import android.os.Looper
import android.view.View
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import io.github.iamliuxiaozhen.starcontrol.protocol.ControlState
import io.github.iamliuxiaozhen.starcontrol.testing.FakePc
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Inflates the real Material 3 layout, connects it to a fake PC over loopback and checks that
 * the screen follows the remote state. Runs on the JVM (Robolectric), so layout and binding
 * regressions are caught without an emulator.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainActivityTest {

    private lateinit var pc: FakePc

    @Before
    fun setUp() {
        pc = FakePc().start()
    }

    @After
    fun tearDown() {
        pc.close()
    }

    /** Pumps the main looper while background socket work progresses. */
    private fun await(timeoutMs: Long = 8_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(20)
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("condition was not met within ${timeoutMs}ms", condition())
    }

    private fun connect(activity: MainActivity) {
        activity.findViewById<EditText>(R.id.inputHost).setText("127.0.0.1")
        activity.findViewById<EditText>(R.id.inputPort).setText(pc.port.toString())
        activity.findViewById<MaterialButton>(R.id.buttonConnect).performClick()
        await { activity.findViewById<MaterialSwitch>(R.id.switchNever).isEnabled }
    }

    @Test
    fun screenStartsDisconnectedWithControlsDisabled() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                shadowOf(Looper.getMainLooper()).idle()
                assertFalse(activity.findViewById<MaterialSwitch>(R.id.switchLocked).isEnabled)
                assertFalse(activity.findViewById<MaterialSwitch>(R.id.switchMax).isEnabled)
                assertFalse(activity.findViewById<MaterialSwitch>(R.id.switchNever).isEnabled)
                assertEquals(
                    activity.getString(R.string.action_connect),
                    activity.findViewById<MaterialButton>(R.id.buttonConnect).text.toString(),
                )
            }
        }
    }

    @Test
    fun levelSelectorOffersEveryStarCount() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                shadowOf(Looper.getMainLooper()).idle()
                val group = activity.findViewById<android.view.ViewGroup>(R.id.levelSelector)
                assertEquals(ControlState.MAX_WANTED_LEVEL + 1, group.childCount)
                val labels = (0 until group.childCount).map {
                    (group.getChildAt(it) as MaterialButton).text.toString()
                }
                assertEquals(listOf("0", "1", "2", "3", "4", "5"), labels)
            }
        }
    }

    @Test
    fun starRowShowsOneStarPerWantedLevel() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                shadowOf(Looper.getMainLooper()).idle()
                val row = activity.findViewById<android.view.ViewGroup>(R.id.starRow)
                assertEquals(ControlState.MAX_WANTED_LEVEL, row.childCount)
            }
        }
    }

    @Test
    fun connectingEnablesTheControls() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                connect(activity)
                assertTrue(activity.findViewById<MaterialSwitch>(R.id.switchLocked).isEnabled)
                assertEquals(
                    activity.getString(R.string.action_disconnect),
                    activity.findViewById<MaterialButton>(R.id.buttonConnect).text.toString(),
                )
            }
        }
    }

    @Test
    fun remoteNeverModeIsMirroredOnTheSwitch() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                connect(activity)
                pc.mode = "never"
                pc.push()
                await { activity.findViewById<MaterialSwitch>(R.id.switchNever).isChecked }

                assertTrue(activity.findViewById<MaterialSwitch>(R.id.switchNever).isChecked)
                assertFalse(activity.findViewById<MaterialSwitch>(R.id.switchLocked).isChecked)
                assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.textNeverWarning).visibility)
            }
        }
    }

    @Test
    fun togglingASwitchSendsTheModeRequest() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                connect(activity)
                activity.findViewById<MaterialSwitch>(R.id.switchLocked).performClick()
                await { pc.requests.any { it.optString("cmd") == "set_mode" && it.optString("mode") == "locked" } }

                val request = pc.requests.last { it.optString("cmd") == "set_mode" }
                assertEquals("locked", request.getString("mode"))
                assertTrue(request.has("level"))
            }
        }
    }

    @Test
    fun tappingALevelButtonSendsSetLevel() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                connect(activity)
                val group = activity.findViewById<android.view.ViewGroup>(R.id.levelSelector)
                (group.getChildAt(4) as MaterialButton).performClick()
                await { pc.requests.any { it.optString("cmd") == "set_level" } }

                assertEquals(4, pc.requests.last { it.optString("cmd") == "set_level" }.getInt("level"))
            }
        }
    }

    @Test
    fun invalidPortIsRejectedBeforeConnecting() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.findViewById<EditText>(R.id.inputHost).setText("127.0.0.1")
                activity.findViewById<EditText>(R.id.inputPort).setText("70000")
                activity.findViewById<MaterialButton>(R.id.buttonConnect).performClick()
                shadowOf(Looper.getMainLooper()).idle()

                assertTrue(
                    activity.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.inputPortLayout)
                        .error != null,
                )
                assertTrue(pc.requests.isEmpty())
            }
        }
    }
}
