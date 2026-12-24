using System.Buffers.Binary;
using System.Net;
using System.Security.Cryptography;
using System.Text;
using Companion.Core;
using Companion.Protocol;

namespace Companion.Net;

public enum PairStatus
{
    Success,
    WrongPin,
    Busy,
    Invalid
}

public sealed record PairResult(
    PairStatus Status,
    CompanionSession? Session,
    byte[]? ServerNonce,
    byte[]? ProvisioningKey,
    string Message);

/// <summary>
/// One paired phone. Owns the independent send/receive replay windows and the
/// last-activity timestamp used for the connection timeout.
/// </summary>
public sealed class CompanionSession
{
    private readonly object _gate = new();
    private readonly byte[] _key;
    private readonly ReplayWindow _inbound = new();
    private readonly ReplayWindow _outbound = new();
    private DateTimeOffset _lastActivity;

    internal CompanionSession(
        uint id,
        byte[] key,
        byte[] serverNonce,
        IPEndPoint endpoint,
        DateTimeOffset createdAt)
    {
        Id = id;
        _key = key;
        ServerNonce = serverNonce;
        Endpoint = endpoint;
        CreatedAt = createdAt;
        _lastActivity = createdAt;
    }

    public uint Id { get; }
    public byte[] ServerNonce { get; }
    public IPEndPoint Endpoint { get; }
    public DateTimeOffset CreatedAt { get; }

    /// <summary>Session key bytes. Treat as read-only; use KeyMemory in production code.</summary>
    public ReadOnlyMemory<byte> KeyMemory => _key;

    public DateTimeOffset LastActivity
    {
        get { lock (_gate) return _lastActivity; }
    }

    public uint LastInboundSequence
    {
        get { lock (_gate) return _inbound.LastSequence; }
    }

    public uint LastOutboundSequence
    {
        get { lock (_gate) return _outbound.LastSequence; }
    }

    public bool AcceptInbound(uint sequence)
    {
        lock (_gate) return _inbound.Accept(sequence);
    }

    /// <summary>Allocates the next outbound sequence, skipping zero on wrap.</summary>
    public uint NextOutboundSequence()
    {
        lock (_gate)
        {
            uint next = ReplayWindow.Next(_outbound.LastSequence);
            _outbound.Accept(next);
            return next;
        }
    }

    public void Touch()
    {
        lock (_gate) _lastActivity = DateTimeOffset.UtcNow;
    }

    public bool IsExpired(TimeSpan timeout, DateTimeOffset now)
    {
        lock (_gate) return now - _lastActivity > timeout;
    }
}

/// <summary>
/// Discovery offers, PIN pairing, cryptographically secure session generation,
/// endpoint pinning and session timeout state. No sockets or driver dependencies.
/// </summary>
public sealed class SessionManager
{
    private sealed record PendingOffer(OfferData Offer, DateTimeOffset CreatedAt);

    private readonly byte[] _pinAscii;
    private readonly IAppLogger _logger;
    private readonly TimeSpan _offerTtl;
    private readonly object _gate = new();
    private readonly Dictionary<string, PendingOffer> _offers = new(StringComparer.Ordinal);
    private CompanionSession? _active;

    public SessionManager(
        string pin,
        IAppLogger logger,
        TimeSpan? offerTtl = null,
        TimeSpan? sessionTimeout = null)
    {
        if (pin.Length != 6 || pin.Any(c => c is < '0' or > '9'))
            throw new ArgumentException("PIN must be exactly six decimal digits", nameof(pin));

        _pinAscii = Encoding.ASCII.GetBytes(pin);
        _logger = logger;
        _offerTtl = offerTtl ?? TimeSpan.FromSeconds(10);
        SessionTimeout = sessionTimeout ?? TimeSpan.FromSeconds(5);
    }

    public TimeSpan SessionTimeout { get; }

    public CompanionSession? ActiveSession
    {
        get { lock (_gate) return _active; }
    }

    /// <summary>Creates an OFFER backed by a fresh CSPRNG server nonce.</summary>
    public OfferData CreateOffer(string pcName, ushort port, byte[] installId)
    {
        if (installId.Length != 16)
            throw new ArgumentException("Install identifier must be 16 bytes", nameof(installId));

        byte[] serverNonce = RandomNumberGenerator.GetBytes(8);
        var offer = new OfferData(pcName, ProtocolConstants.Version, port, serverNonce, installId);
        string key = Convert.ToHexString(serverNonce);

        lock (_gate)
        {
            PruneOffersLocked(DateTimeOffset.UtcNow);
            _offers[key] = new PendingOffer(offer, DateTimeOffset.UtcNow);
        }

        _logger.Debug("Session", $"Created OFFER with server nonce {key}");
        return offer;
    }

    /// <summary>
    /// Verifies a PAIR_REQUEST against the configured PIN, creates a fresh
    /// random session id/key on success, and pins the phone endpoint.
    /// </summary>
    public PairResult ProcessPairRequest(byte[] datagram, IPEndPoint endpoint)
    {
        Header header;
        try
        {
            header = Header.Parse(datagram);
        }
        catch (ProtocolException ex)
        {
            return Invalid(ex.Message);
        }

        if (header.Type != MessageType.PairRequest ||
            !header.Protected ||
            header.SessionId != 0 ||
            header.Sequence != 0)
        {
            return Invalid("Malformed PAIR_REQUEST header");
        }

        DateTimeOffset now = DateTimeOffset.UtcNow;
        lock (_gate)
        {
            PruneOffersLocked(now);

            PendingOffer? matched = null;
            byte[]? provisioningKey = null;
            PairRequest? request = null;

            foreach (PendingOffer pending in _offers.Values.ToArray())
            {
                byte[] candidate = KeyDerivation.ProvisioningKey(pending.Offer.ServerNonce, _pinAscii);
                try
                {
                    request = PacketCodec.DecodePairRequest(datagram, pending.Offer.ServerNonce, candidate);
                    matched = pending;
                    provisioningKey = candidate;
                    break;
                }
                catch (ProtocolException ex) when (ex.Code == ErrorCode.AuthenticationFailed)
                {
                    // Wrong PIN for this offer; try the next pending offer.
                }
                catch (ProtocolException ex)
                {
                    return Invalid(ex.Message);
                }
            }

            if (matched is null || provisioningKey is null || request is null)
            {
                _logger.Warning("Session", "Rejected PAIR_REQUEST: PIN mismatch or unknown offer");
                return new PairResult(
                    PairStatus.WrongPin,
                    null,
                    null,
                    null,
                    "PIN mismatch or expired discovery offer");
            }

            _offers.Remove(Convert.ToHexString(matched.Offer.ServerNonce));

            if (_active is not null && !_active.IsExpired(SessionTimeout, now))
            {
                _logger.Warning("Session", "Rejected PAIR_REQUEST: another phone is already paired");
                return new PairResult(
                    PairStatus.Busy,
                    null,
                    matched.Offer.ServerNonce,
                    provisioningKey,
                    "Another phone is already paired");
            }

            uint sessionId = NewSessionId();
            byte[] sessionKey = KeyDerivation.SessionKey(
                matched.Offer.ServerNonce,
                request.PhoneNonce,
                provisioningKey);

            var session = new CompanionSession(
                sessionId,
                sessionKey,
                matched.Offer.ServerNonce,
                endpoint,
                now);

            _active = session;
            _logger.Info("Session", $"Paired session {sessionId} with {endpoint}");
            return new PairResult(
                PairStatus.Success,
                session,
                matched.Offer.ServerNonce,
                provisioningKey,
                "Paired");
        }
    }

    public void Touch(CompanionSession session)
    {
        CompanionSession? current;
        lock (_gate) current = _active;
        if (ReferenceEquals(current, session)) session.Touch();
    }

    public void ClearSession(string reason)
    {
        CompanionSession? previous;
        lock (_gate)
        {
            previous = _active;
            _active = null;
        }

        if (previous is not null)
            _logger.Info("Session", $"Cleared session {previous.Id}: {reason}");
    }

    /// <summary>Expires a silent session. Returns the expired session for cleanup by the caller.</summary>
    public bool CheckTimeout(out CompanionSession? expired)
    {
        DateTimeOffset now = DateTimeOffset.UtcNow;
        CompanionSession? local = null;

        lock (_gate)
        {
            if (_active is not null && _active.IsExpired(SessionTimeout, now))
            {
                local = _active;
                _active = null;
            }
        }

        if (local is not null)
            _logger.Warning("Session", $"Session {local.Id} timed out after {SessionTimeout.TotalMilliseconds:0} ms");

        expired = local;
        return local is not null;
    }

    private void PruneOffersLocked(DateTimeOffset now)
    {
        foreach (string key in _offers.Keys.ToArray())
        {
            if (now - _offers[key].CreatedAt > _offerTtl)
                _offers.Remove(key);
        }
    }

    private static uint NewSessionId()
    {
        while (true)
        {
            uint id = BinaryPrimitives.ReadUInt32LittleEndian(RandomNumberGenerator.GetBytes(4));
            if (id != 0) return id; // Zero is reserved for pre-pairing messages.
        }
    }

    private static PairResult Invalid(string message) =>
        new(PairStatus.Invalid, null, null, null, message);
}
