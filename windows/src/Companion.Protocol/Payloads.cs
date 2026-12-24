namespace Companion.Protocol;

/// <summary>Unencrypted payload records. Serialization lives in <see cref="PacketCodec"/>.</summary>
public sealed record DiscoverRequest(string PhoneName, ushort HighestVersion);

public sealed record OfferData(
    string PcName,
    ushort Version,
    ushort Port,
    byte[] ServerNonce,
    byte[] InstallId);

public sealed record PairRequest(byte[] PhoneNonce, string Pin);

public sealed record PairResponse(byte Status, uint SessionId);

public sealed record ErrorData(ushort Code, string Message);
