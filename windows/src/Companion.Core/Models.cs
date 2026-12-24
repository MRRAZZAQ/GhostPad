namespace Companion.Core;

/// <summary>Decoded controller state. Protocol-independent; populated by the codec or the input layer.</summary>
public sealed record GamepadState(
    ushort Buttons,
    byte Dpad,
    short LeftX,
    short LeftY,
    short RightX,
    short RightY,
    byte LeftTrigger,
    byte RightTrigger,
    uint TimestampMs)
{
    public const int EncodedLength = 18;
}

/// <summary>Decoded force-feedback command. Protocol-independent.</summary>
public sealed record RumbleCommand(byte Left, byte Right, ushort DurationMs, byte Mode)
{
    public const int EncodedLength = 6;
}

/// <summary>Decoded status counters sent by the companion.</summary>
public sealed record StatusInfo(uint PacketsReceived, uint PacketsDropped, ushort RttMs, ushort Flags)
{
    public const int EncodedLength = 12;
}
