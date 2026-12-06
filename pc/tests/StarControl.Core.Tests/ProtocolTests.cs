using System.Collections.Generic;
using StarControl.Core.Json;
using StarControl.Core.Protocol;
using Xunit;

namespace StarControl.Core.Tests
{
    public class ProtocolTests
    {
        [Fact]
        public void ParsesGetStateRequest()
        {
            var request = Request.Parse("{\"id\":7,\"cmd\":\"get_state\"}");
            Assert.Equal(7, request.Id);
            Assert.Equal(Commands.GetState, request.Command);
            Assert.Null(request.Level);
            Assert.Null(request.Mode);
            Assert.Null(request.Token);
        }

        [Fact]
        public void ParsesSetModeRequest()
        {
            var request = Request.Parse("{\"id\":8,\"cmd\":\"set_mode\",\"mode\":\"locked\",\"level\":4,\"token\":\"t\"}");
            Assert.Equal(4, request.Level);
            Assert.Equal("locked", request.Mode);
            Assert.Equal("t", request.Token);
        }

        [Theory]
        [InlineData("{")]
        [InlineData("[]")]
        [InlineData("{\"cmd\":\"ping\"}")]
        [InlineData("{\"id\":1}")]
        [InlineData("{\"id\":\"x\",\"cmd\":\"ping\"}")]
        [InlineData("{\"id\":1,\"cmd\":\"set_level\",\"level\":\"3\"}")]
        public void RejectsMalformedRequests(string payload)
        {
            var ex = Assert.Throws<ProtocolException>(() => Request.Parse(payload));
            Assert.Equal(ErrorCodes.BadRequest, ex.Code);
        }

        [Fact]
        public void BuildsOkResponseWithState()
        {
            var state = new ControlState(3, ControlMode.Locked, 3, 5, true, true, 1765000000);
            var map = (Dictionary<string, object?>)Json.Json.Parse(Responses.Ok(11, state))!;
            Assert.Equal(11L, map["id"]);
            Assert.Equal(true, map["ok"]);
            var payload = (Dictionary<string, object?>)map["state"]!;
            Assert.Equal(3L, payload["wantedLevel"]);
            Assert.Equal("locked", payload["mode"]);
            Assert.Equal(3L, payload["lockedLevel"]);
            Assert.Equal(5L, payload["maxLevel"]);
            Assert.Equal(true, payload["gameRunning"]);
            Assert.Equal(true, payload["playerAlive"]);
            Assert.Equal(1765000000L, payload["timestamp"]);
        }

        [Fact]
        public void BuildsErrorResponse()
        {
            var map = (Dictionary<string, object?>)Json.Json.Parse(
                Responses.Error(5, ErrorCodes.InvalidLevel, "level must be 0..5"))!;
            Assert.Equal(false, map["ok"]);
            var error = (Dictionary<string, object?>)map["error"]!;
            Assert.Equal("invalid_level", error["code"]);
            Assert.Equal("level must be 0..5", error["message"]);
        }

        [Fact]
        public void BuildsStateEvent()
        {
            var state = new ControlState(0, ControlMode.Never, 1, 4, true, true, 1);
            var map = (Dictionary<string, object?>)Json.Json.Parse(Responses.StateEvent(state))!;
            Assert.Equal("state", map["event"]);
            Assert.True(map.ContainsKey("state"));
        }

        [Fact]
        public void DiscoveryReplyCarriesPortAndName()
        {
            var map = (Dictionary<string, object?>)Json.Json.Parse(Responses.Discovery("DESKTOP-1", 47821))!;
            Assert.Equal("starcontrol", map["service"]);
            Assert.Equal("DESKTOP-1", map["name"]);
            Assert.Equal(47821L, map["port"]);
            Assert.Equal(1L, map["version"]);
        }

        [Theory]
        [InlineData("normal", ControlMode.Normal)]
        [InlineData("locked", ControlMode.Locked)]
        [InlineData("max", ControlMode.Max)]
        [InlineData("never", ControlMode.Never)]
        public void ModeWireNamesRoundTrip(string wire, ControlMode mode)
        {
            Assert.True(ControlModes.TryParse(wire, out var parsed));
            Assert.Equal(mode, parsed);
            Assert.Equal(wire, ControlModes.ToWire(mode));
        }

        [Fact]
        public void UnknownModeIsRejected()
        {
            Assert.False(ControlModes.TryParse("chaos", out _));
            Assert.False(ControlModes.TryParse(null, out _));
        }

        [Fact]
        public void StateEquivalenceIgnoresTimestamp()
        {
            var a = new ControlState(2, ControlMode.Max, 1, 2, true, true, 100);
            var b = new ControlState(2, ControlMode.Max, 1, 2, true, true, 200);
            Assert.True(a.IsEquivalentTo(b));
            Assert.False(a.IsEquivalentTo(new ControlState(2, ControlMode.Max, 1, 3, true, true, 100)));
        }

        [Fact]
        public void LevelsAreClampedWhenConstructingState()
        {
            var state = new ControlState(9, ControlMode.Normal, -2, 8, false, false, 0);
            Assert.Equal(5, state.WantedLevel);
            Assert.Equal(0, state.LockedLevel);
            Assert.Equal(5, state.MaxLevel);
        }
    }
}
