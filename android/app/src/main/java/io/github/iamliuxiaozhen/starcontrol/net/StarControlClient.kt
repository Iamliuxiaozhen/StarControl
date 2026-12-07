package io.github.iamliuxiaozhen.starcontrol.net

import io.github.iamliuxiaozhen.starcontrol.protocol.ControlMode
import io.github.iamliuxiaozhen.starcontrol.protocol.ControlState
import io.github.iamliuxiaozhen.starcontrol.protocol.Protocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** Connection state shown in the UI. */
sealed interface ConnectionStatus {
    data object Disconnected : ConnectionStatus
    data class Connecting(val host: String, val port: Int) : ConnectionStatus
    data class Connected(val host: String, val port: Int) : ConnectionStatus
}

/** Raised when the PC answered a request with an error payload. */
class RemoteException(val code: String, message: String) : IOException(message)

/**
 * TCP client for the StarControl PC server.
 *
 * Reads newline-delimited JSON off the socket, correlates replies with requests by id,
 * applies unsolicited `state` pushes, and reconnects with exponential backoff until stopped.
 * All public mutators must be called from a coroutine (they are suspend functions).
 */
class StarControlClient(
    private val scope: CoroutineScope,
    /** Overridable so tests do not have to wait 20 s to observe a keep-alive. */
    private val keepAliveIntervalMs: Long = DEFAULT_KEEP_ALIVE_INTERVAL_MS,
) {

    private val _status = MutableStateFlow<ConnectionStatus>(ConnectionStatus.Disconnected)
    val status: StateFlow<ConnectionStatus> = _status.asStateFlow()

    private val _state = MutableStateFlow<ControlState?>(null)
    val state: StateFlow<ControlState?> = _state.asStateFlow()

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    private val nextId = AtomicLong(1)
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<Protocol.Message.Response>>()
    private val writeMutex = Mutex()

    @Volatile private var running = false
    @Volatile private var socket: Socket? = null
    @Volatile private var writer: BufferedWriter? = null
    private var sessionJob: Job? = null

    @Volatile private var host: String = ""
    @Volatile private var port: Int = Protocol.CONTROL_PORT
    @Volatile private var token: String = ""

    val isConnected: Boolean get() = _status.value is ConnectionStatus.Connected

    /** Starts (or restarts) the connection loop. */
    fun connect(host: String, port: Int, token: String) {
        val normalizedHost = host.trim()
        stop()
        this.host = normalizedHost
        this.port = port
        this.token = token
        running = true
        // Every socket call in the loop is blocking; keep it off the main thread.
        sessionJob = scope.launch(Dispatchers.IO) { connectionLoop(normalizedHost, port) }
    }

    /** Stops the connection loop and closes the socket. */
    fun stop() {
        running = false
        sessionJob?.cancel()
        sessionJob = null
        closeSocket()
        failPending("connection closed")
        _status.value = ConnectionStatus.Disconnected
        _state.value = null
    }

    suspend fun setLevel(level: Int) {
        require(level in 0..ControlState.MAX_WANTED_LEVEL) { "level out of range" }
        checked(Protocol.Commands.SET_LEVEL, level = level)
    }

    suspend fun setMode(mode: ControlMode, level: Int? = null) {
        if (level != null) require(level in 0..ControlState.MAX_WANTED_LEVEL) { "level out of range" }
        checked(Protocol.Commands.SET_MODE, level = level, mode = mode)
    }

    suspend fun refresh() {
        checked(Protocol.Commands.GET_STATE)
    }

    /** Sends a request and converts a PC-side error payload into [RemoteException]. */
    private suspend fun checked(command: String, level: Int? = null, mode: ControlMode? = null) {
        val response = request(command, level, mode)
        if (!response.ok) {
            throw RemoteException(
                response.error?.code ?: "unknown",
                response.error?.message ?: "request rejected",
            )
        }
    }

    private suspend fun connectionLoop(host: String, port: Int) {
        var backoffMs = 500L
        while (running && scope.isActive) {
            _status.value = ConnectionStatus.Connecting(host, port)
            try {
                coroutineScope {
                    openSocket(host, port)
                    backoffMs = 500L
                    _status.value = ConnectionStatus.Connected(host, port)
                    val reader = launch(Dispatchers.IO) { readLoop() }
                    try {
                        request(Protocol.Commands.SUBSCRIBE)
                        val keepAlive = launch { keepAliveLoop() }
                        try {
                            reader.join()
                        } finally {
                            keepAlive.cancel()
                        }
                    } finally {
                        reader.cancel()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                failPending(e.message ?: "connection error")
            } finally {
                closeSocket()
                failPending("connection closed")
                if (running) {
                    _status.value = ConnectionStatus.Disconnected
                    _state.value = null
                }
            }

            if (!running) break
            delay(backoffMs)
            backoffMs = (backoffMs * 2).coerceAtMost(MAX_BACKOFF_MS)
        }
    }

    /**
     * The PC drops connections that stay silent for 90 seconds, and a connected phone only
     * sends something when the user touches it. Pinging well inside that window keeps an idle
     * session alive without the user noticing a reconnect.
     */
    private suspend fun keepAliveLoop() {
        while (true) {
            delay(keepAliveIntervalMs)
            try {
                request(Protocol.Commands.PING)
            } catch (e: IOException) {
                // The read loop sees the broken socket and triggers the reconnect.
                return
            }
        }
    }

    private fun openSocket(host: String, port: Int) {
        val s = Socket()
        s.tcpNoDelay = true
        s.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
        socket = s
        writer = BufferedWriter(OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8))
    }

    private fun readLoop() {
        val s = socket ?: return
        val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
        while (running) {
            val line = try {
                reader.readLine()
            } catch (e: IOException) {
                if (running) throw e else return
            } ?: return
            if (line.isBlank()) continue
            try {
                handleLine(line)
            } catch (e: Exception) {
                // A single malformed line must not kill the session.
                _errors.tryEmit("ignored bad message: ${e.message}")
            }
        }
    }

    private fun handleLine(line: String) {
        when (val message = Protocol.decode(line)) {
            is Protocol.Message.StateEvent -> _state.value = message.state
            is Protocol.Message.Response -> {
                if (message.ok) {
                    message.state?.let { _state.value = it }
                }
                pending.remove(message.id)?.complete(message)
            }
        }
    }

    private suspend fun request(
        command: String,
        level: Int? = null,
        mode: ControlMode? = null,
    ): Protocol.Message.Response {
        val id = nextId.getAndIncrement()
        val deferred = CompletableDeferred<Protocol.Message.Response>()
        pending[id] = deferred

        try {
            val payload = Protocol.encodeRequest(id, command, level, mode, token)
            withContext(Dispatchers.IO) {
                writeMutex.withLock {
                    val w = writer ?: throw IOException("not connected")
                    w.write(payload)
                    w.write("\n")
                    w.flush()
                }
            }
            return try {
                withTimeout(REQUEST_TIMEOUT_MS) { deferred.await() }
            } catch (e: TimeoutCancellationException) {
                // Report it as an ordinary I/O failure; the caller decides what to show.
                throw IOException("the PC did not answer in time", e)
            }
        } catch (e: IOException) {
            failPending(e.message ?: "write failed")
            throw e
        } finally {
            pending.remove(id)
        }
    }

    private fun failPending(reason: String) {
        val error = IOException(reason)
        pending.values.forEach { it.completeExceptionally(error) }
        pending.clear()
    }

    private fun closeSocket() {
        // Socket.close() unblocks a pending read; it does not block itself.
        try { writer?.close() } catch (_: IOException) { }
        try { socket?.close() } catch (_: IOException) { }
        writer = null
        socket = null
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 4_000
        const val REQUEST_TIMEOUT_MS = 4_000L
        const val MAX_BACKOFF_MS = 5_000L
        /**
         * Well inside the PC's 90 s idle timeout: an idle connected phone would otherwise be
         * dropped and have to reconnect every minute and a half.
         */
        const val DEFAULT_KEEP_ALIVE_INTERVAL_MS = 20_000L
    }
}
