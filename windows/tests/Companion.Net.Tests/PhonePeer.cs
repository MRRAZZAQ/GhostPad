using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using Companion.Core;
using Companion.Protocol;

namespace Companion.Net.Tests;

internal sealed record PhonePairResult(
    bool Success,
    uint SessionId,
    byte[] SessionKey,
    byte[] RawResponse,
    ErrorData? Error);

/// <summary>Synthetic phone using the real protocol codec over loopback UDP.</summary>
internal sealed class PhonePeer : IDisposable
{
    private readonly UdpClient _client;
    private readonly IPEndPoint _server;
    private uint _sequence;

    public PhonePeer(int port)
    {
        _client = new UdpClient(new IPEndPoint(IPAddress.Loopback, 0));
        _server = new IPEndPoint(IPAddress.Loopback, port);
    }

    public IPEndPoint LocalEndpoint => (IPEndPoint)_client.Client.LocalEndPoint!;

    public uint NextSequence()
    {
        _sequence = _sequence == uint.MaxValue ? 1u : _sequence + 1;
        return _sequence;
    }

    public async Task<OfferData> DiscoverAsync(string phoneName = "Test Phone")
    {
        await SendAsync(PacketCodec.EncodeDiscover(phoneName, ProtocolConstants.Version));
        byte[] response = await ReceiveUntilAsync(d => TypeOf(d) == MessageType.Offer);
        return PacketCodec.DecodeOffer(response);
    }

    public async Task<PhonePairResult> PairAsync(OfferData offer, string pin)
    {
        byte[] phoneNonce = RandomNumberGenerator.GetBytes(8);
        byte[] provisioningKey = KeyDerivation.ProvisioningKey(offer.ServerNonce, Encoding.ASCII.GetBytes(pin));
        await SendAsync(PacketCodec.EncodePairRequest(offer.ServerNonce, provisioningKey, phoneNonce, pin));

        byte[] response = await ReceiveUntilAsync(
            d => TypeOf(d) is MessageType.PairResponse or MessageType.Error);

        if (TypeOf(response) == MessageType.Error)
            return new PhonePairResult(false, 0, [], response, PacketCodec.DecodeError(response));

        PairResponse pair = PacketCodec.DecodePairResponse(response, offer.ServerNonce, provisioningKey);
        if (pair.Status != 0 || pair.SessionId == 0)
            return new PhonePairResult(false, pair.SessionId, [], response, null);

        byte[] sessionKey = KeyDerivation.SessionKey(offer.ServerNonce, phoneNonce, provisioningKey);
        return new PhonePairResult(true, pair.SessionId, sessionKey, response, null);
    }

    public Task SendInputAsync(uint sessionId, byte[] sessionKey, GamepadState state) =>
        SendInputWithSequenceAsync(sessionId, sessionKey, NextSequence(), state);

    public Task SendInputWithSequenceAsync(
        uint sessionId,
        byte[] sessionKey,
        uint sequence,
        GamepadState state) =>
        SendAsync(PacketCodec.EncodeInput(sessionKey, sessionId, sequence, state));

    public Task SendHeartbeatAsync(
        MessageType type,
        uint sessionId,
        byte[] sessionKey,
        uint? sequence = null) =>
        SendAsync(PacketCodec.EncodeHeartbeat(
            sessionKey,
            sessionId,
            sequence ?? NextSequence(),
            type,
            ProtocolConstants.DirectionPhoneToPc));

    public Task SendAsync(byte[] datagram) =>
        _client.SendAsync(datagram, datagram.Length, _server);

    public async Task<byte[]> ReceiveAsync(int timeoutMs = 2000)
    {
        using var cts = new CancellationTokenSource(timeoutMs);
        return await ReceiveAsync(cts.Token);
    }

    public async Task<byte[]> ReceiveAsync(CancellationToken token)
    {
        UdpReceiveResult result = await _client.ReceiveAsync(token);
        return result.Buffer;
    }

    public async Task<byte[]> ReceiveUntilAsync(Func<byte[], bool> predicate, int timeoutMs = 3000)
    {
        using var cts = new CancellationTokenSource(timeoutMs);
        while (!cts.IsCancellationRequested)
        {
            byte[] data = await ReceiveAsync(cts.Token);
            if (predicate(data)) return data;
        }

        throw new TimeoutException("Expected datagram was not received");
    }

    private static MessageType? TypeOf(byte[] datagram)
    {
        try { return Header.Parse(datagram).Type; }
        catch (ProtocolException) { return null; }
    }

    public void Dispose() => _client.Dispose();
}
