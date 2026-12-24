using System.Text;
using Companion.Core;

namespace Companion.Protocol.Tests;

public class ProtocolUnitTests
{
    private static readonly byte[] ServerNonce = Enumerable.Range(0xA0, 8).Select(i => (byte)i).ToArray();
    private static readonly byte[] PhoneNonce = Enumerable.Range(0xB0, 8).Select(i => (byte)i).ToArray();
    private static readonly byte[] Pin = Encoding.ASCII.GetBytes("123456");

    private static byte[] Key => KeyDerivation.ProvisioningKey(ServerNonce, Pin);
    private static byte[] SessionKey => KeyDerivation.SessionKey(ServerNonce, PhoneNonce, Key);

    [Fact]
    public void Header_RoundTripsAllFields()
    {
        Header header = new(1, MessageType.Input, ProtocolConstants.FlagProtected, 0xDEADBEEFu, 0x01020304u);
        Header parsed = Header.Parse(header.ToBytes());
        Assert.Equal(header, parsed);
        Assert.True(parsed.Protected);
        Assert.Equal("50504431010501", Convert.ToHexString(header.ToBytes())[..14]);
    }

    [Theory]
    [InlineData(0, typeof(ProtocolException))] // bad magic byte
    [InlineData(4, typeof(ProtocolException))] // wrong version
    public void Header_RejectsCorruption(int byteIndex, Type _)
    {
        Header header = new(1, MessageType.Input, ProtocolConstants.FlagProtected, 1, 1);
        byte[] bytes = header.ToBytes();
        bytes[byteIndex] ^= 0xFF;
        Assert.Throws<ProtocolException>(() => Header.Parse(bytes));
    }

    [Fact]
    public void Header_RejectsBadVersionWithSpecificCode()
    {
        byte[] bytes = new Header(1, MessageType.Input, 1, 1, 1).ToBytes();
        bytes[4] = 2;
        ProtocolException ex = Assert.Throws<ProtocolException>(() => Header.Parse(bytes));
        Assert.Equal(ErrorCode.UnsupportedVersion, ex.Code);
    }

    [Fact]
    public void Hkdf_IsDeterministicAndLengthBound()
    {
        byte[] a = KeyDerivation.Hkdf(ServerNonce, Pin, ProtocolConstants.PairInfo, 32);
        byte[] b = KeyDerivation.Hkdf(ServerNonce, Pin, ProtocolConstants.PairInfo, 32);
        Assert.Equal(a, b);
        Assert.Equal(32, a.Length);
        Assert.Equal(3, KeyDerivation.NoncePrefix(a).Length);
        Assert.Throws<ArgumentOutOfRangeException>(() => KeyDerivation.Hkdf(ServerNonce, Pin, [], 33));
    }

    [Fact]
    public void SessionNonce_IsUniquePerSequenceAndDirection()
    {
        byte[] key = SessionKey;
        byte[] n1 = KeyDerivation.SessionNonce(key, 1, 1, ProtocolConstants.DirectionPhoneToPc);
        byte[] n2 = KeyDerivation.SessionNonce(key, 1, 2, ProtocolConstants.DirectionPhoneToPc);
        byte[] n3 = KeyDerivation.SessionNonce(key, 1, 1, ProtocolConstants.DirectionPcToPhone);
        Assert.NotEqual(n1, n2);
        Assert.NotEqual(n1, n3);
        Assert.Equal(12, n1.Length);
    }

    [Fact]
    public void InputPackets_WithDifferentSequences_HaveDifferentCiphertext()
    {
        var state = new GamepadState(1, 0, 0, 0, 0, 0, 0, 0, 42);
        byte[] p1 = PacketCodec.EncodeInput(SessionKey, 1, 1, state);
        byte[] p2 = PacketCodec.EncodeInput(SessionKey, 1, 2, state);
        Assert.NotEqual(p1, p2);
        Assert.Equal(p1.Length, p2.Length);
    }

    [Fact]
    public void WrongDirectionNonce_FailsAuthentication()
    {
        var state = new GamepadState(1, 0, 0, 0, 0, 0, 0, 0, 42);
        byte[] packet = PacketCodec.EncodeInput(SessionKey, 1, 1, state);
        byte[] wrongNonce = KeyDerivation.SessionNonce(SessionKey, 1, 1, ProtocolConstants.DirectionPcToPhone);
        ProtocolException ex = Assert.Throws<ProtocolException>(() => PacketCodec.Open(packet, SessionKey, wrongNonce));
        Assert.Equal(ErrorCode.AuthenticationFailed, ex.Code);
    }

    [Fact]
    public void ReplayWindow_AcceptsForwardWrapAndRejectsDuplicates()
    {
        var window = new ReplayWindow();
        Assert.True(window.Accept(1));
        Assert.False(window.Accept(1));          // duplicate
        Assert.False(window.Accept(0));          // reserved
        Assert.False(window.Accept(uint.MaxValue)); // jump greater than half the space
        Assert.True(window.Accept(0x7FFF_FFFFu));
        Assert.True(window.Accept(0x8000_0000u));
        Assert.True(window.Accept(0x8000_0001u));
        Assert.True(window.Accept(1));          // forward across the 2^32 wrap (distance = 2^31)
        Assert.False(window.Accept(1));         // duplicate after wrap

        var old = new ReplayWindow();
        Assert.True(old.Accept(100));
        Assert.False(old.Accept(50));           // old packet (negative forward distance)

        Assert.Equal(1u, ReplayWindow.Next(uint.MaxValue));
        Assert.Equal(2u, ReplayWindow.Next(1));
    }

    [Fact]
    public void ErrorMessage_Over124Bytes_ThrowsMalformed()
    {
        ProtocolException ex = Assert.Throws<ProtocolException>(
            () => PacketCodec.EncodeError(ErrorCode.Malformed, new string('x', 125)));
        Assert.Equal(ErrorCode.Malformed, ex.Code);
    }

    [Fact]
    public void AllMessages_AreWithinDatagramLimit()
    {
        var offer = new OfferData("PC", 1, 27381, ServerNonce, new byte[16]);
        var state = new GamepadState(0x7FF, 8, short.MinValue, short.MaxValue, short.MinValue, short.MaxValue, 255, 255, uint.MaxValue);
        byte[][] packets =
        [
            PacketCodec.EncodeDiscover(new string('N', 32), 1),
            PacketCodec.EncodeOffer(offer),
            PacketCodec.EncodePairRequest(ServerNonce, Key, PhoneNonce, "123456"),
            PacketCodec.EncodePairResponse(ServerNonce, Key, 0, 1),
            PacketCodec.EncodeInput(SessionKey, 1, 1, state),
            PacketCodec.EncodeRumble(SessionKey, 1, 1, new RumbleCommand(255, 255, 0xFFFF, 1)),
            PacketCodec.EncodeHeartbeat(SessionKey, 1, 1, MessageType.Ping, 0),
            PacketCodec.EncodeStatus(SessionKey, 1, 1, new StatusInfo(uint.MaxValue, uint.MaxValue, 0xFFFF, 0xFFFF)),
            PacketCodec.EncodeError(ErrorCode.Malformed, new string('x', 124))
        ];
        foreach (byte[] packet in packets)
            Assert.True(packet.Length <= ProtocolConstants.MaxDatagram, $"Packet length {packet.Length} exceeds limit");
    }

    [Fact]
    public void CleartextPayloads_AreReadableOnTheWire()
    {
        byte[] discover = PacketCodec.EncodeDiscover("Phone", 1);
        Assert.Equal("PPD1", Encoding.ASCII.GetString(discover, 0, 4));
        Assert.Equal("Phone", Encoding.ASCII.GetString(discover, 16, 5));
        byte[] error = PacketCodec.EncodeError(ErrorCode.WrongPin, "bad pin");
        Assert.Equal("bad pin", PacketCodec.DecodeError(error).Message);
    }
}
