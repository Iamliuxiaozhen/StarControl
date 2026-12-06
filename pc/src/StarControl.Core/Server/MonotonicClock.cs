using System;
using System.Diagnostics;

namespace StarControl.Core.Server
{
    /// <summary>
    /// Monotonic millisecond clock. <c>Environment.TickCount64</c> is not available on
    /// .NET Framework 4.8, which the GTA V script targets, so the server uses a Stopwatch.
    /// </summary>
    internal static class MonotonicClock
    {
        private static readonly Stopwatch Watch = Stopwatch.StartNew();

        public static long NowMs => Watch.ElapsedMilliseconds;
    }
}
