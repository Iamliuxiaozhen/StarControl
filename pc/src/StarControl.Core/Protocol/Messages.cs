using System;
using System.Collections.Generic;
using StarControl.Core.Json;

namespace StarControl.Core.Protocol
{
    /// <summary>Stable error codes shared with the Android client (see docs/PROTOCOL.md).</summary>
    public static class ErrorCodes
    {
        public const string BadRequest = "bad_request";
        public const string UnknownCommand = "unknown_cmd";
        public const string InvalidLevel = "invalid_level";
        public const string InvalidMode = "invalid_mode";
        public const string ModeConflict = "mode_conflict";
        public const string Unauthorized = "unauthorized";
        public const string InternalError = "internal_error";
    }

    /// <summary>Command names understood by the PC server.</summary>
    public static class Commands
    {
        public const string GetState = "get_state";
        public const string SetLevel = "set_level";
        public const string SetMode = "set_mode";
        public const string Subscribe = "subscribe";
        public const string Unsubscribe = "unsubscribe";
        public const string Ping = "ping";
    }

    /// <summary>One parsed request line from the phone.</summary>
    public sealed class Request
    {
        public Request(long id, string command, int? level, string? mode, string? token)
        {
            Id = id;
            Command = command;
            Level = level;
            Mode = mode;
            Token = token;
        }

        public long Id { get; }

        public string Command { get; }

        /// <summary>Requested wanted level for <c>set_level</c> / <c>set_mode</c>.</summary>
        public int? Level { get; }

        /// <summary>Requested mode name for <c>set_mode</c>.</summary>
        public string? Mode { get; }

        public string? Token { get; }

        /// <summary>
        /// Parses one line of JSON. Throws <see cref="ProtocolException"/> when the line is not
        /// a well-formed request, so the server can answer with <c>bad_request</c>.
        /// </summary>
        public static Request Parse(string line)
        {
            object? root;
            try
            {
                root = Json.Json.Parse(line);
            }
            catch (JsonException ex)
            {
                throw new ProtocolException(ErrorCodes.BadRequest, "malformed JSON: " + ex.Message);
            }

            var map = root as IDictionary<string, object?>;
            if (map == null)
                throw new ProtocolException(ErrorCodes.BadRequest, "request must be a JSON object");

            long id;
            try
            {
                id = ControlState.GetLong(map, "id", null);
            }
            catch (FormatException ex)
            {
                throw new ProtocolException(ErrorCodes.BadRequest, ex.Message);
            }

            var cmd = ControlState.GetString(map, "cmd");
            if (string.IsNullOrEmpty(cmd))
                throw new ProtocolException(ErrorCodes.BadRequest, "missing field 'cmd'");

            int? level = null;
            if (map.ContainsKey("level") && map["level"] != null)
            {
                try
                {
                    level = ControlState.GetInt(map, "level", 0);
                }
                catch (FormatException ex)
                {
                    throw new ProtocolException(ErrorCodes.BadRequest, ex.Message);
                }
            }

            return new Request(id, cmd!, level, ControlState.GetString(map, "mode"), ControlState.GetString(map, "token"));
        }
    }

    /// <summary>Builds the JSON replies the phone expects.</summary>
    public static class Responses
    {
        public static string Ok(long id, ControlState? state)
        {
            var map = new Dictionary<string, object?>(StringComparer.Ordinal)
            {
                ["id"] = id,
                ["ok"] = true,
            };
            if (state != null) map["state"] = state.ToJsonObject();
            return Json.Json.Serialize(map);
        }

        public static string OkWithoutState(long id) => Ok(id, null);

        public static string Error(long id, string code, string message)
        {
            var map = new Dictionary<string, object?>(StringComparer.Ordinal)
            {
                ["id"] = id,
                ["ok"] = false,
                ["error"] = new Dictionary<string, object?>(StringComparer.Ordinal)
                {
                    ["code"] = code,
                    ["message"] = message,
                },
            };
            return Json.Json.Serialize(map);
        }

        /// <summary>Unsolicited state push for subscribed clients.</summary>
        public static string StateEvent(ControlState state)
        {
            var map = new Dictionary<string, object?>(StringComparer.Ordinal)
            {
                ["event"] = "state",
                ["state"] = state.ToJsonObject(),
            };
            return Json.Json.Serialize(map);
        }

        /// <summary>Reply to a UDP discovery probe.</summary>
        public static string Discovery(string name, int port)
        {
            var map = new Dictionary<string, object?>(StringComparer.Ordinal)
            {
                ["service"] = "starcontrol",
                ["version"] = ControlState.CurrentVersion,
                ["name"] = name,
                ["port"] = port,
                ["game"] = "GTA V",
            };
            return Json.Json.Serialize(map);
        }
    }

    /// <summary>Raised when a request cannot be served; maps 1:1 onto an error reply.</summary>
    public sealed class ProtocolException : Exception
    {
        public ProtocolException(string code, string message) : base(message)
        {
            Code = code;
        }

        public string Code { get; }
    }
}
