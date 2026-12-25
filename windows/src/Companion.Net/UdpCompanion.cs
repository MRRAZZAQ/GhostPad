using System.Diagnostics;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using Companion.Core;
using Companion.Protocol;
using Companion.VirtualPad;

namespace Companion.Net;

/// <summary>
/// UDP companion listener: discovery/offers, PIN pairing, authenticated input,
/// heartbeat RTT sampling, rumble forwarding and connection monitoring.
/// The virtual pad backend is isolated behind <see cref="IVirtualPadBackend"/>.
/// </summary>
public sealed class UdpCompanion : IDisposable
{
    private readonly SessionManager _sessions;
    private readonly IVirtualPadBackend _backend;
    private readonly IAppLogger _logger;
    private readonly ConnectionStatistics _statistics;
    private readonly string _pcName;
    private readonly byte[] _installId = RandomNumberGenerator.GetBytes(16);
    private readonly int _port;
    private readonly TimeSpan _monitorInterval;
    private readonly long _pingIntervalTicks;
    private readonly object _sendGate = new();
    private readonly object _pingGate = new();

    private UdpClient? _socket;
    private CancellationTokenSource? _cts;
    private Task? _receiveTask;
    private Task? _monitorTask;
    private bool _awaitingPong;
    private long _pingTimestamp;
    private bool _disposed;

    public UdpCompanion(
        SessionManager sessions,
        IVirtualPadBackend backend,
        IAppLogger logger,
        string? pcName = null,
        int port = ProtocolConstants.Port,
        TimeSpan? monitorInterval = null,
        ConnectionStatistics? statistics = null)
    {
        if (port is < 1 or > 65535) throw new ArgumentOutOfRangeException(nameof(port));

        _sessions = sessions;
        _backend = backend;
        _logger = logger;
        _statistics = statistics ?? new ConnectionStatistics();
        _pcName = TruncateUtf8(pcName ?? Environment.MachineName, 32);
        _port = port;
        _monitorInterval = monitorInterval ?? TimeSpan.FromMilliseconds(500);
        _pingIntervalTicks = Math.Max(1, (long)(_monitorInterval.TotalSeconds * Stopwatch.Frequency));
    }

    public bool IsRunning => _socket is not null && _cts is not null;

    public string InstallIdHex => Convert.ToHexString(_installId);

    public StatsSnapshot GetStatistics() => _statistics.Snapshot();

    public void Start()
    {
        if (_disposed) throw new ObjectDisposedException(nameof(UdpCompanion));
        if (IsRunning) return;

        var cts = new CancellationTokenSource();
        var socket = new UdpClient(new IPEndPoint(IPAddress.Any, _port));
        socket.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.Broadcast, true);

        _socket = socket;
        _cts = cts;
        _backend.RumbleReceived += OnRumbleReceived;

        _receiveTask = Task.Run(() => ReceiveLoopAsync(socket, cts.Token));
        _monitorTask = Task.Run(() => MonitorLoopAsync(cts.Token));

        _logger.Info("Network", $"UDP companion listening on port {_port}; install {InstallIdHex}");
        _logger.Info("VirtualPad", $"Backend ready: {_backend.DisplayName} (not connected until pairing)");
    }

    public async Task StopAsync()
    {
        CancellationTokenSource? cts = _cts;
        if (cts is null) return;

        cts.Cancel();
        try { _socket?.Close(); }
        catch (SocketException ex) { _logger.Debug("Network", $"Socket close: {ex.Message}"); }

        await ObserveAsync(_receiveTask, "receive");
        await ObserveAsync(_monitorTask, "monitor");

        cts.Dispose();
        _backend.RumbleReceived -= OnRumbleReceived;
        _socket = null;
        _cts = null;
        _receiveTask = null;
        _monitorTask = null;

        lock (_pingGate)
        {
            _awaitingPong = false;
        }

        try { _backend.Disconnect(); }
        catch (Exception ex) { _logger.Error("VirtualPad", "Backend disconnect failed", ex); }
        _sessions.ClearSession("Companion stopped");
        _logger.Info("Network", "UDP companion stopped");
    }

    public void Dispose()
    {
        if (_disposed) return;
        if (IsRunning) StopAsync().GetAwaiter().GetResult();
        _disposed = true;
    }

    private async Task ObserveAsync(Task? task, string name)
    {
        if (task is null) return;
        try { await task; }
        catch (OperationCanceledException) { }
        catch (ObjectDisposedException) { }
        catch (Exception ex) { _logger.Debug("Network", $"{name} loop ended: {ex.Message}"); }
    }

    private async Task ReceiveLoopAsync(UdpClient socket, CancellationToken token)
    {
        while (!token.IsCancellationRequested)
        {
            UdpReceiveResult received;
            try
            {
                received = await socket.ReceiveAsync(token);
            }
            catch (OperationCanceledException) { break; }
            catch (ObjectDisposedException) { break; }
            catch (SocketException ex)
            {
                if (token.IsCancellationRequested) break;
                _logger.Warning("Network", $"UDP receive failed: {ex.Message}");
                continue;
            }
            catch (Exception ex) when (token.IsCancellationRequested)
            {
                _logger.Debug("Network", $"UDP receive stopped: {ex.Message}");
                break;
            }

            try
            {
                ProcessDatagram(received.Buffer, received.RemoteEndPoint);
            }
            catch (Exception ex)
            {
                _logger.Error("Network", $"Unhandled error processing datagram from {received.RemoteEndPoint}", ex);
                _statistics.RecordDropped();
            }
        }
    }

    private void ProcessDatagram(byte[] datagram, IPEndPoint remote)
    {
        if (datagram.Length > ProtocolConstants.MaxDatagram)
        {
            Reject(new ProtocolException(
                ErrorCode.PayloadTooLarge,
                $"Datagram length {datagram.Length} exceeds {ProtocolConstants.MaxDatagram}"), remote);
            return;
        }

        Header header;
        try
        {
            header = Header.Parse(datagram);
        }
        catch (ProtocolException ex)
        {
            Reject(ex, remote);
            return;
        }

        switch (header.Type)
        {
            case MessageType.Discover:
                HandleDiscover(datagram, remote);
                break;
            case MessageType.PairRequest:
                HandlePairRequest(datagram, remote);
                break;
            case MessageType.Input:
                HandleInput(datagram, header, remote);
                break;
            case MessageType.Ping:
                HandlePing(datagram, header, remote);
                break;
            case MessageType.Pong:
                HandlePong(datagram, header, remote);
                break;
            case MessageType.Rumble:
                Reject(new ProtocolException(ErrorCode.Malformed, "RUMBLE is PC-to-phone only"), remote);
                break;
            case MessageType.Status:
                Reject(new ProtocolException(ErrorCode.Malformed, "STATUS is PC-to-phone only"), remote);
                break;
            case MessageType.Error:
                HandleError(datagram, remote);
                break;
            default:
                Reject(new ProtocolException(ErrorCode.Malformed, $"Unexpected message {header.Type}"), remote);
                break;
        }
    }

    private void HandleDiscover(byte[] datagram, IPEndPoint remote)
    {
        try
        {
            DiscoverRequest request = PacketCodec.DecodeDiscover(datagram);
            if (request.HighestVersion < ProtocolConstants.Version)
            {
                Reject(new ProtocolException(ErrorCode.UnsupportedVersion, "Phone protocol version is too old"), remote);
                return;
            }

            OfferData offer = _sessions.CreateOffer(_pcName, (ushort)_port, _installId);
            Send(PacketCodec.EncodeOffer(offer), remote);
            _statistics.RecordReceived();
            _logger.Info("Network", $"DISCOVER from {remote} '{request.PhoneName}'; sent OFFER");
        }
        catch (ProtocolException ex)
        {
            Reject(ex, remote);
        }
    }

    private void HandlePairRequest(byte[] datagram, IPEndPoint remote)
    {
        PairResult result = _sessions.ProcessPairRequest(datagram, remote);
        _statistics.RecordReceived();

        switch (result.Status)
        {
            case PairStatus.Success:
                try
                {
                    _backend.Connect();
                }
                catch (Exception ex)
                {
                    _sessions.ClearSession("Virtual pad backend failed to connect");
                    _statistics.RecordDropped();
                    SendError(ErrorCode.BackendUnavailable, "Virtual pad backend is unavailable", remote);
                    _logger.Error("VirtualPad", "Backend Connect() failed", ex);
                    return;
                }

                // Backend initialization happens before PAIR_RESPONSE. Refresh
                // the session clock so slow driver startup doesn't consume the
                // phone's first active-session timeout window.
                _sessions.Touch(result.Session!);

                bool pairResponseSent = Send(PacketCodec.EncodePairResponse(
                    result.ServerNonce!,
                    result.ProvisioningKey!,
                    0,
                    result.Session!.Id), remote);

                lock (_pingGate)
                {
                    _awaitingPong = false;
                }

                if (!pairResponseSent)
                {
                    // The phone never learned the session key, so roll back the
                    // busy session and backend instead of blocking its retry.
                    try { _backend.Disconnect(); }
                    catch (Exception ex) { _logger.Error("VirtualPad", "Backend rollback failed", ex); }
                    _sessions.ClearSession("PAIR_RESPONSE could not be delivered");
                    _statistics.RecordDropped();
                    _logger.Warning("Network", $"PAIR_RESPONSE delivery failed for session {result.Session.Id}; rolled back");
                    break;
                }

                _logger.Info("Network", $"PAIR_RESPONSE success for session {result.Session.Id} -> {remote}");
                break;

            case PairStatus.Busy:
                _statistics.RecordDropped();
                Send(PacketCodec.EncodePairResponse(
                    result.ServerNonce!,
                    result.ProvisioningKey!,
                    2,
                    0), remote);
                _logger.Warning("Network", "PAIR_REQUEST rejected: busy");
                break;

            case PairStatus.WrongPin:
                _statistics.RecordDropped(authenticationFailure: true);
                SendError(ErrorCode.WrongPin, result.Message, remote);
                _logger.Warning("Network", "PAIR_REQUEST rejected: wrong PIN");
                break;

            default:
                _statistics.RecordDropped();
                SendError(ErrorCode.Malformed, result.Message, remote);
                _logger.Warning("Network", $"PAIR_REQUEST rejected: {result.Message}");
                break;
        }
    }

    private void HandleInput(byte[] datagram, Header header, IPEndPoint remote)
    {
        CompanionSession? session = ValidateSession(header, remote, out ErrorCode error, out string message);
        if (session is null)
        {
            DropAndReport(error, message, remote);
            return;
        }

        GamepadState state;
        try
        {
            state = PacketCodec.DecodeInput(datagram, session.KeyMemory.ToArray());
        }
        catch (ProtocolException ex)
        {
            _statistics.RecordDropped(ex.Code == ErrorCode.AuthenticationFailed);
            SendError(ex.Code, ex.Message, remote);
            return;
        }

        if (!session.AcceptInbound(header.Sequence))
        {
            _statistics.RecordSequenceGap();
            SendError(ErrorCode.ReplayViolation, "Duplicate or replayed INPUT sequence", remote);
            _logger.Warning("Network", $"Replay violation from {remote}: sequence {header.Sequence}");
            return;
        }

        _statistics.RecordReceived();
        _statistics.RecordInput();
        _sessions.Touch(session);

        try
        {
            _backend.Submit(state);
        }
        catch (Exception ex)
        {
            _logger.Error("VirtualPad", "Backend Submit() failed", ex);
        }
    }

    private void HandlePing(byte[] datagram, Header header, IPEndPoint remote)
    {
        CompanionSession? session = ValidateSession(header, remote, out ErrorCode error, out string message);
        if (session is null)
        {
            DropAndReport(error, message, remote);
            return;
        }

        try
        {
            PacketCodec.DecodeHeartbeat(
                datagram,
                session.KeyMemory.ToArray(),
                MessageType.Ping,
                ProtocolConstants.DirectionPhoneToPc);
        }
        catch (ProtocolException ex)
        {
            _statistics.RecordDropped(ex.Code == ErrorCode.AuthenticationFailed);
            SendError(ex.Code, ex.Message, remote);
            return;
        }

        if (!session.AcceptInbound(header.Sequence))
        {
            _statistics.RecordSequenceGap();
            SendError(ErrorCode.ReplayViolation, "Duplicate or replayed PING sequence", remote);
            return;
        }

        _statistics.RecordReceived();
        _sessions.Touch(session);

        try
        {
            uint sequence = session.NextOutboundSequence();
            Send(PacketCodec.EncodeHeartbeat(
                session.KeyMemory.ToArray(),
                session.Id,
                sequence,
                MessageType.Pong,
                ProtocolConstants.DirectionPcToPhone), session.Endpoint);
        }
        catch (ProtocolException ex)
        {
            _logger.Warning("Network", $"Failed to encode PONG: {ex.Message}");
        }
    }

    private void HandlePong(byte[] datagram, Header header, IPEndPoint remote)
    {
        CompanionSession? session = ValidateSession(header, remote, out ErrorCode error, out string message);
        if (session is null)
        {
            DropAndReport(error, message, remote);
            return;
        }

        try
        {
            // Direction identifies the sender (phone), even though PONG is a reply to our PING.
            PacketCodec.DecodeHeartbeat(
                datagram,
                session.KeyMemory.ToArray(),
                MessageType.Pong,
                ProtocolConstants.DirectionPhoneToPc);
        }
        catch (ProtocolException ex)
        {
            _statistics.RecordDropped(ex.Code == ErrorCode.AuthenticationFailed);
            SendError(ex.Code, ex.Message, remote);
            return;
        }

        if (!session.AcceptInbound(header.Sequence))
        {
            _statistics.RecordSequenceGap();
            SendError(ErrorCode.ReplayViolation, "Duplicate or replayed PONG sequence", remote);
            return;
        }

        _statistics.RecordReceived();
        _sessions.Touch(session);

        lock (_pingGate)
        {
            if (_awaitingPong)
            {
                long elapsed = Stopwatch.GetTimestamp() - _pingTimestamp;
                int rttMs = (int)Math.Clamp(elapsed * 1000 / Stopwatch.Frequency, 0, int.MaxValue);
                _statistics.RecordRtt(rttMs);
                _awaitingPong = false;
            }
        }
    }

    private void HandleError(byte[] datagram, IPEndPoint remote)
    {
        try
        {
            ErrorData error = PacketCodec.DecodeError(datagram);
            _statistics.RecordReceived();
            _logger.Warning("Network", $"Peer error {error.Code} from {remote}: {error.Message}");
        }
        catch (ProtocolException ex)
        {
            _statistics.RecordDropped();
            _logger.Warning("Network", $"Malformed ERROR from {remote}: {ex.Message}");
        }
    }

    private CompanionSession? ValidateSession(
        Header header,
        IPEndPoint remote,
        out ErrorCode error,
        out string message)
    {
        CompanionSession? session = _sessions.ActiveSession;
        if (session is null)
        {
            error = ErrorCode.UnknownSession;
            message = "No active session";
            return null;
        }

        if (!session.Endpoint.Equals(remote))
        {
            error = ErrorCode.UnknownSession;
            message = $"Endpoint {remote} is not pinned to session {session.Id}";
            return null;
        }

        if (header.SessionId != session.Id)
        {
            error = ErrorCode.UnknownSession;
            message = $"Session id {header.SessionId} does not match active session {session.Id}";
            return null;
        }

        error = default;
        message = string.Empty;
        return session;
    }

    private void DropAndReport(ErrorCode error, string message, IPEndPoint remote)
    {
        _statistics.RecordDropped();
        SendError(error, message, remote);
        _logger.Warning("Network", $"Dropped datagram from {remote}: {message}");
    }

    private void Reject(ProtocolException ex, IPEndPoint remote)
    {
        _statistics.RecordDropped(ex.Code == ErrorCode.AuthenticationFailed);
        SendError(ex.Code, ex.Message, remote);
        _logger.Warning("Network", $"Rejected datagram from {remote}: {ex.Message}");
    }

    private async Task MonitorLoopAsync(CancellationToken token)
    {
        while (!token.IsCancellationRequested)
        {
            try
            {
                await Task.Delay(_monitorInterval, token);
            }
            catch (OperationCanceledException) { break; }

            try
            {
                if (_sessions.CheckTimeout(out CompanionSession? expired))
                {
                    try { _backend.Disconnect(); }
                    catch (Exception ex) { _logger.Error("VirtualPad", "Backend disconnect on timeout failed", ex); }

                    lock (_pingGate) _awaitingPong = false;
                    _logger.Warning("VirtualPad", $"Virtual pad disconnected after timeout of session {expired!.Id}");
                }

                CompanionSession? session = _sessions.ActiveSession;
                if (session is null) continue;

                bool sendPing;
                lock (_pingGate)
                {
                    if (_awaitingPong && Stopwatch.GetTimestamp() - _pingTimestamp > _pingIntervalTicks)
                    {
                        _awaitingPong = false;
                        _statistics.RecordDropped();
                        _logger.Debug("Network", "PONG not received before next heartbeat window");
                    }

                    sendPing = !_awaitingPong;
                }

                if (sendPing) SendPing(session);
                SendStatus(session);
            }
            catch (OperationCanceledException) { break; }
            catch (Exception ex)
            {
                // A single failed monitor tick must never kill timeout enforcement.
                _logger.Warning("Network", $"Monitor tick failed: {ex.Message}");
            }
        }
    }

    private void SendPing(CompanionSession session)
    {
        byte[] packet;
        lock (_pingGate)
        {
            uint sequence = session.NextOutboundSequence();
            packet = PacketCodec.EncodeHeartbeat(
                session.KeyMemory.ToArray(),
                session.Id,
                sequence,
                MessageType.Ping,
                ProtocolConstants.DirectionPcToPhone);
            _pingTimestamp = Stopwatch.GetTimestamp();
            _awaitingPong = true;
        }

        try
        {
            if (!Send(packet, session.Endpoint))
                lock (_pingGate) _awaitingPong = false;
        }
        catch (Exception ex)
        {
            lock (_pingGate) _awaitingPong = false;
            _logger.Warning("Network", $"Failed to send PING: {ex.Message}");
        }
    }

    private void SendStatus(CompanionSession session)
    {
        try
        {
            StatsSnapshot stats = _statistics.Snapshot();
            ushort rtt = stats.LastRttMs is int value
                ? (ushort)Math.Clamp(value, 0, ushort.MaxValue)
                : (ushort)0;
            ushort flags = (ushort)(_backend.IsConnected ? 1 : 0);
            var status = new StatusInfo(stats.PacketsReceived, stats.PacketsDropped, rtt, flags);

            byte[] packet = PacketCodec.EncodeStatus(
                session.KeyMemory.ToArray(),
                session.Id,
                session.NextOutboundSequence(),
                status);
            Send(packet, session.Endpoint);
        }
        catch (Exception ex)
        {
            _logger.Warning("Network", $"Failed to send STATUS: {ex.Message}");
        }
    }

    private void OnRumbleReceived(object? sender, RumbleCommand command)
    {
        CompanionSession? session = _sessions.ActiveSession;
        if (session is null)
        {
            _logger.Debug("Rumble", "Dropped force-feedback event: no active session");
            return;
        }

        try
        {
            byte[] packet = PacketCodec.EncodeRumble(
                session.KeyMemory.ToArray(),
                session.Id,
                session.NextOutboundSequence(),
                command);
            Send(packet, session.Endpoint);
            _logger.Info("Rumble", $"Forwarded rumble L={command.Left} R={command.Right} to {session.Endpoint}");
        }
        catch (ProtocolException ex)
        {
            _logger.Warning("Rumble", $"Failed to encode RUMBLE: {ex.Message}");
        }
    }

    private void SendError(ErrorCode code, string message, IPEndPoint remote)
    {
        try
        {
            string safeMessage = message.Length > 120 ? message[..120] : message;
            Send(PacketCodec.EncodeError(code, safeMessage), remote);
        }
        catch (Exception ex)
        {
            _logger.Debug("Network", $"Could not send ERROR datagram: {ex.Message}");
        }
    }

    /// <summary>Returns false if the datagram could not be delivered.</summary>
    private bool Send(byte[] datagram, IPEndPoint endpoint)
    {
        UdpClient? socket = _socket;
        if (socket is null) return false;

        try
        {
            lock (_sendGate) socket.Send(datagram, datagram.Length, endpoint);
            return true;
        }
        catch (ObjectDisposedException) { return false; }
        catch (SocketException ex)
        {
            _logger.Warning("Network", $"UDP send to {endpoint} failed: {ex.Message}");
            return false;
        }
    }

    private static string TruncateUtf8(string value, int maxBytes)
    {
        byte[] bytes = Encoding.UTF8.GetBytes(value);
        if (bytes.Length <= maxBytes) return value;
        return Encoding.UTF8.GetString(bytes, 0, maxBytes);
    }
}
