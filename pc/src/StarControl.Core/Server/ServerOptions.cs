using System;

namespace StarControl.Core.Server
{
    /// <summary>Configuration for <see cref="StarControlServer"/>.</summary>
    public sealed class ServerOptions
    {
        public const int DefaultControlPort = 47821;
        public const int DefaultDiscoveryPort = 47820;

        public ServerOptions()
        {
            Port = DefaultControlPort;
            DiscoveryPort = DefaultDiscoveryPort;
            DiscoveryEnabled = true;
            Name = Environment.MachineName;
            IdleTimeout = TimeSpan.FromSeconds(90);
            PushInterval = TimeSpan.FromMilliseconds(500);
        }

        /// <summary>TCP port the phone connects to.</summary>
        public int Port { get; set; }

        /// <summary>UDP port used for LAN discovery; ignored when disabled.</summary>
        public int DiscoveryPort { get; set; }

        public bool DiscoveryEnabled { get; set; }

        /// <summary>Host name shown by the Android discovery list.</summary>
        public string Name { get; set; }

        /// <summary>Optional shared secret. Empty disables authentication (default, LAN-only).</summary>
        public string Token { get; set; } = string.Empty;

        /// <summary>Connections that stay silent this long are closed.</summary>
        public TimeSpan IdleTimeout { get; set; }

        /// <summary>How often subscribed clients receive a state push when nothing changed.</summary>
        public TimeSpan PushInterval { get; set; }

        public bool RequiresToken => !string.IsNullOrEmpty(Token);

        internal void Validate()
        {
            // 0 means "let the OS pick a free port" — useful for tests and for users whose
            // default port is already taken; the bound port is exposed as BoundPort.
            if (Port < 0 || Port > 65535) throw new ArgumentOutOfRangeException(nameof(Port));
            if (DiscoveryPort < 1 || DiscoveryPort > 65535) throw new ArgumentOutOfRangeException(nameof(DiscoveryPort));
            if (IdleTimeout <= TimeSpan.Zero) throw new ArgumentOutOfRangeException(nameof(IdleTimeout));
            if (PushInterval <= TimeSpan.Zero) throw new ArgumentOutOfRangeException(nameof(PushInterval));
        }
    }
}
