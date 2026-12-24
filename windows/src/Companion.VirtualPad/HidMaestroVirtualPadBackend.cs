using Companion.Core;
using HIDMaestro;
using System.Runtime.Versioning;

namespace Companion.VirtualPad;

/// <summary>
/// Creates one independent Xbox 360 XInput device through HIDMaestro. It never
/// enumerates, hides, filters, or modifies physical controllers.
/// </summary>
[SupportedOSPlatform("windows10.0.26100")]
public sealed class HidMaestroVirtualPadBackend : IVirtualPadBackend
{
    private readonly object _gate = new();
    private HMContext? _context;
    private HMController? _controller;
    private bool _disposed;

    public string DisplayName => "HIDMaestro Xbox 360 virtual controller";

    public bool IsConnected
    {
        get { lock (_gate) return _controller is not null; }
    }

    public event EventHandler<RumbleCommand>? RumbleReceived;

    public void Connect()
    {
        lock (_gate)
        {
            ObjectDisposedException.ThrowIf(_disposed, this);
            if (_controller is not null) return;

            var context = new HMContext();
            try
            {
                context.LoadDefaultProfiles();
                HMProfile profile = context.GetProfile("xbox-360-wired")
                    ?? throw new InvalidOperationException("HIDMaestro profile 'xbox-360-wired' is unavailable.");
                HMController controller = context.CreateController(profile);
                controller.OutputDecoded += OnOutputDecoded;
                controller.OutputReceived += OnOutputReceived;
                _context = context;
                _controller = controller;
            }
            catch
            {
                context.Dispose();
                throw;
            }
        }
    }

    public void Disconnect()
    {
        HMContext? context;
        HMController? controller;
        lock (_gate)
        {
            controller = _controller;
            context = _context;
            _controller = null;
            _context = null;
        }

        if (controller is not null)
        {
            controller.OutputDecoded -= OnOutputDecoded;
            controller.OutputReceived -= OnOutputReceived;
            controller.Dispose();
        }

        context?.Dispose();
    }

    public void Submit(GamepadState state)
    {
        lock (_gate)
        {
            if (_controller is null)
                throw new InvalidOperationException("The HIDMaestro virtual controller is not connected.");

            var hidState = new HMGamepadState
            {
                Axes = new Dictionary<HMAxis, float>(),
                Buttons = (HMButton)(state.Buttons & 0x07FF),
                Hat = (HMHat)Math.Clamp(state.Dpad, (byte)0, (byte)8)
            };
            hidState.Axes[HMAxis.X] = NormalizeStick(state.LeftX);
            hidState.Axes[HMAxis.Y] = NormalizeStick(state.LeftY);
            hidState.Axes[HMAxis.Rx] = NormalizeStick(state.RightX);
            hidState.Axes[HMAxis.Ry] = NormalizeStick(state.RightY);
            hidState.Axes[HMAxis.Vx] = state.LeftTrigger / 255f;
            hidState.Axes[HMAxis.Vy] = state.RightTrigger / 255f;
            _controller.SubmitState(in hidState);
        }
    }

    public void Dispose()
    {
        lock (_gate)
        {
            if (_disposed) return;
            _disposed = true;
        }

        Disconnect();
    }

    /// <summary>
    /// Xbox 360 XUSB companion rumble arrives as a 5-byte OutputReceived packet:
    /// 00 00 &lt;leftMotor&gt; &lt;rightMotor&gt; 02. LED packets end in 01.
    /// </summary>
    private void OnOutputReceived(HMController controller, HMOutputPacket packet)
    {
        if (packet.Source != HMOutputSource.XInput) return;
        ReadOnlySpan<byte> data = packet.Data.Span;
        if (data.Length != 5 || data[0] != 0x00 || data[4] != 0x02) return;

        byte left = data[2];
        byte right = data[3];
        byte mode = left == 0 && right == 0 ? (byte)2 : (byte)1;
        RumbleReceived?.Invoke(this, new RumbleCommand(left, right, ushort.MaxValue, mode));
    }

    private void OnOutputDecoded(object? sender, HMOutputDecodedEventArgs e)
    {
        if (!e.Fields.TryGetValue("leftMotor", out object? leftValue) ||
            !e.Fields.TryGetValue("rightMotor", out object? rightValue))
        {
            return;
        }

        byte left = ToMotor(leftValue);
        byte right = ToMotor(rightValue);
        byte mode = left == 0 && right == 0 ? (byte)2 : (byte)1;
        RumbleReceived?.Invoke(this, new RumbleCommand(left, right, ushort.MaxValue, mode));
    }

    private static float NormalizeStick(short value) =>
        0.5f + (value < 0 ? value / 32768f : value / 32767f) * 0.5f;

    private static byte ToMotor(object? value)
    {
        if (value is null) return 0;
        double numeric = Convert.ToDouble(value, System.Globalization.CultureInfo.InvariantCulture);
        if (numeric is >= 0 and <= 1) numeric *= byte.MaxValue;
        return (byte)Math.Clamp((int)Math.Round(numeric), byte.MinValue, byte.MaxValue);
    }
}
