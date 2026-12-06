package io.github.iamliuxiaozhen.starcontrol.protocol

import org.json.JSONException
import org.json.JSONObject

/** The three special control modes plus GTA's own behaviour. */
enum class ControlMode(val wire: String) {
    NORMAL("normal"),
    LOCKED("locked"),
    MAX("max"),
    NEVER("never");

    companion object {
        fun fromWire(wire: String?): ControlMode? = entries.firstOrNull { it.wire == wire }
    }
}

/** Snapshot of the PC-side state, as defined by docs/PROTOCOL.md §3.2. */
data class ControlState(
    val wantedLevel: Int,
    val mode: ControlMode,
    val lockedLevel: Int,
    val maxLevel: Int,
    val gameRunning: Boolean,
    val playerAlive: Boolean,
    val timestampSeconds: Long,
) {
    val isNeverMode: Boolean get() = mode == ControlMode.NEVER

    companion object {
        const val MAX_WANTED_LEVEL = 5

        fun fromJson(json: JSONObject): ControlState {
            val mode = ControlMode.fromWire(json.optString("mode"))
                ?: throw ProtocolException("unknown mode '${json.opt("mode")}'")
            return ControlState(
                wantedLevel = json.optInt("wantedLevel", 0).coerceIn(0, MAX_WANTED_LEVEL),
                mode = mode,
                lockedLevel = json.optInt("lockedLevel", 0).coerceIn(0, MAX_WANTED_LEVEL),
                maxLevel = json.optInt("maxLevel", MAX_WANTED_LEVEL).coerceIn(0, MAX_WANTED_LEVEL),
                gameRunning = json.optBoolean("gameRunning", false),
                playerAlive = json.optBoolean("playerAlive", false),
                timestampSeconds = json.optLong("timestamp", 0L),
            )
        }
    }
}

/** Error payload returned by the PC for a rejected request. */
data class ProtocolError(val code: String, val message: String)

/** Raised for malformed or unsupported payloads. */
class ProtocolException(message: String) : Exception(message)

/**
 * Encoder/decoder for the newline-delimited JSON protocol of StarControl v1.
 *
 * Keep this class free of Android APIs: it is covered by plain JVM unit tests.
 */
object Protocol {
    const val VERSION = 1
    const val CONTROL_PORT = 47821
    const val DISCOVERY_PORT = 47820
    const val DISCOVERY_PROBE = "STARCONTROL_DISCOVER_V1"
    const val SERVICE_NAME = "starcontrol"

    object Commands {
        const val GET_STATE = "get_state"
        const val SET_LEVEL = "set_level"
        const val SET_MODE = "set_mode"
        const val SUBSCRIBE = "subscribe"
        const val UNSUBSCRIBE = "unsubscribe"
        const val PING = "ping"
    }

    sealed interface Message {
        data class Response(
            val id: Long,
            val ok: Boolean,
            val state: ControlState?,
            val error: ProtocolError?,
        ) : Message

        data class StateEvent(val state: ControlState) : Message
    }

    fun encodeRequest(
        id: Long,
        command: String,
        level: Int? = null,
        mode: ControlMode? = null,
        token: String? = null,
    ): String {
        val json = JSONObject()
        json.put("id", id)
        json.put("cmd", command)
        if (level != null) json.put("level", level)
        if (mode != null) json.put("mode", mode.wire)
        if (!token.isNullOrEmpty()) json.put("token", token)
        return json.toString()
    }

    fun decode(line: String): Message {
        val json = try {
            JSONObject(line)
        } catch (e: JSONException) {
            throw ProtocolException("malformed JSON: ${e.message}")
        }
        return when {
            json.has("event") -> decodeEvent(json)
            json.has("id") -> decodeResponse(json)
            else -> throw ProtocolException("message has neither 'id' nor 'event'")
        }
    }

    private fun decodeEvent(json: JSONObject): Message {
        val event = json.optString("event")
        if (event != "state") throw ProtocolException("unknown event '$event'")
        val state = json.optJSONObject("state")
            ?: throw ProtocolException("state event without 'state'")
        return Message.StateEvent(ControlState.fromJson(state))
    }

    private fun decodeResponse(json: JSONObject): Message {
        val id = json.optLong("id", -1L)
        if (id < 0) throw ProtocolException("response without a valid 'id'")
        val ok = json.optBoolean("ok", false)
        if (!ok) {
            val error = json.optJSONObject("error")
            return Message.Response(
                id = id,
                ok = false,
                state = null,
                error = ProtocolError(
                    code = error?.optString("code") ?: "unknown",
                    message = error?.optString("message") ?: "request failed",
                ),
            )
        }
        return Message.Response(id, true, json.optJSONObject("state")?.let(ControlState::fromJson), null)
    }

    /** Parses a UDP discovery reply; throws [ProtocolException] for foreign packets. */
    fun decodeDiscovery(payload: String): DiscoveredServer {
        val json = try {
            JSONObject(payload)
        } catch (e: JSONException) {
            throw ProtocolException("malformed discovery reply")
        }
        if (json.optString("service") != SERVICE_NAME) {
            throw ProtocolException("not a StarControl service")
        }
        val port = json.optInt("port", 0)
        if (port !in 1..65535) throw ProtocolException("invalid port in discovery reply")
        return DiscoveredServer(
            name = json.optString("name", "Unknown"),
            port = port,
            game = json.optString("game", ""),
            protocolVersion = json.optInt("version", 0),
        )
    }
}

/** A PC found through UDP discovery; [host] is filled in by the caller from the packet source. */
data class DiscoveredServer(
    val name: String,
    val port: Int,
    val game: String,
    val protocolVersion: Int,
    val host: String = "",
)
