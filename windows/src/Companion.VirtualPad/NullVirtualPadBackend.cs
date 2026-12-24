using Companion.Core;

namespace Companion.VirtualPad;

/// <summary>
/// Headless backend for Stage 1 tests. Records submitted states and allows a test
/// to inject a force-feedback command. It touches no driver and no hardware.
/// </summary>
public sealed class NullVirtualPadBackend : IVirtualPadBackend
{
    private readonly object _gate = new();
    private GamepadState _lastState = new(0, 0, 0, 0, 0, 0, 0, 0, 0);

    public string DisplayName => "Null (test) backend";

    public bool IsConnected { get; private set; }

    public int SubmitCount { get; private set; }

    public GamepadState LastState
    {
        get { lock (_gate) return _lastState; }
    }

    public event EventHandler<RumbleCommand>? RumbleReceived;

    public void Connect() => IsConnected = true;

    public void Disconnect() => IsConnected = false;

    public void Submit(GamepadState state)
    {
        lock (_gate)
        {
            _lastState = state;
            SubmitCount++;
        }
    }

    /// <summary>Simulates an XInput output report from a game.</summary>
    public void InjectRumble(RumbleCommand command) => RumbleReceived?.Invoke(this, command);

    public void Dispose() => Disconnect();
}
