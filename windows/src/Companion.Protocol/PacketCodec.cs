using System.Buffers.Binary;
using System.Security.Cryptography;
using System.Text;
using Companion.Core;

namespace Companion.Protocol;

/// <summary>
/// Pure, stateless protocol v1 codec. Accepts and returns byte arrays only —
/// no sockets, drivers, timers or UI. AES-GCM with a 16-byte tag protects every
/// message after discovery; the 16-byte header is the GCM additional data.
/// </summary>
public static class PacketCodec
{
    // ---------- generic primitives ----------

    public static byte[] Combine(Header header, byte[] payload)
    {
        byte[] result = new byte[ProtocolConstants.HeaderLength + payload.Length];
        header.ToBytes().CopyTo(result, 0);
        payload.CopyTo(result, ProtocolConstants.HeaderLength);
        EnsureSize(result.Length);
        return result;
    }

    public static byte[] Seal(Header header, byte[] plaintext, byte[] key, byte[] nonce)
    {
        if (nonce.Length != ProtocolConstants.NonceLength)
            throw new ProtocolException(ErrorCode.Malformed, $"Nonce must be {ProtocolConstants.NonceLength} bytes");
        if (key.Length != ProtocolConstants.KeyLength)
            throw new ProtocolException(ErrorCode.Malformed, $"Key must be {ProtocolConstants.KeyLength} bytes");

        byte[] aad = header.ToBytes();
        byte[] result = new byte[ProtocolConstants.HeaderLength + plaintext.Length + ProtocolConstants.TagLength];
        aad.CopyTo(result, 0);

        using var aes = new AesGcm(key, ProtocolConstants.TagLength);
        aes.Encrypt(
            nonce,
            plaintext,
            result.AsSpan(ProtocolConstants.HeaderLength, plaintext.Length),
            result.AsSpan(ProtocolConstants.HeaderLength + plaintext.Length, ProtocolConstants.TagLength),
            aad);

        EnsureSize(result.Length);
        return result;
    }

    public static byte[] Open(byte[] datagram, byte[] key, byte[] nonce)
    {
        if (datagram.Length < ProtocolConstants.HeaderLength + ProtocolConstants.TagLength)
            throw new ProtocolException(ErrorCode.Malformed, "Protected datagram too short");

        Header header = Header.Parse(datagram);
        if (!header.Protected)
            throw new ProtocolException(ErrorCode.Malformed, "Datagram is not AES-GCM protected");
        if (nonce.Length != ProtocolConstants.NonceLength)
            throw new ProtocolException(ErrorCode.Malformed, "Nonce has wrong length");
        if (key.Length != ProtocolConstants.KeyLength)
            throw new ProtocolException(ErrorCode.Malformed, "Key has wrong length");

        int cipherLength = datagram.Length - ProtocolConstants.HeaderLength - ProtocolConstants.TagLength;
        byte[] plaintext = new byte[cipherLength];

        using var aes = new AesGcm(key, ProtocolConstants.TagLength);
        try
        {
            aes.Decrypt(
                nonce,
                datagram.AsSpan(ProtocolConstants.HeaderLength, cipherLength),
                datagram.AsSpan(ProtocolConstants.HeaderLength + cipherLength, ProtocolConstants.TagLength),
                plaintext,
                datagram.AsSpan(0, ProtocolConstants.HeaderLength));
        }
        catch (AuthenticationTagMismatchException ex)
        {
            throw new ProtocolException(ErrorCode.AuthenticationFailed, "AES-GCM authentication failed", ex);
        }

        return plaintext;
    }

    private static void EnsureSize(int length)
    {
        if (length > ProtocolConstants.MaxDatagram)
            throw new ProtocolException(ErrorCode.PayloadTooLarge,
                $"Datagram length {length} exceeds maximum {ProtocolConstants.MaxDatagram}");
    }

    private static Header ParseHeader(byte[] datagram, MessageType expected)
    {
        Header header = Header.Parse(datagram);
        if (header.Type != expected)
            throw new ProtocolException(ErrorCode.Malformed, $"Expected {expected}, got {header.Type}");
        return header;
    }

    private static byte[] Payload(byte[] datagram) =>
        datagram.AsSpan(ProtocolConstants.HeaderLength, datagram.Length - ProtocolConstants.HeaderLength).ToArray();

    private static byte[] SessionNonceFor(Header header, byte[] key, byte direction)
    {
        if (header.Sequence == 0)
            throw new ProtocolException(ErrorCode.ReplayViolation, "Session sequence zero is reserved");
        return KeyDerivation.SessionNonce(key, header.SessionId, header.Sequence, direction);
    }

    // ---------- plaintext: DISCOVER ----------

    public static byte[] EncodeDiscover(string phoneName, ushort highestVersion)
    {
        Header header = new(ProtocolConstants.Version, MessageType.Discover, 0, 0, 0);
        return Combine(header, SerializeDiscover(phoneName, highestVersion));
    }

    public static DiscoverRequest DecodeDiscover(byte[] datagram)
    {
        ParseHeader(datagram, MessageType.Discover);
        byte[] payload = Payload(datagram);
        if (payload.Length != 36)
            throw new ProtocolException(ErrorCode.Malformed, $"DISCOVER payload must be 36 bytes, got {payload.Length}");
        return new DiscoverRequest(ReadText(payload, 0, 32), BinaryPrimitives.ReadUInt16LittleEndian(payload.AsSpan(32)));
    }

    // ---------- plaintext: OFFER ----------

    public static byte[] EncodeOffer(OfferData offer)
    {
        Header header = new(ProtocolConstants.Version, MessageType.Offer, 0, 0, 0);
        return Combine(header, SerializeOffer(offer));
    }

    public static OfferData DecodeOffer(byte[] datagram)
    {
        ParseHeader(datagram, MessageType.Offer);
        byte[] payload = Payload(datagram);
        if (payload.Length != 68)
            throw new ProtocolException(ErrorCode.Malformed, $"OFFER payload must be 68 bytes, got {payload.Length}");

        byte[] serverNonce = payload.AsSpan(36, 8).ToArray();
        byte[] installId = payload.AsSpan(44, 16).ToArray();
        return new OfferData(
            ReadText(payload, 0, 32),
            BinaryPrimitives.ReadUInt16LittleEndian(payload.AsSpan(32)),
            BinaryPrimitives.ReadUInt16LittleEndian(payload.AsSpan(34)),
            serverNonce,
            installId);
    }

    // ---------- protected: PAIR_REQUEST ----------

    public static byte[] EncodePairRequest(byte[] serverNonce, byte[] provisioningKey, byte[] phoneNonce, string pin)
    {
        Header header = new(ProtocolConstants.Version, MessageType.PairRequest, ProtocolConstants.FlagProtected, 0, 0);
        byte[] nonce = KeyDerivation.PairingNonce(provisioningKey, serverNonce, ProtocolConstants.DirectionPhoneToPc);
        return Seal(header, SerializePairRequest(phoneNonce, pin), provisioningKey, nonce);
    }

    public static PairRequest DecodePairRequest(byte[] datagram, byte[] serverNonce, byte[] provisioningKey)
    {
        ParseHeader(datagram, MessageType.PairRequest);
        byte[] nonce = KeyDerivation.PairingNonce(provisioningKey, serverNonce, ProtocolConstants.DirectionPhoneToPc);
        byte[] payload = Open(datagram, provisioningKey, nonce);
        if (payload.Length != 22)
            throw new ProtocolException(ErrorCode.Malformed, $"PAIR_REQ payload must be 22 bytes, got {payload.Length}");
        return new PairRequest(payload.AsSpan(0, 8).ToArray(), Encoding.ASCII.GetString(payload, 8, 6));
    }

    // ---------- protected: PAIR_RESPONSE ----------

    public static byte[] EncodePairResponse(byte[] serverNonce, byte[] provisioningKey, byte status, uint sessionId)
    {
        Header header = new(ProtocolConstants.Version, MessageType.PairResponse, ProtocolConstants.FlagProtected, 0, 0);
        byte[] nonce = KeyDerivation.PairingNonce(provisioningKey, serverNonce, ProtocolConstants.DirectionPcToPhone);
        return Seal(header, SerializePairResponse(status, sessionId), provisioningKey, nonce);
    }

    public static PairResponse DecodePairResponse(byte[] datagram, byte[] serverNonce, byte[] provisioningKey)
    {
        ParseHeader(datagram, MessageType.PairResponse);
        byte[] nonce = KeyDerivation.PairingNonce(provisioningKey, serverNonce, ProtocolConstants.DirectionPcToPhone);
        byte[] payload = Open(datagram, provisioningKey, nonce);
        if (payload.Length != 6)
            throw new ProtocolException(ErrorCode.Malformed, $"PAIR_RESP payload must be 6 bytes, got {payload.Length}");
        return new PairResponse(payload[0], BinaryPrimitives.ReadUInt32LittleEndian(payload.AsSpan(2)));
    }

    // ---------- protected: INPUT ----------

    public static byte[] EncodeInput(byte[] sessionKey, uint sessionId, uint sequence, GamepadState state)
    {
        if (sequence == 0) throw new ProtocolException(ErrorCode.ReplayViolation, "Sequence zero is reserved");
        Header header = new(ProtocolConstants.Version, MessageType.Input, ProtocolConstants.FlagProtected, sessionId, sequence);
        byte[] nonce = KeyDerivation.SessionNonce(sessionKey, sessionId, sequence, ProtocolConstants.DirectionPhoneToPc);
        return Seal(header, SerializeGamepad(state), sessionKey, nonce);
    }

    public static GamepadState DecodeInput(byte[] datagram, byte[] sessionKey)
    {
        Header header = ParseHeader(datagram, MessageType.Input);
        byte[] nonce = SessionNonceFor(header, sessionKey, ProtocolConstants.DirectionPhoneToPc);
        byte[] payload = Open(datagram, sessionKey, nonce);
        if (payload.Length != GamepadState.EncodedLength)
            throw new ProtocolException(ErrorCode.Malformed, $"INPUT payload must be {GamepadState.EncodedLength} bytes");
        return DeserializeGamepad(payload);
    }

    // ---------- protected: RUMBLE ----------

    public static byte[] EncodeRumble(byte[] sessionKey, uint sessionId, uint sequence, RumbleCommand command)
    {
        if (sequence == 0) throw new ProtocolException(ErrorCode.ReplayViolation, "Sequence zero is reserved");
        Header header = new(ProtocolConstants.Version, MessageType.Rumble, ProtocolConstants.FlagProtected, sessionId, sequence);
        byte[] nonce = KeyDerivation.SessionNonce(sessionKey, sessionId, sequence, ProtocolConstants.DirectionPcToPhone);
        return Seal(header, SerializeRumble(command), sessionKey, nonce);
    }

    public static RumbleCommand DecodeRumble(byte[] datagram, byte[] sessionKey)
    {
        Header header = ParseHeader(datagram, MessageType.Rumble);
        byte[] nonce = SessionNonceFor(header, sessionKey, ProtocolConstants.DirectionPcToPhone);
        byte[] payload = Open(datagram, sessionKey, nonce);
        if (payload.Length != RumbleCommand.EncodedLength)
            throw new ProtocolException(ErrorCode.Malformed, $"RUMBLE payload must be {RumbleCommand.EncodedLength} bytes");
        return new RumbleCommand(payload[0], payload[1], BinaryPrimitives.ReadUInt16LittleEndian(payload.AsSpan(2)), payload[4]);
    }

    // ---------- protected: PING / PONG ----------

    public static byte[] EncodeHeartbeat(byte[] sessionKey, uint sessionId, uint sequence, MessageType type, byte direction)
    {
        if (type is not (MessageType.Ping or MessageType.Pong))
            throw new ArgumentException("Heartbeat type must be Ping or Pong", nameof(type));
        if (sequence == 0) throw new ProtocolException(ErrorCode.ReplayViolation, "Sequence zero is reserved");
        Header header = new(ProtocolConstants.Version, type, ProtocolConstants.FlagProtected, sessionId, sequence);
        byte[] nonce = KeyDerivation.SessionNonce(sessionKey, sessionId, sequence, direction);
        return Seal(header, [], sessionKey, nonce);
    }

    public static void DecodeHeartbeat(byte[] datagram, byte[] sessionKey, MessageType type, byte direction)
    {
        Header header = ParseHeader(datagram, type);
        byte[] nonce = SessionNonceFor(header, sessionKey, direction);
        byte[] payload = Open(datagram, sessionKey, nonce);
        if (payload.Length != 0)
            throw new ProtocolException(ErrorCode.Malformed, "Heartbeat payload must be empty");
    }

    // ---------- protected: STATUS ----------

    public static byte[] EncodeStatus(byte[] sessionKey, uint sessionId, uint sequence, StatusInfo status)
    {
        if (sequence == 0) throw new ProtocolException(ErrorCode.ReplayViolation, "Sequence zero is reserved");
        Header header = new(ProtocolConstants.Version, MessageType.Status, ProtocolConstants.FlagProtected, sessionId, sequence);
        byte[] nonce = KeyDerivation.SessionNonce(sessionKey, sessionId, sequence, ProtocolConstants.DirectionPcToPhone);
        return Seal(header, SerializeStatus(status), sessionKey, nonce);
    }

    public static StatusInfo DecodeStatus(byte[] datagram, byte[] sessionKey)
    {
        Header header = ParseHeader(datagram, MessageType.Status);
        byte[] nonce = SessionNonceFor(header, sessionKey, ProtocolConstants.DirectionPcToPhone);
        byte[] payload = Open(datagram, sessionKey, nonce);
        if (payload.Length != StatusInfo.EncodedLength)
            throw new ProtocolException(ErrorCode.Malformed, $"STATUS payload must be {StatusInfo.EncodedLength} bytes");
        return new StatusInfo(
            BinaryPrimitives.ReadUInt32LittleEndian(payload.AsSpan(0)),
            BinaryPrimitives.ReadUInt32LittleEndian(payload.AsSpan(4)),
            BinaryPrimitives.ReadUInt16LittleEndian(payload.AsSpan(8)),
            BinaryPrimitives.ReadUInt16LittleEndian(payload.AsSpan(10)));
    }

    // ---------- plaintext: ERROR ----------

    public static byte[] EncodeError(ErrorCode code, string message)
    {
        Header header = new(ProtocolConstants.Version, MessageType.Error, 0, 0, 0);
        return Combine(header, SerializeError(code, message));
    }

    public static ErrorData DecodeError(byte[] datagram)
    {
        ParseHeader(datagram, MessageType.Error);
        byte[] payload = Payload(datagram);
        if (payload.Length is < 4 or > 128)
            throw new ProtocolException(ErrorCode.Malformed, $"ERROR payload length {payload.Length} out of range");
        ushort code = BinaryPrimitives.ReadUInt16LittleEndian(payload.AsSpan(0));
        string message = Encoding.UTF8.GetString(payload, 4, payload.Length - 4).TrimEnd('\0');
        return new ErrorData(code, message);
    }

    // ---------- payload serialization ----------

    private static byte[] SerializeDiscover(string phoneName, ushort highestVersion)
    {
        byte[] payload = new byte[36];
        WriteText(payload, 0, 32, phoneName);
        BinaryPrimitives.WriteUInt16LittleEndian(payload.AsSpan(32), highestVersion);
        return payload;
    }

    private static byte[] SerializeOffer(OfferData offer)
    {
        if (offer.ServerNonce.Length != 8)
            throw new ProtocolException(ErrorCode.Malformed, "serverNonce must be 8 bytes");
        if (offer.InstallId.Length != 16)
            throw new ProtocolException(ErrorCode.Malformed, "installId must be 16 bytes");

        byte[] payload = new byte[68];
        WriteText(payload, 0, 32, offer.PcName);
        BinaryPrimitives.WriteUInt16LittleEndian(payload.AsSpan(32), offer.Version);
        BinaryPrimitives.WriteUInt16LittleEndian(payload.AsSpan(34), offer.Port);
        offer.ServerNonce.CopyTo(payload, 36);
        offer.InstallId.CopyTo(payload, 44);
        return payload;
    }

    private static byte[] SerializePairRequest(byte[] phoneNonce, string pin)
    {
        if (phoneNonce.Length != 8)
            throw new ProtocolException(ErrorCode.Malformed, "phoneNonce must be 8 bytes");
        if (pin.Length != 6 || pin.Any(c => c is < '0' or > '9'))
            throw new ProtocolException(ErrorCode.Malformed, "PIN must be exactly 6 ASCII digits");

        byte[] payload = new byte[22];
        phoneNonce.CopyTo(payload, 0);
        Encoding.ASCII.GetBytes(pin).CopyTo(payload, 8);
        return payload;
    }

    private static byte[] SerializePairResponse(byte status, uint sessionId)
    {
        byte[] payload = new byte[6];
        payload[0] = status;
        BinaryPrimitives.WriteUInt32LittleEndian(payload.AsSpan(2), sessionId);
        return payload;
    }

    private static byte[] SerializeGamepad(GamepadState state)
    {
        byte[] payload = new byte[GamepadState.EncodedLength];
        BinaryPrimitives.WriteUInt16LittleEndian(payload.AsSpan(0), state.Buttons);
        payload[2] = state.Dpad;
        BinaryPrimitives.WriteInt16LittleEndian(payload.AsSpan(4), state.LeftX);
        BinaryPrimitives.WriteInt16LittleEndian(payload.AsSpan(6), state.LeftY);
        BinaryPrimitives.WriteInt16LittleEndian(payload.AsSpan(8), state.RightX);
        BinaryPrimitives.WriteInt16LittleEndian(payload.AsSpan(10), state.RightY);
        payload[12] = state.LeftTrigger;
        payload[13] = state.RightTrigger;
        BinaryPrimitives.WriteUInt32LittleEndian(payload.AsSpan(14), state.TimestampMs);
        return payload;
    }

    private static GamepadState DeserializeGamepad(byte[] payload)
    {
        if (payload[2] > 8)
            throw new ProtocolException(ErrorCode.Malformed, $"D-pad value {payload[2]} is out of range 0..8");

        return new GamepadState(
            BinaryPrimitives.ReadUInt16LittleEndian(payload.AsSpan(0)),
            payload[2],
            BinaryPrimitives.ReadInt16LittleEndian(payload.AsSpan(4)),
            BinaryPrimitives.ReadInt16LittleEndian(payload.AsSpan(6)),
            BinaryPrimitives.ReadInt16LittleEndian(payload.AsSpan(8)),
            BinaryPrimitives.ReadInt16LittleEndian(payload.AsSpan(10)),
            payload[12],
            payload[13],
            BinaryPrimitives.ReadUInt32LittleEndian(payload.AsSpan(14)));
    }

    private static byte[] SerializeRumble(RumbleCommand command)
    {
        byte[] payload = new byte[RumbleCommand.EncodedLength];
        payload[0] = command.Left;
        payload[1] = command.Right;
        BinaryPrimitives.WriteUInt16LittleEndian(payload.AsSpan(2), command.DurationMs);
        payload[4] = command.Mode;
        return payload;
    }

    private static byte[] SerializeStatus(StatusInfo status)
    {
        byte[] payload = new byte[StatusInfo.EncodedLength];
        BinaryPrimitives.WriteUInt32LittleEndian(payload.AsSpan(0), status.PacketsReceived);
        BinaryPrimitives.WriteUInt32LittleEndian(payload.AsSpan(4), status.PacketsDropped);
        BinaryPrimitives.WriteUInt16LittleEndian(payload.AsSpan(8), status.RttMs);
        BinaryPrimitives.WriteUInt16LittleEndian(payload.AsSpan(10), status.Flags);
        return payload;
    }

    private static byte[] SerializeError(ErrorCode code, string message)
    {
        byte[] text = Encoding.UTF8.GetBytes(message.TrimEnd('\0'));
        if (text.Length > 124)
            throw new ProtocolException(ErrorCode.Malformed, "ERROR message exceeds 124 bytes");
        byte[] payload = new byte[4 + text.Length];
        BinaryPrimitives.WriteUInt16LittleEndian(payload.AsSpan(0), (ushort)code);
        text.CopyTo(payload, 4);
        return payload;
    }

    private static void WriteText(byte[] destination, int offset, int maxLength, string value)
    {
        byte[] bytes = Encoding.UTF8.GetBytes(value);
        if (bytes.Length > maxLength)
            throw new ProtocolException(ErrorCode.Malformed, $"Text exceeds {maxLength} bytes");
        bytes.CopyTo(destination, offset);
        // Trailing bytes are already zero (NUL padding).
    }

    private static string ReadText(byte[] source, int offset, int maxLength)
    {
        int length = 0;
        while (length < maxLength && source[offset + length] != 0) length++;
        return Encoding.UTF8.GetString(source, offset, length);
    }
}
