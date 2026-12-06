using System;
using System.Threading;
using StarControl.Core.Core;
using StarControl.Core.Server;

namespace StarControl.Cli
{
    /// <summary>
    /// Console host used for testing the server without GTA V running.
    /// The wanted level is simulated and logged instead of being written to a game.
    /// </summary>
    internal static class Program
    {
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
                    case "--help":
                        Console.WriteLine("usage: StarControl.Cli [--port N] [--name NAME] [--token SECRET]");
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
            quitting.Wait();

            return 0;
        }
    }
}
