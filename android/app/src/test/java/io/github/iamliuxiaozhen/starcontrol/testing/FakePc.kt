package io.github.iamliuxiaozhen.starcontrol.testing

import io.github.iamliuxiaozhen.starcontrol.protocol.Protocol
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * Minimal stand-in for the PC server, speaking the real wire protocol over loopback.
 *
 * Shared by the client tests and the activity tests so both exercise the same code path
 * the phone takes in the field, without needing GTA V or an emulator.
 */
class FakePc : AutoCloseable {

    private val listener = ServerSocket(0)
    private val connections = CopyOnWriteArrayList<Socket>()

    val port: Int get() = listener.localPort
    val requests = CopyOnWriteArrayList<JSONObject>()

    @Volatile var mode: String = "normal"
    @Volatile var wanted: Int = 0
    @Volatile var locked: Int = 0
    @Volatile var max: Int = 5
    @Volatile var gameRunning: Boolean = true
    @Volatile var playerAlive: Boolean = true
    @Volatile var tokenRequired: String? = null
    @Volatile var failNextWith: String? = null

    fun start() = apply {
        thread(isDaemon = true) {
            while (!listener.isClosed) {
                val socket = try {
                    listener.accept()
                } catch (_: Exception) {
                    return@thread
                }
                connections += socket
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
                handle(request, writer)
            }
        } catch (_: Exception) {
            // Closed by the test.
        } finally {
            try { socket.close() } catch (_: Exception) { }
        }
    }

    private fun handle(request: JSONObject, writer: BufferedWriter) {
        val id = request.optLong("id", 0)

        val expected = tokenRequired
        if (expected != null && request.optString("token") != expected) {
            write(writer, error(id, "unauthorized", "invalid or missing token"))
            return
        }

        failNextWith?.let { code ->
            failNextWith = null
            write(writer, error(id, code, "rejected by the fake PC"))
            return
        }

        when (request.optString("cmd")) {
            Protocol.Commands.SET_LEVEL -> {
                val level = request.optInt("level", wanted)
                if (level !in 0..5) {
                    write(writer, error(id, "invalid_level", "level must be 0..5"))
                    return
                }
                wanted = level
                reply(writer, id)
            }
            Protocol.Commands.SET_MODE -> {
                val requested = request.optString("mode", "normal")
                when (requested) {
                    "normal", "never" -> mode = requested
                    "locked" -> {
                        if (!request.has("level")) {
                            write(writer, error(id, "bad_request", "set_mode 'locked' requires 'level'"))
                            return
                        }
                        locked = request.optInt("level", locked)
                        mode = requested
                    }
                    "max" -> {
                        if (!request.has("level")) {
                            write(writer, error(id, "bad_request", "set_mode 'max' requires 'level'"))
                            return
                        }
                        max = request.optInt("level", max)
                        mode = requested
                    }
                    else -> {
                        write(writer, error(id, "invalid_mode", "unknown mode"))
                        return
                    }
                }
                reply(writer, id)
            }
            Protocol.Commands.SUBSCRIBE -> {
                reply(writer, id)
                pushTo(writer)
            }
            else -> reply(writer, id)
        }
    }

    private fun stateJson(): JSONObject = JSONObject()
        .put("version", 1)
        .put("wantedLevel", wanted)
        .put("mode", mode)
        .put("lockedLevel", locked)
        .put("maxLevel", max)
        .put("gameRunning", gameRunning)
        .put("playerAlive", playerAlive)
        .put("timestamp", 1_700_000_000)

    private fun reply(writer: BufferedWriter, id: Long) {
        write(writer, JSONObject().put("id", id).put("ok", true).put("state", stateJson()).toString())
    }

    private fun error(id: Long, code: String, message: String): String = JSONObject()
        .put("id", id)
        .put("ok", false)
        .put("error", JSONObject().put("code", code).put("message", message))
        .toString()

    /** Sends an unsolicited state push to every open connection. */
    fun push() {
        val payload = JSONObject().put("event", "state").put("state", stateJson()).toString()
        connections.forEach { socket ->
            try {
                write(BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8)), payload)
            } catch (_: Exception) {
                // Connection gone; ignore.
            }
        }
    }

    private fun pushTo(writer: BufferedWriter) {
        write(writer, JSONObject().put("event", "state").put("state", stateJson()).toString())
    }

    private fun write(writer: BufferedWriter, payload: String) {
        writer.write(payload)
        writer.write("\n")
        writer.flush()
    }

    fun dropConnections() {
        connections.forEach { try { it.close() } catch (_: Exception) { } }
        connections.clear()
    }

    override fun close() {
        dropConnections()
        try { listener.close() } catch (_: Exception) { }
    }
}
