using Companion.Core;

namespace Companion.VirtualPad;

/// <summary>
/// Isolates the virtual-controller driver from the rest of the companion.
/// Implementations must never hide, filter or modify a physical controller.
/// </summary>
public interface IVirtualPadBackend : IDisposable
{
    string DisplayName { get; }
    bool IsConnected { get; }

    void Connect();
    void Disconnect();

    /// <summary>Pushes the newest controller state to the virtual device.</summary>
    void Submit(GamepadState state);

    /// <summary>Raised when the virtual device receives a force-feedback output report.</summary>
    event EventHandler<RumbleCommand>? RumbleReceived;
}
