package io.github.iamliuxiaozhen.starcontrol.net

import io.github.iamliuxiaozhen.starcontrol.protocol.ControlMode
import io.github.iamliuxiaozhen.starcontrol.protocol.Protocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * Exercises [StarControlClient] against an in-process fake PC. These are plain JVM tests:
 * the client uses only java.net/coroutines/org.json, so no emulator is required.
 */
class StarControlClientTest {

    private lateinit var scope: CoroutineScope
    private lateinit var server: FakeServer
    private lateinit var client: StarControlClient

    private class FakeServer {
        private val listener = ServerSocket(0)
        val port: Int get() = listener.localPort
        val requests = CopyOnWriteArrayList<JSONObject>()
        @Volatile var mode = "normal"
        @Volatile var wanted = 0
        @Volatile var sending = true
        private var connection: Socket? = null

        fun start() {
            thread(isDaemon = true) {
                while (!listener.isClosed) {
                    val socket = try {
                        listener.accept()
                    } catch (_: Exception) {
                        return@thread
                    }
                    connection = socket
                    thread(isDaemon = true) { serve(socket) }
                }
            }
        }

        private fun serve(socket: Socket) {
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
            try {
                while (true) {
                    val line = reader.readLine() ?: return
                    if (line.isBlank()) continue
                    val request = JSONObject(line)
                    requests += request
                    when (request.optString("cmd")) {
                        Protocol.Commands.SUBSCRIBE, Protocol.Commands.GET_STATE -> {
                            reply(writer, request.getLong("id"), includeState = true)
                            if (request.optString("cmd") == Protocol.Commands.SUBSCRIBE) pushState(writer)
                        }
                        Protocol.Commands.SET_LEVEL -> {
                            wanted = request.optInt("level", wanted)
                            reply(writer, request.getLong("id"), includeState = true)
                        }
                        Protocol.Commands.SET_MODE -> {
                            mode = request.optString("mode", "normal")
                            reply(writer, request.getLong("id"), includeState = true)
                        }
                        else -> reply(writer, request.getLong("id"), includeState = false)
                    }
                }
            } catch (_: Exception) {
                // Socket closed by the test.
            }
        }

        private fun stateJson(): JSONObject = JSONObject()
            .put("version", 1)
            .put("wantedLevel", wanted)
            .put("mode", mode)
            .put("lockedLevel", wanted)
            .put("maxLevel", 5)
            .put("gameRunning", true)
            .put("playerAlive", true)
            .put("timestamp", 1)

        private fun reply(writer: BufferedWriter, id: Long, includeState: Boolean) {
            val json = JSONObject().put("id", id).put("ok", true)
            if (includeState) json.put("state", stateJson())
            write(writer, json.toString())
        }

        private fun pushState(writer: BufferedWriter) {
            if (!sending) return
            write(writer, JSONObject().put("event", "state").put("state", stateJson()).toString())
        }

        private fun write(writer: BufferedWriter, payload: String) {
            writer.write(payload)
            writer.write("\n")
            writer.flush()
        }

        fun closeConnection() {
            try { connection?.close() } catch (_: Exception) { }
        }

        fun stop() {
            try { listener.close() } catch (_: Exception) { }
        }
    }

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        server = FakeServer().also { it.start() }
        client = StarControlClient(scope)
    }

    @After
    fun tearDown() {
        client.stop()
        server.stop()
        scope.cancel()
    }

    @Test
    fun connectsSubscribesAndReceivesState() = runBlocking {
        client.connect("127.0.0.1", server.port, "")
        val state = withTimeout(5_000) { client.state.first { it != null } }
        assertTrue(client.isConnected)
        assertTrue(server.requests.any { it.optString("cmd") == Protocol.Commands.SUBSCRIBE })
        assertEquals(0, state?.wantedLevel)
        assertEquals(true, state?.gameRunning)
    }

    @Test
    fun setLevelUpdatesTheState() = runBlocking {
        client.connect("127.0.0.1", server.port, "")
        withTimeout(5_000) { client.state.first { it != null } }

        client.setLevel(4)
        val state = withTimeout(5_000) { client.state.first { it?.wantedLevel == 4 } }
        assertEquals(4, state?.wantedLevel)
        val sent = server.requests.last { it.optString("cmd") == Protocol.Commands.SET_LEVEL }
        assertEquals(4, sent.getInt("level"))
    }

    @Test
    fun setModeCarriesModeAndLevel() = runBlocking {
        client.connect("127.0.0.1", server.port, "")
        withTimeout(5_000) { client.state.first { it != null } }

        client.setMode(ControlMode.LOCKED, 3)
        val state = withTimeout(5_000) { client.state.first { it?.mode == ControlMode.LOCKED } }
        assertEquals(ControlMode.LOCKED, state?.mode)
        val sent = server.requests.last { it.optString("cmd") == Protocol.Commands.SET_MODE }
        assertEquals("locked", sent.getString("mode"))
        assertEquals(3, sent.getInt("level"))
    }

    @Test
    fun tokenIsSentWithEveryRequest() = runBlocking {
        client.connect("127.0.0.1", server.port, "hunter2")
        withTimeout(5_000) { client.state.first { it != null } }

        client.setLevel(1)
        withTimeout(5_000) { client.state.first { it?.wantedLevel == 1 } }
        assertTrue(server.requests.all { it.optString("token") == "hunter2" })
    }

    @Test
    fun reconnectsAfterThePcDropsTheSocket() = runBlocking {
        client.connect("127.0.0.1", server.port, "")
        withTimeout(5_000) { client.state.first { it != null } }

        server.closeConnection()
        withTimeout(5_000) {
            client.state.first { it == null }
            true
        }
        // The client retries by itself; a fresh state arrives once the fake PC accepts again.
        val state = withTimeout(10_000) { client.state.first { it != null } }
        assertEquals(0, state?.wantedLevel)
    }
}
