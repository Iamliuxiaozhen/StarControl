package io.github.iamliuxiaozhen.starcontrol

import android.os.Bundle
import java.util.Locale
import android.view.View
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.snackbar.Snackbar
import io.github.iamliuxiaozhen.starcontrol.databinding.ActivityMainBinding
import io.github.iamliuxiaozhen.starcontrol.net.ConnectionStatus
import io.github.iamliuxiaozhen.starcontrol.net.DiscoveryClient
import io.github.iamliuxiaozhen.starcontrol.protocol.ControlMode
import io.github.iamliuxiaozhen.starcontrol.protocol.ControlState
import io.github.iamliuxiaozhen.starcontrol.protocol.DiscoveredServer
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val viewModel: MainViewModel by viewModels()

    /** Set while the UI updates widgets, so listener callbacks do not echo back to the PC. */
    private var suppressCallbacks = false
    private var scanJob: Job? = null
    private val starViews = mutableListOf<View>()
    private val levelButtons = mutableListOf<com.google.android.material.button.MaterialButton>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)

        buildStarRow()
        buildLevelSelector()
        bindInputs()
        observe()
    }

    // ---------------------------------------------------------------- view construction

    private fun buildStarRow() {
        val size = resources.getDimensionPixelSize(R.dimen.star_size)
        val gap = resources.getDimensionPixelSize(R.dimen.star_gap)
        for (index in 0 until ControlState.MAX_WANTED_LEVEL) {
            val view = View(this).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(size, size).apply { marginEnd = gap }
                setBackgroundResource(R.drawable.ic_star_outline)
                contentDescription = resources.getQuantityString(R.plurals.stars_format, index + 1, index + 1)
            }
            starViews += view
            binding.starRow.addView(view)
        }
    }

    private fun buildLevelSelector() {
        for (level in 0..ControlState.MAX_WANTED_LEVEL) {
            val button = com.google.android.material.button.MaterialButton(
                this,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle,
            ).apply {
                id = View.generateViewId()
                text = formatNumber(level)
                isAllCaps = false
                minWidth = 0
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    0,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f,
                ).apply { marginEnd = resources.getDimensionPixelSize(R.dimen.level_button_gap) }
                setOnClickListener { onLevelChosen(level) }
            }
            levelButtons += button
            binding.levelSelector.addView(button)
        }
        binding.levelSelector.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked || suppressCallbacks) return@addOnButtonCheckedListener
            val level = levelButtons.indexOfFirst { it.id == checkedId }
            if (level >= 0) onLevelChosen(level)
        }
    }

    private fun bindInputs() {
        binding.buttonConnect.setOnClickListener {
            if (viewModel.status.value is ConnectionStatus.Connected) {
                viewModel.disconnect()
            } else {
                connectFromInputs()
            }
        }

        binding.buttonScan.setOnClickListener { startScan() }

        binding.toolbar.setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.action_refresh) {
                viewModel.refresh()
                true
            } else {
                false
            }
        }

        binding.switchLocked.setOnCheckedChangeListener { _, checked ->
            if (!suppressCallbacks) viewModel.onModeSwitchChanged(ControlMode.LOCKED, checked)
        }
        binding.switchMax.setOnCheckedChangeListener { _, checked ->
            if (!suppressCallbacks) viewModel.onModeSwitchChanged(ControlMode.MAX, checked)
        }
        binding.switchNever.setOnCheckedChangeListener { _, checked ->
            if (!suppressCallbacks) viewModel.onModeSwitchChanged(ControlMode.NEVER, checked)
        }
    }

    private fun onLevelChosen(level: Int) = viewModel.onLevelTapped(level)

    // ---------------------------------------------------------------- connection

    private fun connectFromInputs() {
        val host = binding.inputHost.text?.toString()?.trim().orEmpty()
        val port = binding.inputPort.text?.toString()?.trim()?.toIntOrNull()
        if (host.isEmpty()) {
            binding.inputHostLayout.error = getString(R.string.server_host)
            return
        }
        if (port == null || port !in 1..65535) {
            binding.inputPortLayout.error = getString(R.string.server_invalid_port)
            return
        }
        binding.inputHostLayout.error = null
        binding.inputPortLayout.error = null
        viewModel.connect(host, port, binding.inputToken.text?.toString().orEmpty())
    }

    private fun startScan() {
        if (scanJob?.isActive == true) return
        binding.buttonScan.isEnabled = false
        binding.buttonScan.text = getString(R.string.action_scanning)
        scanJob = lifecycleScope.launch {
            val servers = try {
                DiscoveryClient.discover(this@MainActivity)
            } catch (e: Exception) {
                Snackbar.make(
                    binding.root,
                    getString(R.string.error_scan_failed, e.message ?: e.javaClass.simpleName),
                    Snackbar.LENGTH_LONG,
                ).show()
                emptyList<DiscoveredServer>()
            }
            binding.buttonScan.isEnabled = true
            binding.buttonScan.text = getString(R.string.action_scan)
            showDiscovered(servers)
        }
    }

    private fun showDiscovered(servers: List<DiscoveredServer>) {
        binding.discoveredList.removeAllViews()
        binding.cardDiscovered.visibility = View.VISIBLE
        binding.textNoServers.visibility = if (servers.isEmpty()) View.VISIBLE else View.GONE
        for (server in servers) {
            val button = com.google.android.material.button.MaterialButton(
                this,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle,
            ).apply {
                text = getString(R.string.discovered_entry, server.name, server.host, server.port)
                isAllCaps = false
                setOnClickListener {
                    binding.inputHost.setText(server.host)
                    binding.inputPort.setText(formatNumber(server.port))
                    viewModel.connect(server.host, server.port, binding.inputToken.text?.toString().orEmpty())
                }
            }
            binding.discoveredList.addView(button)
        }
    }

    // ---------------------------------------------------------------- state rendering

    private fun observe() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.status.collect { renderStatus(it) } }
                launch { viewModel.state.collect { renderState(it) } }
                launch { viewModel.settings.collect { renderSettings(it) } }
                launch { viewModel.busy.collect { binding.buttonConnect.isEnabled = !it } }
                launch {
                    viewModel.events.collect { event ->
                        val text = when (event) {
                            is UiEvent.Message -> event.text
                            is UiEvent.ServerError -> getString(R.string.error_generic, event.text)
                        }
                        Snackbar.make(binding.root, text, Snackbar.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun renderStatus(status: ConnectionStatus) {
        when (status) {
            is ConnectionStatus.Connected -> {
                binding.textConnection.text = getString(R.string.status_connected, status.host)
                binding.toolbar.subtitle = getString(R.string.status_connected, status.host)
                binding.buttonConnect.text = getString(R.string.action_disconnect)
                binding.inputHost.isEnabled = false
                binding.inputPort.isEnabled = false
                binding.inputToken.isEnabled = false
            }
            is ConnectionStatus.Connecting -> {
                binding.textConnection.text = getString(R.string.status_connecting, status.host)
                binding.toolbar.subtitle = getString(R.string.status_connecting, status.host)
                binding.buttonConnect.text = getString(R.string.action_disconnect)
                binding.inputHost.isEnabled = false
                binding.inputPort.isEnabled = false
                binding.inputToken.isEnabled = false
            }
            ConnectionStatus.Disconnected -> {
                binding.textConnection.text = getString(R.string.status_disconnected)
                binding.toolbar.subtitle = getString(R.string.status_disconnected)
                binding.buttonConnect.text = getString(R.string.action_connect)
                binding.inputHost.isEnabled = true
                binding.inputPort.isEnabled = true
                binding.inputToken.isEnabled = true
            }
        }
        setControlsEnabled(status is ConnectionStatus.Connected)
    }

    private fun setControlsEnabled(enabled: Boolean) {
        binding.switchLocked.isEnabled = enabled
        binding.switchMax.isEnabled = enabled
        binding.switchNever.isEnabled = enabled
        levelButtons.forEach { it.isEnabled = enabled }
        if (!enabled) {
            binding.textLevel.text = getString(R.string.error_not_connected)
        }
    }

    private fun renderState(state: ControlState?) {
        suppressCallbacks = true
        try {
            if (state == null) {
                binding.textLevel.text = getString(R.string.error_not_connected)
                return
            }

            val stars = state.wantedLevel.coerceIn(0, ControlState.MAX_WANTED_LEVEL)
            starViews.forEachIndexed { index, view ->
                view.setBackgroundResource(if (index < stars) R.drawable.ic_star else R.drawable.ic_star_outline)
            }
            binding.textLevel.text = if (stars == 0) {
                getString(R.string.no_stars)
            } else {
                resources.getQuantityString(R.plurals.stars_format, stars, stars)
            }

            binding.chipGame.text = getString(
                if (state.gameRunning) R.string.status_game_running else R.string.status_game_stopped,
            )
            binding.chipPlayer.text = getString(
                if (state.playerAlive) R.string.status_player_alive else R.string.status_player_dead,
            )
            binding.chipMode.text = modeLabel(state.mode)

            binding.switchLocked.isChecked = state.mode == ControlMode.LOCKED
            binding.switchMax.isChecked = state.mode == ControlMode.MAX
            binding.switchNever.isChecked = state.mode == ControlMode.NEVER

            binding.textNeverWarning.visibility =
                if (state.mode == ControlMode.NEVER) View.VISIBLE else View.GONE

            levelButtons.forEachIndexed { level, button ->
                val selected = when (state.mode) {
                    ControlMode.LOCKED -> level == state.lockedLevel
                    ControlMode.MAX -> level == state.maxLevel
                    else -> level == state.wantedLevel
                }
                button.isChecked = selected
            }
        } finally {
            suppressCallbacks = false
        }
    }

    private fun modeLabel(mode: ControlMode): String = when (mode) {
        ControlMode.LOCKED -> getString(R.string.mode_locked)
        ControlMode.MAX -> getString(R.string.mode_max)
        ControlMode.NEVER -> getString(R.string.mode_never)
        ControlMode.NORMAL -> getString(R.string.mode_section)
    }

    private fun formatNumber(value: Int): String = String.format(Locale.getDefault(), "%d", value)

    private fun renderSettings(settings: io.github.iamliuxiaozhen.starcontrol.settings.ServerSettings) {
        if (!binding.inputHost.isFocused) binding.inputHost.setText(settings.host)
        if (!binding.inputPort.isFocused) binding.inputPort.setText(formatNumber(settings.port))
        if (!binding.inputToken.isFocused) binding.inputToken.setText(settings.token)
    }
}
