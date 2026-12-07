package io.github.iamliuxiaozhen.starcontrol.net

import io.github.iamliuxiaozhen.starcontrol.protocol.ControlMode
import io.github.iamliuxiaozhen.starcontrol.protocol.Protocol
import io.github.iamliuxiaozhen.starcontrol.testing.FakePc
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Exercises [StarControlClient] against [FakePc], an in-process server speaking the real
 * wire protocol. Plain JVM tests: the client only needs java.net, coroutines and org.json.
 */
class StarControlClientTest {

    private lateinit var scope: CoroutineScope
    private lateinit var pc: FakePc
    private lateinit var client: StarControlClient

    private val KEEP_ALIVE_PROBE_MS = 5_000L

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        pc = FakePc().start()
        client = StarControlClient(scope, keepAliveIntervalMs = 200L)
    }

    @After
    fun tearDown() {
        client.stop()
        pc.close()
        scope.cancel()
    }

    @Test
    fun connectsSubscribesAndReceivesState() = runBlocking {
        client.connect("127.0.0.1", pc.port, "")
        val state = withTimeout(5_000) { client.state.first { it != null } }

        assertTrue(client.isConnected)
        assertTrue(pc.requests.any { it.optString("cmd") == Protocol.Commands.SUBSCRIBE })
        assertEquals(0, state?.wantedLevel)
        assertEquals(true, state?.gameRunning)
    }

    @Test
    fun setLevelUpdatesTheState() = runBlocking {
        client.connect("127.0.0.1", pc.port, "")
        withTimeout(5_000) { client.state.first { it != null } }

        client.setLevel(4)
        val state = withTimeout(5_000) { client.state.first { it?.wantedLevel == 4 } }

        assertEquals(4, state?.wantedLevel)
        assertEquals(4, pc.requests.last { it.optString("cmd") == Protocol.Commands.SET_LEVEL }.getInt("level"))
    }

    @Test
    fun setModeCarriesModeAndLevel() = runBlocking {
        client.connect("127.0.0.1", pc.port, "")
        withTimeout(5_000) { client.state.first { it != null } }

        client.setMode(ControlMode.LOCKED, 3)
        val state = withTimeout(5_000) { client.state.first { it?.mode == ControlMode.LOCKED } }

        assertEquals(ControlMode.LOCKED, state?.mode)
        val sent = pc.requests.last { it.optString("cmd") == Protocol.Commands.SET_MODE }
        assertEquals("locked", sent.getString("mode"))
        assertEquals(3, sent.getInt("level"))
    }

    @Test
    fun rejectsLevelsOutsideTheProtocolRange() = runBlocking {
        client.connect("127.0.0.1", pc.port, "")
        withTimeout(5_000) { client.state.first { it != null } }

        var thrown = false
        try {
            client.setLevel(6)
        } catch (_: IllegalArgumentException) {
            thrown = true
        }
        assertTrue("an out-of-range level must not be sent", thrown)
        assertTrue(pc.requests.none { it.optString("cmd") == Protocol.Commands.SET_LEVEL })
    }

    @Test
    fun serverErrorsAreSurfacedAsRemoteExceptions() = runBlocking {
        client.connect("127.0.0.1", pc.port, "")
        withTimeout(5_000) { client.state.first { it != null } }

        pc.failNextWith = "mode_conflict"
        var code: String? = null
        try {
            client.setMode(ControlMode.NEVER)
        } catch (e: RemoteException) {
            code = e.code
        }
        assertEquals("mode_conflict", code)
    }

    @Test
    fun tokenIsSentWithEveryRequest() = runBlocking {
        pc.tokenRequired = "hunter2"
        client.connect("127.0.0.1", pc.port, "hunter2")
        withTimeout(5_000) { client.state.first { it != null } }

        client.setLevel(1)
        withTimeout(5_000) { client.state.first { it?.wantedLevel == 1 } }
        assertTrue(pc.requests.isNotEmpty())
        assertTrue(pc.requests.all { it.optString("token") == "hunter2" })
    }

    @Test
    fun idleSessionsStayAliveByPinging() = runBlocking {
        client.connect("127.0.0.1", pc.port, "")
        withTimeout(5_000) { client.state.first { it != null } }

        // A successful ping response keeps the fake PC's "last seen" fresh; here we simply
        // assert the client sends one without any user interaction.
        withTimeout(KEEP_ALIVE_PROBE_MS) {
            while (pc.requests.none { it.optString("cmd") == Protocol.Commands.PING }) delay(50)
        }
        assertTrue(client.isConnected)
    }

    @Test
    fun reconnectsAfterThePcDropsTheSocket() = runBlocking {
        client.connect("127.0.0.1", pc.port, "")
        withTimeout(5_000) { client.state.first { it != null } }

        pc.dropConnections()
        withTimeout(10_000) {
            client.state.first { it == null }
            true
        }
        // The client retries by itself and resubscribes once the fake PC accepts again.
        val state = withTimeout(10_000) { client.state.first { it != null } }
        assertEquals(0, state?.wantedLevel)
    }
}
