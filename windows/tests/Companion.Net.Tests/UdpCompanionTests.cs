using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using Companion.Core;
using Companion.Protocol;
using Companion.VirtualPad;

namespace Companion.Net.Tests;

public sealed class UdpCompanionTests
{
    private const string Pin = "123456";

    [Fact]
    public async Task DiscoveryAndPairing_CreateSessionAndConnectBackend()
    {
        (int port, SessionManager sessions, NullVirtualPadBackend backend, MemoryLogger logger, UdpCompanion companion) =
            CreateHarness();

        using var peer = new PhonePeer(port);
        using (companion)
        {
            companion.Start();

            OfferData offer = await peer.DiscoverAsync("Pixel Phone");
            Assert.Equal(8, offer.ServerNonce.Length);
            Assert.Equal(16, offer.InstallId.Length);
            Assert.Equal(ProtocolConstants.Version, offer.Version);
            Assert.Equal((ushort)port, offer.Port);

            PhonePairResult paired = await peer.PairAsync(offer, Pin);
            Assert.True(paired.Success, paired.Error?.Message ?? "pairing failed");
            Assert.NotEqual(0u, paired.SessionId);
            Assert.Equal(paired.SessionId, sessions.ActiveSession?.Id);
            Assert.True(backend.IsConnected);

            IReadOnlyList<LogEntry> entries = logger.Entries;
            Assert.Contains(entries, e => e.Message.Contains("sent OFFER"));
            Assert.Contains(entries, e => e.Message.Contains("Paired session"));
            Assert.Contains(entries, e => e.Category == "VirtualPad" && e.Message.Contains("Backend ready"));
        }
    }

    [Fact]
    public async Task Pairing_WithSlowVirtualControllerStartup_KeepsSessionAlive()
    {
        int port = FreePort();
        var logger = new MemoryLogger();
        var sessions = new SessionManager(Pin, logger);
        var backend = new DelayedBackend(TimeSpan.FromSeconds(2));
        using var companion = new UdpCompanion(sessions, backend, logger, "Test PC", port,
            monitorInterval: TimeSpan.FromMilliseconds(25));
        using var phone = new PhonePeer(port);
        companion.Start();

        OfferData offer = await phone.DiscoverAsync("Slow startup phone");
        PhonePairResult paired = await phone.PairAsync(offer, Pin);

        Assert.True(paired.Success, paired.Error?.Message ?? "pairing failed");
        Assert.NotNull(sessions.ActiveSession);
        Assert.Equal(paired.SessionId, sessions.ActiveSession!.Id);
        Assert.True(backend.IsConnected);

        await phone.SendInputAsync(paired.SessionId, paired.SessionKey,
            new GamepadState(1, 1, 10, 20, 30, 40, 50, 60, 1));
        await WaitUntilAsync(() => backend.SubmitCount == 1);
        Assert.Equal(1, backend.SubmitCount);
    }

    [Fact]
    public async Task Discovery_UsesFreshServerNonceAndStableInstallId()
    {
        (int port, _, _, _, UdpCompanion companion) = CreateHarness();
        using var peer = new PhonePeer(port);
        using (companion)
        {
            companion.Start();
            OfferData first = await peer.DiscoverAsync();
            OfferData second = await peer.DiscoverAsync();

            Assert.NotEqual(first.ServerNonce, second.ServerNonce);
            Assert.Equal(first.InstallId, second.InstallId);
            Assert.Equal(companion.InstallIdHex, Convert.ToHexString(first.InstallId));
        }
    }

    [Fact]
    public async Task WrongPin_IsRejectedWithoutCreatingSession()
    {
        (int port, SessionManager sessions, NullVirtualPadBackend backend, _, UdpCompanion companion) = CreateHarness();
        using var peer = new PhonePeer(port);
        using (companion)
        {
            companion.Start();
            OfferData offer = await peer.DiscoverAsync();
            PhonePairResult paired = await peer.PairAsync(offer, "000000");

            Assert.False(paired.Success);
            Assert.NotNull(paired.Error);
            Assert.Equal((ushort)ErrorCode.WrongPin, paired.Error!.Code);
            Assert.Null(sessions.ActiveSession);
            Assert.False(backend.IsConnected);
            Assert.True(companion.GetStatistics().AuthenticationFailures >= 1);
        }
    }

    [Fact]
    public async Task Input_IsSubmittedAndEndpointIsPinned()
    {
        (int port, _, NullVirtualPadBackend backend, _, UdpCompanion companion) = CreateHarness();
        using var phone = new PhonePeer(port);
        using (companion)
        {
            companion.Start();
            OfferData offer = await phone.DiscoverAsync();
            PhonePairResult paired = await phone.PairAsync(offer, Pin);
            Assert.True(paired.Success);

            var state = new GamepadState(1, 3, 100, -200, 300, 400, 128, 255, 12_345);
            await phone.SendInputAsync(paired.SessionId, paired.SessionKey, state);
            await WaitUntilAsync(() => backend.SubmitCount == 1);
            Assert.Equal(state, backend.LastState);

            using var rogue = new PhonePeer(port);
            await rogue.SendInputWithSequenceAsync(paired.SessionId, paired.SessionKey, 1, state with { Buttons = 2 });
            byte[] error = await rogue.ReceiveUntilAsync(IsError);
            ErrorData decoded = PacketCodec.DecodeError(error);
            Assert.Equal((ushort)ErrorCode.UnknownSession, decoded.Code);
            Assert.Equal(1, backend.SubmitCount);
        }
    }

    [Fact]
    public async Task ReplayAndBadAuthentication_AreRejectedAndCounted()
    {
        (int port, _, NullVirtualPadBackend backend, _, UdpCompanion companion) = CreateHarness();
        using var peer = new PhonePeer(port);
        using (companion)
        {
            companion.Start();
            OfferData offer = await peer.DiscoverAsync();
            PhonePairResult paired = await peer.PairAsync(offer, Pin);
            Assert.True(paired.Success);

            var state = new GamepadState(0, 0, 0, 0, 0, 0, 0, 0, 1);
            await peer.SendInputWithSequenceAsync(paired.SessionId, paired.SessionKey, 1, state);
            await WaitUntilAsync(() => backend.SubmitCount == 1);

            await peer.SendInputWithSequenceAsync(paired.SessionId, paired.SessionKey, 1, state);
            byte[] replayError = await peer.ReceiveUntilAsync(IsError);
            Assert.Equal((ushort)ErrorCode.ReplayViolation, PacketCodec.DecodeError(replayError).Code);

            await peer.SendInputWithSequenceAsync(
                paired.SessionId,
                RandomNumberGenerator.GetBytes(32),
                2,
                state);
            byte[] authError = await peer.ReceiveUntilAsync(IsError);
            Assert.Equal((ushort)ErrorCode.AuthenticationFailed, PacketCodec.DecodeError(authError).Code);

            StatsSnapshot stats = companion.GetStatistics();
            Assert.True(stats.SequenceGaps >= 1);
            Assert.True(stats.AuthenticationFailures >= 1);
            Assert.True(stats.PacketsDropped >= 2);
            Assert.Equal(1, backend.SubmitCount);
        }
    }

    [Fact]
    public async Task PingPong_MeasuresRttAndSilenceExpiresSession()
    {
        (int port, SessionManager sessions, NullVirtualPadBackend backend, _, UdpCompanion companion) =
            CreateHarness(TimeSpan.FromMilliseconds(300), TimeSpan.FromMilliseconds(25));
        using var peer = new PhonePeer(port);
        using (companion)
        {
            companion.Start();
            OfferData offer = await peer.DiscoverAsync();
            PhonePairResult paired = await peer.PairAsync(offer, Pin);
            Assert.True(paired.Success);

            bool rttObserved = false;
            using var replyDeadline = new CancellationTokenSource(1500);
            try
            {
                while (!rttObserved && !replyDeadline.IsCancellationRequested)
                {
                    byte[] data = await peer.ReceiveAsync(replyDeadline.Token);
                    Header header = Header.Parse(data);
                    if (header.Type == MessageType.Ping)
                        await peer.SendHeartbeatAsync(MessageType.Pong, paired.SessionId, paired.SessionKey);
                    else if (header.Type == MessageType.Status)
                        rttObserved = companion.GetStatistics().LastRttMs is not null;
                }
            }
            catch (OperationCanceledException)
            {
                // Handled by the assertion below.
            }

            Assert.True(rttObserved, "Expected an RTT sample after PONG");
            Assert.True(companion.GetStatistics().RttSampleCount > 0);

            await WaitUntilAsync(() => sessions.ActiveSession is null && !backend.IsConnected, 2000);
            Assert.Null(sessions.ActiveSession);
            Assert.False(backend.IsConnected);
        }
    }

    [Fact]
    public async Task BackendRumble_IsForwardedToPairedPhone()
    {
        (int port, _, NullVirtualPadBackend backend, _, UdpCompanion companion) = CreateHarness();
        using var peer = new PhonePeer(port);
        using (companion)
        {
            companion.Start();
            OfferData offer = await peer.DiscoverAsync();
            PhonePairResult paired = await peer.PairAsync(offer, Pin);
            Assert.True(paired.Success);

            var command = new RumbleCommand(120, 200, 500, 0);
            backend.InjectRumble(command);

            byte[] datagram = await peer.ReceiveUntilAsync(d => IsType(d, MessageType.Rumble));
            Assert.Equal(command, PacketCodec.DecodeRumble(datagram, paired.SessionKey));
        }
    }

    [Fact]
    public async Task UnsupportedVersion_IsRejectedWithProtocolError()
    {
        (int port, _, _, _, UdpCompanion companion) = CreateHarness();
        using var peer = new PhonePeer(port);
        using (companion)
        {
            companion.Start();
            byte[] discover = PacketCodec.EncodeDiscover("Old Phone", 2);
            discover[4] = 2;
            await peer.SendAsync(discover);

            byte[] error = await peer.ReceiveUntilAsync(IsError);
            Assert.Equal((ushort)ErrorCode.UnsupportedVersion, PacketCodec.DecodeError(error).Code);
        }
    }

    [Fact]
    public void SessionManager_GeneratesUniqueNonZeroSessionIds()
    {
        var logger = new MemoryLogger();
        var sessions = new SessionManager(Pin, logger);
        byte[] installId = RandomNumberGenerator.GetBytes(16);
        var ids = new HashSet<uint>();
        var endpoints = new HashSet<string>();

        for (int i = 0; i < 12; i++)
        {
            OfferData offer = sessions.CreateOffer("Test PC", ProtocolConstants.Port, installId);
            byte[] phoneNonce = RandomNumberGenerator.GetBytes(8);
            byte[] provisioningKey = KeyDerivation.ProvisioningKey(
                offer.ServerNonce,
                System.Text.Encoding.ASCII.GetBytes(Pin));
            byte[] request = PacketCodec.EncodePairRequest(
                offer.ServerNonce,
                provisioningKey,
                phoneNonce,
                Pin);

            var endpoint = new IPEndPoint(IPAddress.Loopback, 40_000 + i);
            PairResult result = sessions.ProcessPairRequest(request, endpoint);

            Assert.Equal(PairStatus.Success, result.Status);
            Assert.NotNull(result.Session);
            Assert.NotEqual(0u, result.Session!.Id);
            Assert.True(ids.Add(result.Session.Id));
            Assert.True(endpoints.Add(result.Session.Endpoint.ToString()));
            sessions.ClearSession("next test case");
        }

        Assert.Equal(12, ids.Count);
    }

    private static (int Port, SessionManager Sessions, NullVirtualPadBackend Backend, MemoryLogger Logger, UdpCompanion Companion)
        CreateHarness(TimeSpan? sessionTimeout = null, TimeSpan? monitorInterval = null)
    {
        int port = FreePort();
        var logger = new MemoryLogger();
        var sessions = new SessionManager(Pin, logger, sessionTimeout: sessionTimeout);
        var backend = new NullVirtualPadBackend();
        var companion = new UdpCompanion(
            sessions,
            backend,
            logger,
            "Test PC",
            port,
            monitorInterval);
        return (port, sessions, backend, logger, companion);
    }

    private static int FreePort()
    {
        using var probe = new UdpClient(new IPEndPoint(IPAddress.Loopback, 0));
        return ((IPEndPoint)probe.Client.LocalEndPoint!).Port;
    }

    private sealed class DelayedBackend(TimeSpan delay) : IVirtualPadBackend
    {
        private readonly NullVirtualPadBackend _inner = new();
        public string DisplayName => "Delayed test backend";
        public bool IsConnected => _inner.IsConnected;
        public int SubmitCount => _inner.SubmitCount;
        public event EventHandler<RumbleCommand>? RumbleReceived
        {
            add => _inner.RumbleReceived += value;
            remove => _inner.RumbleReceived -= value;
        }
        public void Connect() { Thread.Sleep(delay); _inner.Connect(); }
        public void Disconnect() => _inner.Disconnect();
        public void Submit(GamepadState state) => _inner.Submit(state);
        public void Dispose() => _inner.Dispose();
    }

    private static bool IsError(byte[] datagram) => IsType(datagram, MessageType.Error);

    private static bool IsType(byte[] datagram, MessageType type)
    {
        try { return Header.Parse(datagram).Type == type; }
        catch (ProtocolException) { return false; }
    }

    private static async Task WaitUntilAsync(Func<bool> condition, int timeoutMs = 3000)
    {
        using var cts = new CancellationTokenSource(timeoutMs);
        try
        {
            while (!condition()) await Task.Delay(10, cts.Token);
        }
        catch (OperationCanceledException)
        {
            throw new TimeoutException("Condition was not met before timeout");
        }
    }
}
