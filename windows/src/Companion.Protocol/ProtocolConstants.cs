using System.Text;

namespace Companion.Protocol;

public static class ProtocolConstants
{
    public const byte Version = 1;
    public const int HeaderLength = 16;
    public const int TagLength = 16;
    public const int NonceLength = 12;
    public const int KeyLength = 32;
    public const int MaxDatagram = 256;
    public const ushort Port = 27381;

    public const byte FlagProtected = 0x01;
    public const byte DirectionPhoneToPc = 0x00;
    public const byte DirectionPcToPhone = 0x01;

    public static readonly byte[] Magic = [0x50, 0x50, 0x44, 0x31]; // "PPD1"
    public static readonly byte[] PairInfo = Encoding.ASCII.GetBytes("PhonePad-v1-pair");
    public static readonly byte[] SessionInfo = Encoding.ASCII.GetBytes("PhonePad-v1-session");
    public static readonly byte[] NonceInfo = Encoding.ASCII.GetBytes("PhonePad-v1-nonce");
    public static readonly byte[] ZeroSalt = new byte[32];
}

public enum MessageType : byte
{
    Discover = 0x01,
    Offer = 0x02,
    PairRequest = 0x03,
    PairResponse = 0x04,
    Input = 0x05,
    Rumble = 0x06,
    Ping = 0x07,
    Pong = 0x08,
    Error = 0x09,
    Status = 0x0A
}

public enum ErrorCode : ushort
{
    Malformed = 0x0001,
    AuthenticationFailed = 0x0002,
    WrongPin = 0x0003,
    UnknownSession = 0x0004,
    BackendUnavailable = 0x0005,
    PayloadTooLarge = 0x0006,
    UnsupportedVersion = 0x0007,
    ReplayViolation = 0x0008
}

public sealed class ProtocolException(ErrorCode code, string message, Exception? inner = null) : Exception(message, inner)
{
    public ErrorCode Code { get; } = code;
}
