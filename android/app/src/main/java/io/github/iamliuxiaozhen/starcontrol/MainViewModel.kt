package io.github.iamliuxiaozhen.starcontrol

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.iamliuxiaozhen.starcontrol.net.ConnectionStatus
import io.github.iamliuxiaozhen.starcontrol.net.StarControlClient
import io.github.iamliuxiaozhen.starcontrol.protocol.ControlMode
import io.github.iamliuxiaozhen.starcontrol.protocol.ControlState
import io.github.iamliuxiaozhen.starcontrol.settings.ServerSettings
import io.github.iamliuxiaozhen.starcontrol.settings.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One-shot message for a snackbar; always a problem the user should know about. */
data class UiEvent(val text: String)

/**
 * Single source of truth for the control screen: owns the TCP client, remembers the last
 * server the user connected to, and exposes the remote state as plain StateFlows.
 */
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsStore = SettingsStore(application)
    private val client = StarControlClient(viewModelScope)

    val status: StateFlow<ConnectionStatus> = client.status
    val state: StateFlow<ControlState?> = client.state

    private val _settings = MutableStateFlow(settingsStore.load())
    val settings: StateFlow<ServerSettings> = _settings.asStateFlow()

    private val requestGate = Mutex()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    /** Level chosen by the star selector while no state is available yet. */
    private val _draftLevel = MutableStateFlow(0)
    val draftLevel: StateFlow<Int> = _draftLevel.asStateFlow()

    init {
        viewModelScope.launch {
            client.errors.collect { _events.send(UiEvent(it)) }
        }
        // Reconnect automatically to the server used last time.
        val saved = _settings.value
        if (saved.autoConnect && saved.host.isNotBlank()) {
            client.connect(saved.host, saved.port, saved.token)
        }
    }

    fun connect(host: String, port: Int, token: String) {
        val normalized = host.trim()
        if (normalized.isEmpty()) return
        saveSettings(_settings.value.copy(host = normalized, port = port, token = token))
        client.connect(normalized, port, token)
    }

    fun disconnect() {
        client.stop()
    }

    fun saveSettings(settings: ServerSettings) {
        _settings.value = settings
        settingsStore.save(settings)
    }

    /** Applies a star tap, respecting what the active mode means the level is for. */
    fun onLevelTapped(level: Int) {
        _draftLevel.value = level.coerceIn(0, ControlState.MAX_WANTED_LEVEL)
        runIntent(ControlIntent.forLevelTap(state.value, level))
    }

    fun onModeSwitchChanged(mode: ControlMode, enabled: Boolean) {
        runIntent(ControlIntent.forModeSwitch(mode, enabled, state.value, _draftLevel.value))
    }

    fun setMode(mode: ControlMode, level: Int? = null) {
        runIntent(ControlIntent(listOf(ControlIntent.Step.SetMode(mode, level))))
    }

    private fun runIntent(intent: ControlIntent) {
        if (intent.steps.isEmpty()) return
        runRemote {
            // Steps must be ordered: e.g. switching never-wanted off has to land before set_level.
            for (step in intent.steps) {
                when (step) {
                    is ControlIntent.Step.SetLevel -> client.setLevel(step.level)
                    is ControlIntent.Step.SetMode -> client.setMode(step.mode, step.level)
                }
            }
        }
    }

    fun refresh() {
        runRemote { client.refresh() }
    }

    /**
     * Runs one request sequence. Intents are serialised: quick successive taps must reach the
     * PC in the order the user made them (a "turn never-wanted off, then set 2 stars" pair
     * would otherwise race and leave the mode on).
     */
    private fun runRemote(block: suspend () -> Unit) {
        viewModelScope.launch {
            requestGate.withLock {
                _busy.value = true
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _events.send(UiEvent(humanMessage(e)))
                } finally {
                    _busy.value = false
                }
            }
        }
    }

    private fun humanMessage(e: Exception): String =
        e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName

    override fun onCleared() {
        super.onCleared()
        client.stop()
    }
}
