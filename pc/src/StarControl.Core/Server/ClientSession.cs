using System;
using System.IO;
using System.Net.Sockets;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using StarControl.Core.Core;
using StarControl.Core.Protocol;

namespace StarControl.Core.Server
{
    /// <summary>
    /// One TCP connection from the phone. Reads newline-delimited requests, writes
    /// newline-delimited replies and (when subscribed) state pushes.
    /// </summary>
    internal sealed class ClientSession : IDisposable
    {
        private const int MaxLineBytes = 4096;

        private readonly TcpClient _client;
        private readonly WantedController _controller;
        private readonly ServerOptions _options;
        private readonly Action<string> _log;
        // Reply and push loops run concurrently; one write at a time keeps lines from interleaving.
        private readonly SemaphoreSlim _writeGate = new SemaphoreSlim(1, 1);
        private readonly StreamWriter _writer;
        private readonly StreamReader _reader;

        private long _lastSeenTicks;
        private ControlState? _lastPushed;
        private long _lastPushTicks;

        public ClientSession(TcpClient client, WantedController controller, ServerOptions options, Action<string> log)
        {
            _client = client;
            _controller = controller;
            _options = options;
            _log = log;

            client.NoDelay = true;
            var stream = client.GetStream();
            _reader = new StreamReader(stream, new UTF8Encoding(false), detectEncodingFromByteOrderMarks: false, bufferSize: 1024, leaveOpen: true);
            _writer = new StreamWriter(stream, new UTF8Encoding(false), bufferSize: 1024, leaveOpen: true) { AutoFlush = true };

            _lastSeenTicks = MonotonicClock.NowMs;
            _lastPushTicks = _lastSeenTicks;
        }

        public string RemoteEndPoint { get; private set; } = "?";

        public bool Subscribed { get; private set; }

        public async Task RunAsync(CancellationToken cancellationToken)
        {
            try
            {
                RemoteEndPoint = _client.Client.RemoteEndPoint?.ToString() ?? "?";
                _log("client connected: " + RemoteEndPoint);

                while (!cancellationToken.IsCancellationRequested)
                {
                    var line = await ReadLineAsync(cancellationToken).ConfigureAwait(false);
                    if (line == null)
                        break; // peer closed

                    _lastSeenTicks = MonotonicClock.NowMs;
                    if (line.Length == 0)
                        continue; // tolerate stray blank lines

                    await HandleLineAsync(line, cancellationToken).ConfigureAwait(false);
                }
            }
            catch (OperationCanceledException)
            {
                // shutdown
            }
            catch (IOException ex)
            {
                _log("client " + RemoteEndPoint + " I/O error: " + ex.Message);
            }
            catch (SocketException ex)
            {
                _log("client " + RemoteEndPoint + " socket error: " + ex.Message);
            }
            catch (ObjectDisposedException)
            {
                // shutdown
            }
            finally
            {
                _log("client disconnected: " + RemoteEndPoint);
                try { _client.Close(); } catch { /* ignore */ }
            }
        }

        /// <summary>True when the connection has been silent for longer than the idle timeout.</summary>
        public bool IsIdleExpired()
        {
            return MonotonicClock.NowMs - _lastSeenTicks > (long)_options.IdleTimeout.TotalMilliseconds;
        }

        /// <summary>Close the underlying socket.</summary>
        public void Dispose()
        {
            try { _client.Close(); } catch { /* ignore */ }
        }

        /// <summary>Push a state snapshot if the client subscribed and something is due.</summary>
        public async Task MaybePushAsync(CancellationToken cancellationToken)
        {
            if (!Subscribed) return;

            var now = MonotonicClock.NowMs;
            var state = _controller.Snapshot();
            var changed = _lastPushed == null || !_lastPushed.IsEquivalentTo(state);
            var due = now - _lastPushTicks >= (long)_options.PushInterval.TotalMilliseconds;
            if (!changed && !due) return;

            _lastPushed = state;
            _lastPushTicks = now;
            await SendAsync(Responses.StateEvent(state), cancellationToken).ConfigureAwait(false);
        }

        private async Task<string?> ReadLineAsync(CancellationToken cancellationToken)
        {
            var sb = new StringBuilder();
            var buffer = new char[1];
            while (true)
            {
                var read = await _reader.ReadAsync(buffer, 0, 1).ConfigureAwait(false);
                if (read == 0)
                    return sb.Length == 0 ? null : sb.ToString();

                var c = buffer[0];
                if (c == '\n')
                {
                    if (sb.Length > 0 && sb[sb.Length - 1] == '\r') sb.Length--;
                    return sb.ToString();
                }

                if (sb.Length >= MaxLineBytes)
                {
                    _log("client " + RemoteEndPoint + " sent an oversized line; closing");
                    return null;
                }

                sb.Append(c);
                cancellationToken.ThrowIfCancellationRequested();
            }
        }

        private async Task HandleLineAsync(string line, CancellationToken cancellationToken)
        {
            Request request;
            try
            {
                request = Request.Parse(line);
            }
            catch (ProtocolException ex)
            {
                // No id available on a malformed line; 0 is the documented "unknown" id.
                await SendAsync(Responses.Error(0, ex.Code, ex.Message), cancellationToken).ConfigureAwait(false);
                return;
            }

            if (_options.RequiresToken && !string.Equals(request.Token, _options.Token, StringComparison.Ordinal))
            {
                await SendAsync(Responses.Error(request.Id, ErrorCodes.Unauthorized, "invalid or missing token"), cancellationToken)
                    .ConfigureAwait(false);
                return;
            }

            try
            {
                switch (request.Command)
                {
                    case Commands.Ping:
                        await SendAsync(Responses.OkWithoutState(request.Id), cancellationToken).ConfigureAwait(false);
                        return;

                    case Commands.GetState:
                        await SendAsync(Responses.Ok(request.Id, _controller.Snapshot()), cancellationToken).ConfigureAwait(false);
                        return;

                    case Commands.Subscribe:
                        Subscribed = true;
                        await SendAsync(Responses.Ok(request.Id, _controller.Snapshot()), cancellationToken).ConfigureAwait(false);
                        return;

                    case Commands.Unsubscribe:
                        Subscribed = false;
                        await SendAsync(Responses.OkWithoutState(request.Id), cancellationToken).ConfigureAwait(false);
                        return;

                    case Commands.SetLevel:
                        if (!request.Level.HasValue)
                            throw new ProtocolException(ErrorCodes.BadRequest, "set_level requires 'level'");
                        _controller.SetLevel(request.Level.Value, fromNetwork: true);
                        await SendAsync(Responses.Ok(request.Id, _controller.Snapshot()), cancellationToken).ConfigureAwait(false);
                        return;

                    case Commands.SetMode:
                        if (!ControlModes.TryParse(request.Mode, out var mode))
                            throw new ProtocolException(ErrorCodes.InvalidMode, "mode must be one of: normal, locked, max, never");
                        if ((mode == ControlMode.Locked || mode == ControlMode.Max) && !request.Level.HasValue)
                            throw new ProtocolException(ErrorCodes.BadRequest, "set_mode '" + request.Mode + "' requires 'level'");
                        _controller.SetMode(mode, request.Level, fromNetwork: true);
                        await SendAsync(Responses.Ok(request.Id, _controller.Snapshot()), cancellationToken).ConfigureAwait(false);
                        return;

                    default:
                        throw new ProtocolException(ErrorCodes.UnknownCommand, "unknown cmd '" + request.Command + "'");
                }
            }
            catch (ProtocolException ex)
            {
                await SendAsync(Responses.Error(request.Id, ex.Code, ex.Message), cancellationToken).ConfigureAwait(false);
            }
            catch (Exception ex)
            {
                _log("internal error while handling '" + request.Command + "': " + ex);
                await SendAsync(Responses.Error(request.Id, ErrorCodes.InternalError, "internal error"), cancellationToken)
                    .ConfigureAwait(false);
            }
        }

        private async Task SendAsync(string payload, CancellationToken cancellationToken)
        {
            await _writeGate.WaitAsync(cancellationToken).ConfigureAwait(false);
            try
            {
                var bytes = Encoding.UTF8.GetBytes(payload + "\n");
                await _writer.BaseStream.WriteAsync(bytes, 0, bytes.Length, cancellationToken).ConfigureAwait(false);
                await _writer.FlushAsync().ConfigureAwait(false);
            }
            catch (IOException)
            {
                // Client vanished; the read loop will notice and clean up.
            }
            catch (ObjectDisposedException)
            {
                // Already closed.
            }
            finally
            {
                _writeGate.Release();
            }
        }
    }
}
