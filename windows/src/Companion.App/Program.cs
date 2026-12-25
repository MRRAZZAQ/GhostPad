using System.Net;
using System.ComponentModel;
using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Runtime.Versioning;
using System.Security.Principal;
using System.Net.NetworkInformation;
using Companion.Core;
using Companion.Net;
using Companion.Protocol;
using Companion.VirtualPad;

namespace Companion.App;

internal static class Program
{
    [SupportedOSPlatform("windows10.0.26100")]
    private static async Task<int> Main(string[] args)
    {
        DisableQuickEdit();

        if (args.Length == 1 && (args[0] is "--help" or "-h"))
        {
            PrintUsage();
            return 0;
        }

        if (!args.Contains("--null-backend") && !IsAdministrator())
            return RelaunchElevated(args);

        try
        {
            Options options = Options.Parse(args);
            using var logger = new ConsoleLogger(LogLevel.Info, options.LogPath);
            var sessions = new SessionManager(options.Pin, logger);
            using IVirtualPadBackend backend = options.UseNullBackend
                ? new NullVirtualPadBackend()
                : new HidMaestroVirtualPadBackend();
            using var companion = new UdpCompanion(
                sessions,
                backend,
                logger,
                options.PcName,
                options.Port);

            using var shutdown = new CancellationTokenSource();
            Console.CancelKeyPress += (_, eventArgs) =>
            {
                eventArgs.Cancel = true;
                shutdown.Cancel();
            };

            companion.Start();
            PrintStartup(options, companion);

            using var statusTimer = new PeriodicTimer(TimeSpan.FromSeconds(5));
            try
            {
                while (await statusTimer.WaitForNextTickAsync(shutdown.Token))
                {
                    StatsSnapshot stats = companion.GetStatistics();
                    CompanionSession? session = sessions.ActiveSession;
                    logger.Info(
                        "Status",
                        session is null
                            ? $"Idle; received={stats.PacketsReceived} dropped={stats.PacketsDropped}"
                            : $"Session {session.Id}; rtt={stats.LastRttMs ?? 0} ms " +
                              $"(median={stats.MedianRttMs}, p95={stats.P95RttMs}), " +
                              $"inputs={stats.InputPackets}, dropped={stats.PacketsDropped}, " +
                              $"backend={backend.DisplayName}");
                }
            }
            catch (OperationCanceledException)
            {
                // Ctrl+C requested a clean shutdown.
            }

            await companion.StopAsync();
            logger.Info("Status", "Companion stopped cleanly");
            return 0;
        }
        catch (Exception ex)
        {
            Console.Error.WriteLine($"Companion failed to start: {ex.Message}");
            return 1;
        }
    }

    private static void PrintStartup(Options options, UdpCompanion companion)
    {
        Console.WriteLine("Ghostpad Windows Companion — Stage 2");
        Console.WriteLine($"  PIN:              {options.Pin}");
        Console.WriteLine($"  Listener port:    {options.Port}");
        Console.WriteLine($"  PC name:          {options.PcName}");
        Console.WriteLine($"  Install id:       {companion.InstallIdHex}");
        Console.WriteLine($"  Virtual pad:      {(options.UseNullBackend ? "Null test backend" : "HIDMaestro Xbox 360")}");
        if (!options.UseNullBackend)
            Console.WriteLine("  Elevation:        Administrator access granted");
        int lanAddressCount = 0;
        foreach (NetworkInterface network in NetworkInterface.GetAllNetworkInterfaces()
                     .Where(IsUsableLanInterface)
                     .OrderBy(n => n.NetworkInterfaceType))
        {
            foreach (UnicastIPAddressInformation unicast in network.GetIPProperties().UnicastAddresses)
            {
                IPAddress address = unicast.Address;
                if (!IsPrivateLanAddress(address)) continue;
                Console.WriteLine($"  LAN address:      {address} ({network.Name})");
                lanAddressCount++;
            }
        }
        if (lanAddressCount == 0)
            Console.WriteLine("  LAN address:      No active private Wi-Fi/Ethernet address found");

        Console.WriteLine("  Firewall:         no rule created by this app");
        Console.WriteLine("Press Ctrl+C to stop.");
    }

    private static bool IsUsableLanInterface(NetworkInterface network)
    {
        if (network.OperationalStatus != OperationalStatus.Up ||
            network.NetworkInterfaceType is not (NetworkInterfaceType.Ethernet or NetworkInterfaceType.Wireless80211))
            return false;

        string identity = $"{network.Name} {network.Description}".ToLowerInvariant();
        return !new[] { "hyper-v", "wsl", "virtual", "virtualbox", "vmware", "loopback", "tailscale", "zerotier", "wireguard", "tap-windows", "docker" }
            .Any(token => identity.Contains(token, StringComparison.Ordinal));
    }

    private static bool IsPrivateLanAddress(IPAddress address)
    {
        if (address.AddressFamily != System.Net.Sockets.AddressFamily.InterNetwork || IPAddress.IsLoopback(address))
            return false;

        byte[] bytes = address.GetAddressBytes();
        return bytes[0] == 10 ||
               (bytes[0] == 172 && bytes[1] is >= 16 and <= 31) ||
               (bytes[0] == 192 && bytes[1] == 168);
    }

    [SupportedOSPlatform("windows")]
    private static bool IsAdministrator()
    {
        using WindowsIdentity identity = WindowsIdentity.GetCurrent();
        return new WindowsPrincipal(identity).IsInRole(WindowsBuiltInRole.Administrator);
    }

    [SupportedOSPlatform("windows")]
    private static int RelaunchElevated(string[] args)
    {
        string? executable = Environment.ProcessPath;
        if (string.IsNullOrWhiteSpace(executable))
        {
            Console.Error.WriteLine("Could not locate the app to request Administrator access.");
            return 1;
        }

        var startInfo = new ProcessStartInfo(executable)
        {
            UseShellExecute = true,
            Verb = "runas",
            WorkingDirectory = Environment.CurrentDirectory
        };
        foreach (string arg in args)
            startInfo.ArgumentList.Add(arg);

        try
        {
            Process.Start(startInfo);
            return 0;
        }
        catch (Win32Exception ex) when (ex.NativeErrorCode == 1223)
        {
            Console.Error.WriteLine("Administrator access is required. Approve the Windows prompt to start Ghostpad.");
            return 1;
        }
    }
    private static void PrintUsage()
    {
        Console.WriteLine("Usage: Companion.App [options]");
        Console.WriteLine("  --port <1-65535>   UDP listener port (default 27381)");
        Console.WriteLine("  --pin <6 digits>   Pairing PIN (default: random, printed once at startup)");
        Console.WriteLine("  --log <path>       Append structured logs to this file");
        Console.WriteLine("  --pc-name <name>   Name advertised during discovery");
        Console.WriteLine("  --null-backend     Use the hardware-free test backend");
        Console.WriteLine("  --help             Show this help");
    }

    /// <summary>
    /// Windows console Quick Edit mode blocks the whole process when the user clicks the window.
    /// That makes the companion look "idle" and prevents network processing until the selection is cleared.
    /// </summary>
    private static void DisableQuickEdit()
    {
        if (!OperatingSystem.IsWindows()) return;
        try
        {
            IntPtr handle = GetStdHandle(STD_INPUT_HANDLE);
            if (handle == IntPtr.Zero || handle == new IntPtr(-1)) return;
            if (!GetConsoleMode(handle, out uint mode)) return;
            uint newMode = (mode & ~ENABLE_QUICK_EDIT_MODE) | ENABLE_EXTENDED_FLAGS;
            SetConsoleMode(handle, newMode);
        }
        catch
        {
            // Best effort: console may be unavailable when launched without one.
        }
    }

    private const int STD_INPUT_HANDLE = -10;
    private const uint ENABLE_QUICK_EDIT_MODE = 0x0040;
    private const uint ENABLE_EXTENDED_FLAGS = 0x0080;

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern IntPtr GetStdHandle(int nStdHandle);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool GetConsoleMode(IntPtr hConsoleHandle, out uint lpMode);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool SetConsoleMode(IntPtr hConsoleHandle, uint dwMode);

    private sealed record Options(string Pin, int Port, string? LogPath, string PcName, bool UseNullBackend)
    {
        public static Options Parse(string[] args)
        {
            string? pin = null;
            string? logPath = null;
            string? pcName = null;
            bool useNullBackend = false;
            int port = ProtocolConstants.Port;

            for (int i = 0; i < args.Length; i++)
            {
                switch (args[i])
                {
                    case "--pin":
                        pin = Next(args, ref i, "--pin");
                        break;
                    case "--port":
                        string portText = Next(args, ref i, "--port");
                        if (!int.TryParse(portText, out port) || port is < 1 or > 65535)
                            throw new ArgumentException("--port must be between 1 and 65535");
                        break;
                    case "--log":
                        logPath = Next(args, ref i, "--log");
                        break;
                    case "--pc-name":
                        pcName = Next(args, ref i, "--pc-name");
                        break;
                    case "--null-backend":
                        useNullBackend = true;
                        break;
                    case "--help":
                    case "-h":
                        PrintUsage();
                        Environment.Exit(0);
                        break;
                    default:
                        throw new ArgumentException($"Unknown option: {args[i]}");
                }
            }

            pin ??= RandomNumberGenerator.GetInt32(0, 1_000_000).ToString("D6");
            if (pin.Length != 6 || pin.Any(c => c is < '0' or > '9'))
                throw new ArgumentException("--pin must be exactly six decimal digits");

            return new Options(pin, port, logPath, pcName ?? Environment.MachineName, useNullBackend);
        }

        private static string Next(string[] args, ref int index, string name)
        {
            if (++index >= args.Length) throw new ArgumentException($"{name} requires a value");
            return args[index];
        }
    }
}
