namespace Companion.Protocol;

/// <summary>
/// The fixed 16-byte header present on every protocol v1 datagram.
/// Parsing is strict: magic, version, flag bits and reserved byte are validated.
/// </summary>
public sealed record Header(byte Version, MessageType Type, byte Flags, uint SessionId, uint Sequence)
{
    public const int Length = ProtocolConstants.HeaderLength;

    public bool Protected => (Flags & ProtocolConstants.FlagProtected) != 0;

    public byte[] ToBytes()
    {
        byte[] bytes = new byte[Length];
        ProtocolConstants.Magic.CopyTo(bytes, 0);
        bytes[4] = Version;
        bytes[5] = (byte)Type;
        bytes[6] = Flags;
        bytes[7] = 0;
        BitConverter.GetBytes(SessionId).CopyTo(bytes, 8);
        BitConverter.GetBytes(Sequence).CopyTo(bytes, 12);
        return bytes;
    }

    public static Header Parse(ReadOnlySpan<byte> bytes)
    {
        if (bytes.Length < Length)
            throw new ProtocolException(ErrorCode.Malformed, $"Header needs {Length} bytes, got {bytes.Length}");

        for (int i = 0; i < ProtocolConstants.Magic.Length; i++)
        {
            if (bytes[i] != ProtocolConstants.Magic[i])
                throw new ProtocolException(ErrorCode.Malformed, "Bad magic; expected 'PPD1'");
        }

        byte version = bytes[4];
        if (version != ProtocolConstants.Version)
            throw new ProtocolException(ErrorCode.UnsupportedVersion, $"Unsupported version {version}");

        byte flags = bytes[6];
        if ((flags & ~ProtocolConstants.FlagProtected) != 0)
            throw new ProtocolException(ErrorCode.Malformed, $"Unknown flag bits 0x{flags:X2}");

        if (bytes[7] != 0)
            throw new ProtocolException(ErrorCode.Malformed, "Header reserved byte is not zero");

        MessageType type = (MessageType)bytes[5];
        if (!Enum.IsDefined(type))
            throw new ProtocolException(ErrorCode.Malformed, $"Unknown message type 0x{bytes[5]:X2}");

        uint sessionId = BitConverter.ToUInt32(bytes[8..12]);
        uint sequence = BitConverter.ToUInt32(bytes[12..16]);
        return new Header(version, type, flags, sessionId, sequence);
    }
}
