using System;
using System.IO;
using System.Net.Sockets;
using System.Text;
using System.Threading;
using StarControl.Core.Core;
using StarControl.Core.Server;
using Xunit;

namespace StarControl.Core.Tests
{
    /// <summary>
    /// Behaviours of a single connection that the request/response tests do not cover:
    /// what the server does with a silent client and with an oversized line.
    /// </summary>
    public class ServerConnectionTests
    {
        private static (StarControlServer Server, int Port) StartServer(TimeSpan idleTimeout)
        {
            var options = new ServerOptions
            {
                Port = 0,
                DiscoveryEnabled = false,
                IdleTimeout = idleTimeout,
                PushInterval = TimeSpan.FromMilliseconds(50),
            };
            var server = new StarControlServer(new WantedController(), options);
            server.Start();
            return (server, server.BoundPort);
        }

        [Fact]
        public void SilentConnectionsAreDroppedAfterTheIdleTimeout()
        {
            var (server, port) = StartServer(TimeSpan.FromMilliseconds(200));
            try
            {
                using var client = new TcpClient();
                client.Connect("127.0.0.1", port);
                var stream = client.GetStream();
                stream.ReadTimeout = 5_000;

                // Nothing is sent, so the server should close the socket once the timeout passes.
                var buffer = new byte[64];
                var read = stream.Read(buffer, 0, buffer.Length);
                Assert.Equal(0, read);
            }
            finally
            {
                server.Dispose();
            }
        }

        [Fact]
        public void OversizedLinesCloseTheConnection()
        {
            var (server, port) = StartServer(TimeSpan.FromSeconds(30));
            try
            {
                using var client = new TcpClient();
                client.Connect("127.0.0.1", port);
                var stream = client.GetStream();
                stream.ReadTimeout = 5_000;

                var payload = new string('x', 8_192);
                var bytes = Encoding.UTF8.GetBytes(payload);
                stream.Write(bytes, 0, bytes.Length);
                stream.Flush();

                var buffer = new byte[64];
                Assert.Equal(0, stream.Read(buffer, 0, buffer.Length));
            }
            finally
            {
                server.Dispose();
            }
        }

        [Fact]
        public void PingKeepsASilentConnectionOpen()
        {
            var (server, port) = StartServer(TimeSpan.FromMilliseconds(400));
            try
            {
                using var client = new TcpClient();
                client.Connect("127.0.0.1", port);
                var stream = client.GetStream();
                using var reader = new StreamReader(stream, new UTF8Encoding(false));
                using var writer = new StreamWriter(stream, new UTF8Encoding(false)) { AutoFlush = true };

                // Well past the idle timeout, as long as the client keeps pinging.
                for (var i = 0; i < 6; i++)
                {
                    Thread.Sleep(150);
                    writer.WriteLine("{\"id\":" + i + ",\"cmd\":\"ping\"}");
                    var reply = reader.ReadLine();
                    Assert.NotNull(reply);
                }
            }
            finally
            {
                server.Dispose();
            }
        }
    }
}
