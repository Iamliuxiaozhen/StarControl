package io.github.iamliuxiaozhen.starcontrol

import android.os.Looper
import android.view.View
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

/** The connection form must appear exactly when the app is not connected. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConnectionFormTest {

    private lateinit var pc: FakePc

    @Before
    fun setUp() {
        pc = FakePc().start()
    }

    @After
    fun tearDown() {
        pc.close()
    }

    private fun await(timeoutMs: Long = 8_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(20)
        }
        assertTrue("condition was not met within ${timeoutMs}ms", condition())
    }

    @Test
    fun formIsVisibleBeforeConnectingAndHiddenAfterwards() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.connectionForm).visibility)
                assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.textConnectionTitle).visibility)

                activity.findViewById<EditText>(R.id.inputHost).setText("127.0.0.1")
                activity.findViewById<EditText>(R.id.inputPort).setText(pc.port.toString())
                activity.findViewById<MaterialButton>(R.id.buttonConnect).performClick()
                await { activity.findViewById<MaterialSwitch>(R.id.switchLocked).isEnabled }

                assertEquals(View.GONE, activity.findViewById<View>(R.id.connectionForm).visibility)
                assertEquals(View.GONE, activity.findViewById<View>(R.id.textConnectionTitle).visibility)
            }
        }
    }

    @Test
    fun disconnectingBringsTheFormBack() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.findViewById<EditText>(R.id.inputHost).setText("127.0.0.1")
                activity.findViewById<EditText>(R.id.inputPort).setText(pc.port.toString())
                activity.findViewById<MaterialButton>(R.id.buttonConnect).performClick()
                await { activity.findViewById<MaterialSwitch>(R.id.switchLocked).isEnabled }

                activity.findViewById<MaterialButton>(R.id.buttonConnect).performClick()
                await { activity.findViewById<View>(R.id.connectionForm).visibility == View.VISIBLE }
            }
        }
    }
}
