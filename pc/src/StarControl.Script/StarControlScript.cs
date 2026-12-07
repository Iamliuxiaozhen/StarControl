using System;
using System.Collections.Generic;
using System.Globalization;
using Keys = System.Windows.Forms.Keys;
using GTA;
using GTA.UI;
using StarControl.Core.Core;
using StarControl.Core.Protocol;
using StarControl.Core.Server;

namespace StarControl.Gta
{
    /// <summary>
    /// ScriptHookVDotNet entry point.
    ///
    /// Responsibilities:
    ///   * own the <see cref="WantedController"/> and the <see cref="StarControlServer"/>;
    ///   * once per tick, read GTA's live wanted level, let the controller decide what it
    ///     should be, and write the result back;
    ///   * provide in-game hotkeys so the player can control the same features with the
    ///     keyboard, mirroring what the phone app does.
    ///
    /// Everything protocol-related lives in StarControl.Core so it can be unit tested
    /// without a running copy of GTA V.
    /// </summary>
    public sealed class StarControlScript : Script
    {
        private readonly WantedController _controller = new WantedController();
        private readonly ServerOptions _serverOptions;
        private readonly ScriptSettings _settings;

        private readonly HashSet<Keys> _keysHeldLastFrame = new HashSet<Keys>();

        /// <summary>Hotkeys resolved once at start-up; editing the INI takes effect on restart.</summary>
        private readonly Dictionary<string, Keys> _hotkeys = new Dictionary<string, Keys>(StringComparer.Ordinal);

        private StarControlServer? _server;
        private bool _running;

        public StarControlScript()
        {
            _settings = LoadSettings();

            _serverOptions = new ServerOptions
            {
                Name = _settings.GetValue("Server", "Name", Environment.MachineName),
                Port = _settings.GetValue("Server", "Port", ServerOptions.DefaultControlPort),
                DiscoveryPort = _settings.GetValue("Server", "DiscoveryPort", ServerOptions.DefaultDiscoveryPort),
                DiscoveryEnabled = _settings.GetValue("Server", "Discovery", true),
                Token = _settings.GetValue("Server", "Token", string.Empty),
            };

            // ScriptHookVDotNet's Interval is in milliseconds, 0 meaning "every frame".
            // Enforcement has to run every frame, otherwise a wanted level the game raised
            // between two ticks would flash on screen.
            Interval = Math.Max(0, _settings.GetValue("General", "TickIntervalMs", 0));
            LoadHotkeys();

            try
            {
                _server = new StarControlServer(_controller, _serverOptions, Log);
                _server.Start();
                Notification.Show("~g~StarControl~w~ is running. Phone port " + _server.BoundPort + ".");
            }
            catch (Exception ex)
            {
                Log("failed to start server: " + ex);
                Notification.Show("~r~StarControl~w~ could not start: " + ex.Message);
            }

            Tick += OnTick;
            Aborted += OnAborted;
            _running = true;
        }

        /// <summary>
        /// Reads the INI that ScriptHookVDotNet places next to the script
        /// (<c>scripts\StarControl.ini</c>), writing every default back so the file is
        /// self-documenting on first run.
        /// </summary>
        private ScriptSettings LoadSettings()
        {
            var settings = Settings;
            // Persist a template on first run so users can discover the options.
            settings.SetValue("General", "TickIntervalMs", settings.GetValue("General", "TickIntervalMs", 0));
            settings.SetValue("Server", "Name", settings.GetValue("Server", "Name", Environment.MachineName));
            settings.SetValue("Server", "Port", settings.GetValue("Server", "Port", ServerOptions.DefaultControlPort));
            settings.SetValue("Server", "DiscoveryPort", settings.GetValue("Server", "DiscoveryPort", ServerOptions.DefaultDiscoveryPort));
            settings.SetValue("Server", "Discovery", settings.GetValue("Server", "Discovery", true));
            settings.SetValue("Server", "Token", settings.GetValue("Server", "Token", string.Empty));

            settings.SetValue("Hotkeys", "Increase", settings.GetValue("Hotkeys", "Increase", Keys.Add.ToString()));
            settings.SetValue("Hotkeys", "Decrease", settings.GetValue("Hotkeys", "Decrease", Keys.Subtract.ToString()));
            settings.SetValue("Hotkeys", "Max", settings.GetValue("Hotkeys", "Max", Keys.NumPad5.ToString()));
            settings.SetValue("Hotkeys", "Clear", settings.GetValue("Hotkeys", "Clear", Keys.Multiply.ToString()));
            settings.SetValue("Hotkeys", "ToggleLock", settings.GetValue("Hotkeys", "ToggleLock", Keys.NumPad1.ToString()));
            settings.SetValue("Hotkeys", "ToggleMaxMode", settings.GetValue("Hotkeys", "ToggleMaxMode", Keys.NumPad2.ToString()));
            settings.SetValue("Hotkeys", "ToggleNever", settings.GetValue("Hotkeys", "ToggleNever", Keys.NumPad3.ToString()));
            settings.SetValue("Hotkeys", "CycleMaxLevel", settings.GetValue("Hotkeys", "CycleMaxLevel", Keys.NumPad4.ToString()));
            settings.Save();
            return settings;
        }

        private void LoadHotkeys()
        {
            _hotkeys["Increase"] = ReadKey("Increase", Keys.Add);
            _hotkeys["Decrease"] = ReadKey("Decrease", Keys.Subtract);
            _hotkeys["Max"] = ReadKey("Max", Keys.NumPad5);
            _hotkeys["Clear"] = ReadKey("Clear", Keys.Multiply);
            _hotkeys["ToggleLock"] = ReadKey("ToggleLock", Keys.NumPad1);
            _hotkeys["ToggleMaxMode"] = ReadKey("ToggleMaxMode", Keys.NumPad2);
            _hotkeys["ToggleNever"] = ReadKey("ToggleNever", Keys.NumPad3);
            _hotkeys["CycleMaxLevel"] = ReadKey("CycleMaxLevel", Keys.NumPad4);
        }

        private Keys ReadKey(string name, Keys fallback)
        {
            var raw = _settings.GetValue("Hotkeys", name, fallback.ToString());
            if (Enum.TryParse(raw, ignoreCase: true, out Keys parsed) && parsed != Keys.None)
                return parsed;

            Log("hotkey '" + name + "' is not a valid key name ('" + raw + "'); using " + fallback);
            return fallback;
        }

        private void OnTick(object sender, EventArgs e)
        {
            if (!_running) return;

            // A script exception would take the whole script down; the phone must never be able
            // to cause that, and neither should an unexpected game state.
            try
            {
                TickOnce();
            }
            catch (Exception ex)
            {
                Log("tick failed: " + ex);
            }
        }

        private void TickOnce()
        {
            var paused = Game.IsPaused || Game.IsLoading;
            var player = Game.Player;
            var alive = !paused && player != null && player.IsAlive;
            var live = paused ? 0 : player?.WantedLevel ?? 0;

            if (paused)
            {
                // On a menu / loading screen the game does not tick, so the phone should not
                // claim the player is live. Requests queued meanwhile are kept.
                _controller.ReportGamePaused();
                return;
            }

            var target = _controller.Apply(live, gameRunning: true, playerAlive: alive);
            if (target.HasValue && player != null)
            {
                player.WantedLevel = target.Value;
            }

            // Show what the phone just did; local hotkeys announce themselves directly.
            var notice = _controller.ConsumeRemoteNotice();
            if (notice != null) ShowInline(notice);

            HandleHotkeys(live);
        }

        /// <summary>
        /// Polls the configured hotkeys. GTA reports a key as "pressed" for the whole time it is
        /// held, so edges are derived by diffing against the previous frame.
        /// </summary>
        private void HandleHotkeys(int live)
        {
            var pressed = CollectPressedKeys();

            if (WasJustPressed(pressed, "Increase", Keys.Add))
                TrySetLevel(Math.Min(live + 1, ControlState.MaxWantedLevel));
            if (WasJustPressed(pressed, "Decrease", Keys.Subtract))
                TrySetLevel(Math.Max(live - 1, 0));
            if (WasJustPressed(pressed, "Max", Keys.NumPad5))
                TrySetLevel(ControlState.MaxWantedLevel);
            if (WasJustPressed(pressed, "Clear", Keys.Multiply))
                TrySetLevel(0);

            if (WasJustPressed(pressed, "ToggleLock", Keys.NumPad1))
            {
                if (_controller.Mode == ControlMode.Locked)
                    SetMode(ControlMode.Normal, null, "Locked mode off");
                else
                    SetMode(ControlMode.Locked, live, "Locked at " + live + " star(s)");
            }

            if (WasJustPressed(pressed, "ToggleMaxMode", Keys.NumPad2))
            {
                if (_controller.Mode == ControlMode.Max)
                    SetMode(ControlMode.Normal, null, "Max mode off");
                else
                    SetMode(ControlMode.Max, _controller.MaxLevel, "Max mode at " + _controller.MaxLevel + " star(s)");
            }

            if (WasJustPressed(pressed, "ToggleNever", Keys.NumPad3))
            {
                if (_controller.Mode == ControlMode.Never)
                    SetMode(ControlMode.Normal, null, "Never wanted off");
                else
                    SetMode(ControlMode.Never, null, "Never wanted on");
            }

            if (WasJustPressed(pressed, "CycleMaxLevel", Keys.NumPad4))
            {
                var next = (_controller.MaxLevel + 1) % (ControlState.MaxWantedLevel + 1);
                _controller.SetMode(ControlMode.Max, next);
                ShowInline("Max wanted level set to " + next);
            }

            _keysHeldLastFrame.Clear();
            foreach (var key in pressed) _keysHeldLastFrame.Add(key);
        }

        private static HashSet<Keys> CollectPressedKeys()
        {
            var pressed = new HashSet<Keys>();
            foreach (Keys key in Enum.GetValues(typeof(Keys)))
            {
                if (Game.IsKeyPressed(key)) pressed.Add(key);
            }
            return pressed;
        }

        private bool WasJustPressed(HashSet<Keys> pressedNow, string settingName, Keys fallback)
        {
            var key = _hotkeys.TryGetValue(settingName, out var configured) ? configured : fallback;
            return pressedNow.Contains(key) && !_keysHeldLastFrame.Contains(key);
        }

        private void TrySetLevel(int level)
        {
            try
            {
                var effective = _controller.SetLevel(level);
                ShowInline("Wanted level set to " + effective);
            }
            catch (ProtocolException ex)
            {
                ShowInline(ex.Message);
            }
        }

        private void SetMode(ControlMode mode, int? level, string message)
        {
            try
            {
                _controller.SetMode(mode, level);
                ShowInline(message);
            }
            catch (ProtocolException ex)
            {
                ShowInline(ex.Message);
            }
        }

        private static void ShowInline(string message)
        {
            Screen.ShowSubtitle("~g~StarControl~w~: " + message, 2000);
        }

        private void OnAborted(object sender, EventArgs e)
        {
            _running = false;
            _controller.ReportGameInactive();
            _server?.Dispose();
            _server = null;
        }

        private static void Log(string message)
        {
            try
            {
                var line = DateTime.Now.ToString("HH:mm:ss", CultureInfo.InvariantCulture) + " " + message;
                System.IO.File.AppendAllText("StarControl.log", line + Environment.NewLine);
            }
            catch
            {
                // Logging must never take the game down.
            }
        }
    }
}
