using System;
using System.Collections.Generic;

namespace StarControl.Core.Protocol
{
    /// <summary>
    /// The three special control modes. Exactly one mode is active at any time;
    /// <see cref="Normal"/> means "let GTA V manage the wanted level itself".
    /// </summary>
    public enum ControlMode
    {
        Normal = 0,
        Locked = 1,
        Max = 2,
        Never = 3,
    }

    public static class ControlModes
    {
        public const string NormalName = "normal";
        public const string LockedName = "locked";
        public const string MaxName = "max";
        public const string NeverName = "never";

        /// <summary>Wire names, stable across protocol versions.</summary>
        public static IReadOnlyList<string> All { get; } = new[] { NormalName, LockedName, MaxName, NeverName };

        public static string ToWire(ControlMode mode)
        {
            switch (mode)
            {
                case ControlMode.Normal: return NormalName;
                case ControlMode.Locked: return LockedName;
                case ControlMode.Max: return MaxName;
                case ControlMode.Never: return NeverName;
                default: throw new ArgumentOutOfRangeException(nameof(mode));
            }
        }

        public static bool TryParse(string? wire, out ControlMode mode)
        {
            switch (wire)
            {
                case NormalName: mode = ControlMode.Normal; return true;
                case LockedName: mode = ControlMode.Locked; return true;
                case MaxName: mode = ControlMode.Max; return true;
                case NeverName: mode = ControlMode.Never; return true;
                default: mode = ControlMode.Normal; return false;
            }
        }
    }

    /// <summary>
    /// Immutable snapshot of everything the phone needs to render the screen.
    /// </summary>
    public sealed class ControlState
    {
        public const int CurrentVersion = 1;
        public const int MinLevel = 0;
        public const int MaxWantedLevel = 5;

        public ControlState(
            int wantedLevel,
            ControlMode mode,
            int lockedLevel,
            int maxLevel,
            bool gameRunning,
            bool playerAlive,
            long timestamp)
        {
            WantedLevel = ClampLevel(wantedLevel);
            Mode = mode;
            LockedLevel = ClampLevel(lockedLevel);
            MaxLevel = ClampLevel(maxLevel);
            GameRunning = gameRunning;
            PlayerAlive = playerAlive;
            Timestamp = timestamp;
        }

        public int WantedLevel { get; }

        public ControlMode Mode { get; }

        public int LockedLevel { get; }

        public int MaxLevel { get; }

        public bool GameRunning { get; }

        public bool PlayerAlive { get; }

        /// <summary>Unix time (seconds) when the PC produced this snapshot.</summary>
        public long Timestamp { get; }

        public static int ClampLevel(int level)
        {
            if (level < MinLevel) return MinLevel;
            if (level > MaxWantedLevel) return MaxWantedLevel;
            return level;
        }

        public static bool IsValidLevel(int level) => level >= MinLevel && level <= MaxWantedLevel;

        /// <summary>Value equality, used to decide whether a state push is needed.</summary>
        public bool IsEquivalentTo(ControlState? other)
        {
            if (other == null) return false;
            return WantedLevel == other.WantedLevel
                && Mode == other.Mode
                && LockedLevel == other.LockedLevel
                && MaxLevel == other.MaxLevel
                && GameRunning == other.GameRunning
                && PlayerAlive == other.PlayerAlive;
        }

        public Dictionary<string, object?> ToJsonObject()
        {
            return new Dictionary<string, object?>(StringComparer.Ordinal)
            {
                ["version"] = CurrentVersion,
                ["wantedLevel"] = WantedLevel,
                ["mode"] = ControlModes.ToWire(Mode),
                ["lockedLevel"] = LockedLevel,
                ["maxLevel"] = MaxLevel,
                ["gameRunning"] = GameRunning,
                ["playerAlive"] = PlayerAlive,
                ["timestamp"] = Timestamp,
            };
        }

        public static ControlState FromJsonObject(IDictionary<string, object?> map)
        {
            if (map == null) throw new FormatException("state must be an object");

            if (!ControlModes.TryParse(GetString(map, "mode"), out var mode))
                throw new FormatException("unknown mode");

            return new ControlState(
                wantedLevel: GetInt(map, "wantedLevel", defaultValue: 0),
                mode: mode,
                lockedLevel: GetInt(map, "lockedLevel", defaultValue: 0),
                maxLevel: GetInt(map, "maxLevel", defaultValue: MaxWantedLevel),
                gameRunning: GetBool(map, "gameRunning", defaultValue: false),
                playerAlive: GetBool(map, "playerAlive", defaultValue: false),
                timestamp: GetLong(map, "timestamp", defaultValue: 0));
        }

        internal static string? GetString(IDictionary<string, object?> map, string key)
        {
            if (!map.TryGetValue(key, out var value) || value == null) return null;
            return value as string;
        }

        internal static int GetInt(IDictionary<string, object?> map, string key, int defaultValue)
        {
            var value = GetNullableLong(map, key);
            if (!value.HasValue) return defaultValue;
            if (value.Value < int.MinValue || value.Value > int.MaxValue)
                throw new FormatException("integer out of range for '" + key + "'");
            return (int)value.Value;
        }

        /// <summary>Reads an integer field, or returns null when it is absent.</summary>
        internal static long? GetNullableLong(IDictionary<string, object?> map, string key)
        {
            if (!map.TryGetValue(key, out var value) || value == null) return null;
            return CoerceLong(value, key);
        }

        internal static long GetLong(IDictionary<string, object?> map, string key, long? defaultValue)
        {
            var value = GetNullableLong(map, key);
            if (value.HasValue) return value.Value;
            if (defaultValue.HasValue) return defaultValue.Value;
            throw new FormatException("missing field '" + key + "'");
        }

        private static long CoerceLong(object value, string key)
        {
            if (value is long l) return l;
            if (value is int i) return i;
            if (value is double d && d == Math.Floor(d) && !double.IsInfinity(d))
                return (long)d;
            throw new FormatException("field '" + key + "' must be an integer");
        }

        internal static bool GetBool(IDictionary<string, object?> map, string key, bool defaultValue)
        {
            if (!map.TryGetValue(key, out var value) || value == null) return defaultValue;
            if (value is bool b) return b;
            throw new FormatException("field '" + key + "' must be a boolean");
        }
    }
}
