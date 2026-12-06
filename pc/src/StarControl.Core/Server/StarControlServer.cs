using System;
using System.Collections.Generic;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Threading;
using System.Threading.Tasks;
using StarControl.Core.Core;
using StarControl.Core.Protocol;

namespace StarControl.Core.Server
{
    /// <summary>
    /// LAN control server: TCP endpoint for commands, UDP responder for discovery.
    /// Owns no game logic — it delegates every state change to <see cref="WantedController"/>.
    /// </summary>
    public sealed class StarControlServer : IDisposable
    {
        private readonly WantedController _controller;
        private readonly ServerOptions _options;
        private readonly Action<string> _log;

        private readonly List<ClientSession> _sessions = new List<ClientSession>();
        private readonly object _sessionsGate = new object();
        private readonly CancellationTokenSource _cts = new CancellationTokenSource();

        private TcpListener? _listener;
        private UdpClient? _discovery;
        private Task? _acceptLoop;
        private Task? _pushLoop;
        private Task? _discoveryLoop;
        private bool _disposed;

        public StarControlServer(WantedController controller, ServerOptions options, Action<string>? log = null)
        {
            _controller = controller ?? throw new ArgumentNullException(nameof(controller));
            _options = options ?? throw new ArgumentNullException(nameof(options));
            _options.Validate();
            _log = log ?? (_ => { });
        }

        public bool IsRunning { get; private set; }

        /// <summary>Port the TCP listener actually bound to (useful when <c>Port</c> is 0).</summary>
        public int BoundPort { get; private set; }

        public void Start()
        {
            if (IsRunning) throw new InvalidOperationException("server already started");
            if (_disposed) throw new ObjectDisposedException(nameof(StarControlServer));

            _listener = new TcpListener(IPAddress.Any, _options.Port);
            _listener.Start();
            BoundPort = ((IPEndPoint)_listener.LocalEndpoint).Port;

            _acceptLoop = Task.Run(() => AcceptLoopAsync(_cts.Token));
            _pushLoop = Task.Run(() => PushLoopAsync(_cts.Token));
            if (_options.DiscoveryEnabled)
                _discoveryLoop = Task.Run(() => DiscoveryLoopAsync(_cts.Token));

            IsRunning = true;
            _log("server listening on tcp/" + BoundPort + (_options.DiscoveryEnabled ? ", discovery on udp/" + _options.DiscoveryPort : ""));
        }

        /// <summary>Stop listening and drop every client connection. Safe to call twice.</summary>
        public void Stop()
        {
            if (!IsRunning) return;
            IsRunning = false;

            _cts.Cancel();
            try { _listener?.Stop(); } catch { /* ignore */ }
            try { _discovery?.Close(); } catch { /* ignore */ }

            lock (_sessionsGate)
            {
                foreach (var session in _sessions)
                {
                    try { session.Dispose(); } catch { /* ignore */ }
                }
                _sessions.Clear();
            }

            foreach (var task in new[] { _acceptLoop, _pushLoop, _discoveryLoop })
            {
                if (task == null) continue;
                try { task.Wait(TimeSpan.FromSeconds(2)); } catch { /* ignore */ }
            }

            _acceptLoop = _pushLoop = _discoveryLoop = null;
            _listener = null;
            _discovery = null;
            _log("server stopped");
        }

        private async Task AcceptLoopAsync(CancellationToken token)
        {
            while (!token.IsCancellationRequested)
            {
                TcpClient client;
                try
                {
                    client = await _listener!.AcceptTcpClientAsync().ConfigureAwait(false);
                }
                catch (ObjectDisposedException)
                {
                    return;
                }
                catch (SocketException) when (token.IsCancellationRequested)
                {
                    return;
                }

                var session = new ClientSession(client, _controller, _options, _log);
                lock (_sessionsGate) _sessions.Add(session);
                _ = Task.Run(() => RunSessionAsync(session, token), token);
            }
        }

        private async Task RunSessionAsync(ClientSession session, CancellationToken token)
        {
            try
            {
                await session.RunAsync(token).ConfigureAwait(false);
            }
            finally
            {
                session.Dispose();
                lock (_sessionsGate) _sessions.Remove(session);
            }
        }

        private async Task PushLoopAsync(CancellationToken token)
        {
            var tick = TimeSpan.FromMilliseconds(100);
            while (!token.IsCancellationRequested)
            {
                try
                {
                    await Task.Delay(tick, token).ConfigureAwait(false);
                }
                catch (OperationCanceledException)
                {
                    return;
                }

                ClientSession[] snapshot;
                lock (_sessionsGate) snapshot = _sessions.ToArray();

                foreach (var session in snapshot)
                {
                    if (session.IsIdleExpired())
                    {
                        session.Dispose();
                        continue;
                    }
                    await session.MaybePushAsync(token).ConfigureAwait(false);
                }
            }
        }

        private async Task DiscoveryLoopAsync(CancellationToken token)
        {
            try
            {
                _discovery = new UdpClient(_options.DiscoveryPort) { EnableBroadcast = true };
            }
            catch (SocketException ex)
            {
                _log("discovery disabled, cannot bind udp/" + _options.DiscoveryPort + ": " + ex.Message);
                return;
            }

            while (!token.IsCancellationRequested)
            {
                UdpReceiveResult packet;
                try
                {
                    packet = await _discovery.ReceiveAsync().ConfigureAwait(false);
                }
                catch (ObjectDisposedException)
                {
                    return;
                }
                catch (SocketException)
                {
                    if (token.IsCancellationRequested) return;
                    continue;
                }

                var probe = System.Text.Encoding.UTF8.GetString(packet.Buffer).Trim();
                if (probe != DiscoveryProtocol.ProbeMessage) continue;

                var reply = System.Text.Encoding.UTF8.GetBytes(
                    Responses.Discovery(_options.Name, BoundPort) + "\n");
                try
                {
                    await _discovery.SendAsync(reply, reply.Length, packet.RemoteEndPoint).ConfigureAwait(false);
                }
                catch (SocketException ex)
                {
                    _log("failed to answer discovery probe: " + ex.Message);
                }
            }
        }

        public void Dispose()
        {
            if (_disposed) return;
            _disposed = true;
            Stop();
            _cts.Dispose();
        }
    }

    /// <summary>Discovery wire constants, shared with the Android client.</summary>
    public static class DiscoveryProtocol
    {
        public const string ProbeMessage = "STARCONTROL_DISCOVER_V1";
        public const string ServiceName = "starcontrol";

        /// <summary>Local broadcast targets for a probe (best effort, never throws).</summary>
        public static IEnumerable<IPEndPoint> BroadcastTargets(int port)
        {
            yield return new IPEndPoint(IPAddress.Broadcast, port);

            NetworkInterface[] interfaces;
            try
            {
                interfaces = NetworkInterface.GetAllNetworkInterfaces();
            }
            catch
            {
                yield break;
            }

            foreach (var nic in interfaces)
            {
                if (nic.OperationalStatus != OperationalStatus.Up) continue;
                IPInterfaceProperties props;
                try
                {
                    props = nic.GetIPProperties();
                }
                catch
                {
                    continue;
                }

                foreach (var info in props.UnicastAddresses)
                {
                    var address = info.Address;
                    if (address.AddressFamily != AddressFamily.InterNetwork || info.IPv4Mask == null) continue;
                    var mask = info.IPv4Mask.GetAddressBytes();
                    var bytes = address.GetAddressBytes();
                    var directed = new byte[4];
                    for (var i = 0; i < 4; i++)
                        directed[i] = (byte)(bytes[i] | (mask[i] ^ 0xFF));
                    yield return new IPEndPoint(new IPAddress(directed), port);
                }
            }
        }
    }
}
