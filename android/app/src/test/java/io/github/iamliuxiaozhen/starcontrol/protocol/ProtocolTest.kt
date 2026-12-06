package io.github.iamliuxiaozhen.starcontrol.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.json.JSONObject
import org.junit.Test

class ProtocolTest {

    @Test
    fun encodeRequestOmitsOptionalFields() {
        val line = Protocol.encodeRequest(3, Protocol.Commands.GET_STATE)
        assertEquals("""{"id":3,"cmd":"get_state"}""", line)
    }

    @Test
    fun encodeRequestIncludesLevelAndMode() {
        val line = Protocol.encodeRequest(
            id = 9,
            command = Protocol.Commands.SET_MODE,
            level = 4,
            mode = ControlMode.LOCKED,
            token = "hunter2",
        )
        val json = JSONObject(line)
        assertEquals(9, json.getInt("id"))
        assertEquals("set_mode", json.getString("cmd"))
        assertEquals(4, json.getInt("level"))
        assertEquals("locked", json.getString("mode"))
        assertEquals("hunter2", json.getString("token"))
    }

    fun encodeRequestOmitsAuthFieldsWhenNotGiven() {
        val json = JSONObject(Protocol.encodeRequest(1, Protocol.Commands.GET_STATE))
        assertFalse(json.has("token"))
        assertFalse(json.has("level"))
        assertFalse(json.has("mode"))
    }

    fun decodeStatePush() {
        val payload =
            "{\"event\":\"state\",\"state\":{\"version\":1,\"wantedLevel\":3," +
                "\"mode\":\"locked\",\"lockedLevel\":3,\"maxLevel\":5," +
                "\"gameRunning\":true,\"playerAlive\":true,\"timestamp\":1765000000}}"
        val message = Protocol.decode(payload)
        assertTrue(message is Protocol.Message.StateEvent)
        val state = (message as Protocol.Message.StateEvent).state
        assertEquals(3, state.wantedLevel)
        assertEquals(ControlMode.LOCKED, state.mode)
        assertEquals(3, state.lockedLevel)
        assertEquals(5, state.maxLevel)
        assertTrue(state.gameRunning)
        assertTrue(state.playerAlive)
        assertEquals(1_765_000_000L, state.timestampSeconds)
    }

    fun decodeSuccessfulResponseWithState() {
        val message = Protocol.decode(
            """{"id":12,"ok":true,"state":{"wantedLevel":2,"mode":"max","maxLevel":2}}""",
        )
        val response = message as Protocol.Message.Response
        assertEquals(12L, response.id)
        assertTrue(response.ok)
        assertNull(response.error)
        assertEquals(2, response.state?.wantedLevel)
        assertEquals(ControlMode.MAX, response.state?.mode)
        // Missing fields fall back to documented defaults.
        assertEquals(0, response.state?.lockedLevel)
        assertFalse(response.state?.gameRunning ?: true)
    }

    @Test
    fun decodeErrorResponse() {
        val message = Protocol.decode(
            """{"id":4,"ok":false,"error":{"code":"invalid_level","message":"level must be 0..5"}}""",
        )
        val response = message as Protocol.Message.Response
        assertFalse(response.ok)
        assertEquals("invalid_level", response.error?.code)
        assertEquals("level must be 0..5", response.error?.message)
        assertNull(response.state)
    }

    @Test
    fun wantedLevelIsClampedToZeroThroughFive() {
        val message = Protocol.decode("""{"id":1,"ok":true,"state":{"wantedLevel":42,"mode":"normal"}}""")
        assertEquals(5, (message as Protocol.Message.Response).state?.wantedLevel)
    }

    @Test
    fun unknownFieldsAreIgnored() {
        val message = Protocol.decode(
            """{"id":1,"ok":true,"futureField":true,"state":{"wantedLevel":1,"mode":"never","extra":[]}}""",
        )
        assertEquals(1, (message as Protocol.Message.Response).state?.wantedLevel)
    }

    @Test
    fun unknownEventIsRejected() {
        expectProtocolException { Protocol.decode("""{"event":"server_restart"}""") }
    }

    @Test
    fun malformedJsonIsRejected() {
        expectProtocolException { Protocol.decode("{not json") }
    }

    @Test
    fun messageWithoutIdOrEventIsRejected() {
        expectProtocolException { Protocol.decode("""{"ok":true}""") }
    }

    @Test
    fun responseWithoutIdIsRejected() {
        expectProtocolException { Protocol.decode("""{"ok":true,"state":{"mode":"normal"}}""") }
    }

    @Test
    fun unknownModeIsRejected() {
        expectProtocolException {
            Protocol.decode("""{"id":1,"ok":true,"state":{"wantedLevel":0,"mode":"chaos"}}""")
        }
    }

    @Test
    fun discoveryReplyIsDecoded() {
        val server = Protocol.decodeDiscovery(
            """{"service":"starcontrol","version":1,"name":"DESKTOP-1","port":47821,"game":"GTA V"}""",
        )
        assertEquals("DESKTOP-1", server.name)
        assertEquals(47821, server.port)
        assertEquals("GTA V", server.game)
        assertEquals(1, server.protocolVersion)
        assertEquals("", server.host)
    }

    @Test
    fun foreignDiscoveryPacketIsRejected() {
        expectProtocolException { Protocol.decodeDiscovery("""{"service":"printer","port":9100}""") }
    }

    @Test
    fun discoveryReplyWithBadPortIsRejected() {
        expectProtocolException {
            Protocol.decodeDiscovery("""{"service":"starcontrol","name":"x","port":0}""")
        }
    }

    @Test
    fun controlModeWireNamesAreStable() {
        assertEquals("normal", ControlMode.NORMAL.wire)
        assertEquals("locked", ControlMode.LOCKED.wire)
        assertEquals("max", ControlMode.MAX.wire)
        assertEquals("never", ControlMode.NEVER.wire)
        assertEquals(ControlMode.MAX, ControlMode.fromWire("max"))
        assertNull(ControlMode.fromWire("MAX"))
    }

    private fun expectProtocolException(block: () -> Unit) {
        try {
            block()
            fail("expected ProtocolException")
        } catch (_: ProtocolException) {
            // expected
        }
    }
}
