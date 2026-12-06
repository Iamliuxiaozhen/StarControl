using System;
using System.Threading;
using StarControl.Core.Core;
using StarControl.Core.Server;

namespace StarControl.Cli
{
    /// <summary>
    /// Console host used for testing the server without GTA V running.
    ///
    /// The wanted level is simulated: a background thread ticks at the same rate the game
    /// script would (every 100 ms) and applies whatever <see cref="WantedController"/> asks
    /// for, so the phone sees exactly the behaviour it would see in the game.
    /// </summary>
    internal static class Program
    {
        private static bool _simulate = true;

        private static int Main(string[] args)
        {
            var options = new ServerOptions();
            var controller = new WantedController();

            for (var i = 0; i < args.Length; i++)
            {
                switch (args[i])
                {
                    case "--port" when i + 1 < args.Length:
                        options.Port = int.Parse(args[++i]);
                        break;
                    case "--name" when i + 1 < args.Length:
                        options.Name = args[++i];
                        break;
                    case "--token" when i + 1 < args.Length:
                        options.Token = args[++i];
                        break;
                    case "--no-simulate":
                        _simulate = false;
                        break;
                    case "--help":
                        Console.WriteLine("usage: StarControl.Cli [--port N] [--name NAME] [--token SECRET] [--no-simulate]");
                        Console.WriteLine("  --no-simulate   do not fake a running game (gameRunning stays false)");
                        return 0;
                    default:
                        Console.Error.WriteLine("unknown argument: " + args[i]);
                        return 2;
                }
            }

            using var server = new StarControlServer(controller, options, Console.WriteLine);
            server.Start();
            Console.WriteLine($"StarControl test server '{options.Name}' ready on port {server.BoundPort}. Ctrl+C to stop.");

            var quitting = new ManualResetEventSlim(false);
            Console.CancelKeyPress += (_, e) =>
            {
                e.Cancel = true;
                quitting.Set();
            };

            if (_simulate)
            {
                RunSimulatedGame(controller, quitting);
            }
            else
            {
                quitting.Wait();
            }

            return 0;
        }

        /// <summary>Pretends to be GTA V: ticks the controller and plays back the result.</summary>
        private static void RunSimulatedGame(WantedController controller, ManualResetEventSlim quitting)
        {
            var live = 0;
            var timer = new Timer(_ =>
            {
                try
                {
                    var target = controller.Apply(live, gameRunning: true, playerAlive: true);
                    if (target.HasValue)
                    {
                        Console.WriteLine($"  [sim] wanted level -> {target.Value}");
                        live = target.Value;
                    }
                }
                catch (Exception ex)
                {
                    Console.WriteLine("  [sim] tick failed: " + ex.Message);
                }
            }, null, TimeSpan.Zero, TimeSpan.FromMilliseconds(100));

            quitting.Wait();
            timer.Dispose();
            controller.ReportGameInactive();
        }
    }
}
