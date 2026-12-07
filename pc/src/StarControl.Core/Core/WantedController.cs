using System;
using StarControl.Core.Protocol;

namespace StarControl.Core.Core
{
    /// <summary>
    /// Holds the control settings and turns them into a wanted level for the game to apply.
    ///
    /// The class is deliberately free of any GTA/ScriptHookVDotNet dependency: the game script
    /// feeds it the live wanted level once per tick and writes back <see cref="Apply"/>'s result,
    /// while the TCP server only ever calls <see cref="Snapshot"/>.
    ///
    /// Thread-safe: the server thread and the game thread share one instance.
    /// </summary>
    public sealed class WantedController
    {
        private readonly object _gate = new object();

        private ControlMode _mode = ControlMode.Normal;
        private int _lockedLevel = 1;
        private int _maxLevel = ControlState.MaxWantedLevel;

        /// <summary>One-shot explicit level request from <c>set_level</c>.</summary>
        private int? _pendingLevel;

        /// <summary>Description of the last request that came in over the network, if unread.</summary>
        private string? _pendingRemoteNotice;

        private int _liveWantedLevel;
        private bool _gameRunning;
        private bool _playerAlive;
        private long _lastGameTickUtc;

        public ControlMode Mode
        {
            get { lock (_gate) return _mode; }
        }

        public int LockedLevel
        {
            get { lock (_gate) return _lockedLevel; }
        }

        public int MaxLevel
        {
            get { lock (_gate) return _maxLevel; }
        }

        /// <summary>
        /// Applies a <c>set_mode</c> request. <paramref name="level"/> is used by
        /// <see cref="ControlMode.Locked"/> (target) and <see cref="ControlMode.Max"/> (cap);
        /// when omitted the previously stored value is kept.
        /// </summary>
        /// <param name="mode">Mode to switch to.</param>
        /// <param name="level">Target level for <c>locked</c> / cap for <c>max</c>.</param>
        /// <param name="fromNetwork">
        /// True when the change came from the phone. Only those queue a HUD notice; a local
        /// hotkey reports itself, and announcing it twice would show two subtitles.
        /// </param>
        public void SetMode(ControlMode mode, int? level, bool fromNetwork = false)
        {
            if (level.HasValue && !ControlState.IsValidLevel(level.Value))
                throw new ProtocolException(ErrorCodes.InvalidLevel, "level must be 0..5");

            lock (_gate)
            {
                switch (mode)
                {
                    case ControlMode.Locked:
                        if (level.HasValue) _lockedLevel = level.Value;
                        break;
                    case ControlMode.Max:
                        if (level.HasValue) _maxLevel = level.Value;
                        break;
                    default:
                        break;
                }
                _mode = mode;
                _pendingLevel = null;
                if (fromNetwork) _pendingRemoteNotice = DescribeModeChangeLocked();
            }
        }

        /// <summary>
        /// Applies a <c>set_level</c> request. Returns the level the game should be moved to
        /// (after clamping to the active mode) and records it as a pending tick write.
        /// </summary>
        public int SetLevel(int level, bool fromNetwork = false)
        {
            if (!ControlState.IsValidLevel(level))
                throw new ProtocolException(ErrorCodes.InvalidLevel, "level must be 0..5");

            lock (_gate)
            {
                if (_mode == ControlMode.Never)
                    throw new ProtocolException(
                        ErrorCodes.ModeConflict,
                        "never wanted mode is active; turn it off before setting a level");

                if (_mode == ControlMode.Locked)
                {
                    // In locked mode the target level *is* the state, no one-shot write needed.
                    _lockedLevel = level;
                    _pendingLevel = null;
                    return level;
                }

                if (_mode == ControlMode.Max && level > _maxLevel) level = _maxLevel;
                _pendingLevel = level;
                if (fromNetwork) _pendingRemoteNotice = "wanted level set to " + level;
                return level;
            }
        }

        /// <summary>
        /// Returns and clears the description of the most recent remote change, so the game
        /// script can show the player what the phone just did. Null when nothing is pending.
        /// </summary>
        public string? ConsumeRemoteNotice()
        {
            lock (_gate)
            {
                var notice = _pendingRemoteNotice;
                _pendingRemoteNotice = null;
                return notice;
            }
        }

        private string DescribeModeChangeLocked()
        {
            switch (_mode)
            {
                case ControlMode.Locked:
                    return "locked at " + _lockedLevel + " star(s)";
                case ControlMode.Max:
                    return "max wanted level " + _maxLevel + " star(s)";
                case ControlMode.Never:
                    return "never wanted on";
                default:
                    return "modes off, GTA controls the stars";
            }
        }

        /// <summary>
        /// Called once per game tick with the live wanted level.
        /// Returns the level to write back, or <c>null</c> when the game already shows it.
        /// </summary>
        public int? Apply(int liveWantedLevel, bool gameRunning, bool playerAlive)
        {
            lock (_gate)
            {
                _liveWantedLevel = ControlState.ClampLevel(liveWantedLevel);
                _gameRunning = gameRunning;
                _playerAlive = playerAlive;
                _lastGameTickUtc = DateTimeOffset.UtcNow.ToUnixTimeSeconds();

                // A one-shot set_level request wins for exactly one tick: writing it makes the
                // live value match on the next tick, after which the active mode takes over again.
                int target;
                if (_pendingLevel.HasValue)
                {
                    target = _pendingLevel.Value;
                    _pendingLevel = null;
                }
                else
                {
                    target = ComputeTargetLocked(_liveWantedLevel);
                }

                return target == _liveWantedLevel ? (int?)null : target;
            }
        }

        /// <summary>Current settings translated into the enforced wanted level.</summary>
        public int ComputeTarget(int liveWantedLevel)
        {
            lock (_gate)
            {
                _liveWantedLevel = ControlState.ClampLevel(liveWantedLevel);
                return ComputeTargetLocked(_liveWantedLevel);
            }
        }

        private int ComputeTargetLocked(int live)
        {
            switch (_mode)
            {
                case ControlMode.Never:
                    return 0;
                case ControlMode.Locked:
                    return _lockedLevel;
                case ControlMode.Max:
                    return live > _maxLevel ? _maxLevel : live;
                default:
                    return live;
            }
        }

        /// <summary>
        /// Reports that the game is temporarily not ticking (pause menu, loading screen).
        /// The last known wanted level and any pending request are kept, so leaving the menu
        /// resumes exactly where the player left off.
        /// </summary>
        public void ReportGamePaused()
        {
            lock (_gate)
            {
                _gameRunning = false;
                _playerAlive = false;
            }
        }

        /// <summary>Reports that the script is shutting down; discards pending requests.</summary>
        public void ReportGameInactive()
        {
            lock (_gate)
            {
                _gameRunning = false;
                _playerAlive = false;
                _pendingLevel = null;
            }
        }

        /// <summary>
        /// The level the phone should display: a freshly requested level until the game has
        /// applied it, the locked target while locked, otherwise whatever the game reports.
        /// </summary>
        private int DisplayLevelLocked()
        {
            // While the game is paused or gone, a queued request has not reached the game yet,
            // so reporting it would show a star count the player cannot see on screen.
            if (_mode == ControlMode.Never) return 0;
            if (_gameRunning && _pendingLevel.HasValue) return _pendingLevel.Value;
            if (_mode == ControlMode.Locked) return _lockedLevel;
            return _liveWantedLevel;
        }

        /// <summary>Snapshot for <c>get_state</c> replies and push events.</summary>
        public ControlState Snapshot()
        {
            lock (_gate)
            {
                return new ControlState(
                    wantedLevel: DisplayLevelLocked(),
                    mode: _mode,
                    lockedLevel: _lockedLevel,
                    maxLevel: _maxLevel,
                    gameRunning: _gameRunning,
                    playerAlive: _playerAlive,
                    timestamp: DateTimeOffset.UtcNow.ToUnixTimeSeconds());
            }
        }
    }
}
