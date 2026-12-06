using System;
using System.Collections.Generic;
using System.IO;
using System.Net.Sockets;
using System.Text;
using System.Threading;
using StarControl.Core.Core;
using StarControl.Core.Json;
using StarControl.Core.Protocol;
using StarControl.Core.Server;
using Xunit;

namespace StarControl.Core.Tests
{
    /// <summary>End-to-end tests over a real loopback socket.</summary>
    public class ServerTests : IDisposable
    {
        private readonly WantedController _controller = new WantedController();
        private readonly StarControlServer _server;
        private readonly TcpClient _client;
        private readonly StreamReader _reader;
        private readonly StreamWriter _writer;

        public ServerTests()
        {
            var options = new ServerOptions
            {
                Port = 0,
                DiscoveryEnabled = false,
                PushInterval = TimeSpan.FromMilliseconds(50),
                IdleTimeout = TimeSpan.FromSeconds(5),
            };
            _server = new StarControlServer(_controller, options);
            _server.Start();

            _client = new TcpClient();
            _client.Connect("127.0.0.1", _server.BoundPort);
            var stream = _client.GetStream();
            _reader = new StreamReader(stream, new UTF8Encoding(false));
            _writer = new StreamWriter(stream, new UTF8Encoding(false)) { AutoFlush = true };
        }

        public void Dispose()
        {
            _client.Dispose();
            _server.Dispose();
        }

        private string Send(string payload)
        {
            _writer.Write(payload + "\n");
            _writer.Flush();
            return ReadLine();
        }

        private string ReadLine()
        {
            var line = _reader.ReadLine();
            Assert.NotNull(line);
            return line!;
        }

        private Dictionary<string, object?> Map(string json) => (Dictionary<string, object?>)Json.Json.Parse(json)!;

        [Fact]
        public void PingIsAnswered()
        {
            var map = Map(Send("{\"id\":1,\"cmd\":\"ping\"}"));
            Assert.Equal(1L, map["id"]);
            Assert.Equal(true, map["ok"]);
        }

        [Fact]
        public void GetStateReturnsTheControllerSnapshot()
        {
            _controller.Apply(3, true, true);
            var map = Map(Send("{\"id\":2,\"cmd\":\"get_state\"}"));
            var state = (Dictionary<string, object?>)map["state"]!;
            Assert.Equal(3L, state["wantedLevel"]);
            Assert.Equal("normal", state["mode"]);
        }

        [Fact]
        public void SetLevelMovesTheController()
        {
            // The level is reported back only once the game is actually ticking.
            _controller.Apply(0, true, true);
            var map = Map(Send("{\"id\":3,\"cmd\":\"set_level\",\"level\":4}"));
            Assert.Equal(true, map["ok"]);
            var state = (Dictionary<string, object?>)map["state"]!;
            Assert.Equal(4L, state["wantedLevel"]);
            Assert.Equal(4, _controller.Apply(0, true, true));
        }

        [Fact]
        public void SetModeLockedRequiresLevel()
        {
            var map = Map(Send("{\"id\":4,\"cmd\":\"set_mode\",\"mode\":\"locked\"}"));
            Assert.Equal(false, map["ok"]);
            var error = (Dictionary<string, object?>)map["error"]!;
            Assert.Equal(ErrorCodes.BadRequest, error["code"]);
        }

        [Fact]
        public void SetModeRejectsUnknownMode()
        {
            var map = Map(Send("{\"id\":5,\"cmd\":\"set_mode\",\"mode\":\"chaos\"}"));
            var error = (Dictionary<string, object?>)map["error"]!;
            Assert.Equal(ErrorCodes.InvalidMode, error["code"]);
        }

        [Fact]
        public void SetLevelRejectsOutOfRange()
        {
            var map = Map(Send("{\"id\":6,\"cmd\":\"set_level\",\"level\":7}"));
            var error = (Dictionary<string, object?>)map["error"]!;
            Assert.Equal(ErrorCodes.InvalidLevel, error["code"]);
        }

        [Fact]
        public void UnknownCommandIsReported()
        {
            var map = Map(Send("{\"id\":7,\"cmd\":\"fire_missile\"}"));
            var error = (Dictionary<string, object?>)map["error"]!;
            Assert.Equal(ErrorCodes.UnknownCommand, error["code"]);
        }

        [Fact]
        public void MalformedJsonGetsAnErrorWithIdZero()
        {
            var map = Map(Send("{nope"));
            Assert.Equal(0L, map["id"]);
            var error = (Dictionary<string, object?>)map["error"]!;
            Assert.Equal(ErrorCodes.BadRequest, error["code"]);
        }

        [Fact]
        public void SubscribeWithoutChangesStillPushesHeartbeats()
        {
            var subscribe = Map(Send("{\"id\":8,\"cmd\":\"subscribe\"}"));
            Assert.Equal(true, subscribe["ok"]);
            var pushed = ReadLine();
            var map = Map(pushed);
            Assert.Equal("state", map["event"]);
        }

        [Fact]
        public void SubscribeWithoutUnsubscribeDoesNotLeakStateEventsBeforeSubscribe()
        {
            // A fresh connection must not receive pushes until it subscribes.
            _controller.Apply(2, true, true);
            var map = Map(Send("{\"id\":9,\"cmd\":\"get_state\"}"));
            Assert.Equal(9L, map["id"]);
        }

        [Fact]
        public void TokenIsEnforcedWhenConfigured()
        {
            var options = new ServerOptions { Port = 0, DiscoveryEnabled = false, Token = "s3cret" };
            using var secured = new StarControlServer(new WantedController(), options);
            secured.Start();
            using var client = new TcpClient();
            client.Connect("127.0.0.1", secured.BoundPort);
            var stream = client.GetStream();
            using var reader = new StreamReader(stream, new UTF8Encoding(false));
            using var writer = new StreamWriter(stream, new UTF8Encoding(false)) { AutoFlush = true };

            writer.WriteLine("{\"id\":1,\"cmd\":\"get_state\"}");
            var denied = Map(reader.ReadLine()!);
            var error = (Dictionary<string, object?>)denied["error"]!;
            Assert.Equal(ErrorCodes.Unauthorized, error["code"]);

            writer.WriteLine("{\"id\":2,\"cmd\":\"get_state\",\"token\":\"s3cret\"}");
            var allowed = Map(reader.ReadLine()!);
            Assert.Equal(true, allowed["ok"]);
        }
    }
}
