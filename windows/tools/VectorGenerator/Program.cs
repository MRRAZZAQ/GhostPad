using System.Buffers.Binary;
using System.Text;
using System.Text.Json;
using Companion.Core;
using Companion.Protocol;

// Deterministic golden-vector generator for protocol v1.
// Output is consumed by both the C# xUnit suite and the Kotlin JVM runner.

static string Hex(byte[] bytes) => Convert.ToHexString(bytes).ToLowerInvariant();
static byte[] Seq(int start, int count) => Enumerable.Range(start, count).Select(i => (byte)i).ToArray();

static byte[] GamepadBytes(GamepadState s)
{
    byte[] p = new byte[18];
    BinaryPrimitives.WriteUInt16LittleEndian(p.AsSpan(0), s.Buttons);
    p[2] = s.Dpad;
    BinaryPrimitives.WriteInt16LittleEndian(p.AsSpan(4), s.LeftX);
    BinaryPrimitives.WriteInt16LittleEndian(p.AsSpan(6), s.LeftY);
    BinaryPrimitives.WriteInt16LittleEndian(p.AsSpan(8), s.RightX);
    BinaryPrimitives.WriteInt16LittleEndian(p.AsSpan(10), s.RightY);
    p[12] = s.LeftTrigger;
    p[13] = s.RightTrigger;
    BinaryPrimitives.WriteUInt32LittleEndian(p.AsSpan(14), s.TimestampMs);
    return p;
}

static byte[] RumbleBytes(RumbleCommand c)
{
    byte[] p = new byte[6];
    p[0] = c.Left;
    p[1] = c.Right;
    BinaryPrimitives.WriteUInt16LittleEndian(p.AsSpan(2), c.DurationMs);
    p[4] = c.Mode;
    return p;
}

static byte[] StatusBytes(StatusInfo s)
{
    byte[] p = new byte[12];
    BinaryPrimitives.WriteUInt32LittleEndian(p.AsSpan(0), s.PacketsReceived);
    BinaryPrimitives.WriteUInt32LittleEndian(p.AsSpan(4), s.PacketsDropped);
    BinaryPrimitives.WriteUInt16LittleEndian(p.AsSpan(8), s.RttMs);
    BinaryPrimitives.WriteUInt16LittleEndian(p.AsSpan(10), s.Flags);
    return p;
}

static byte[] PairRespBytes(uint sessionId)
{
    byte[] p = new byte[6];
    BitConverter.GetBytes(sessionId).CopyTo(p, 2);
    return p;
}

string outputPath;
if (args.Length > 0)
{
    outputPath = args[0];
}
else
{
    DirectoryInfo? dir = new(AppContext.BaseDirectory);
    while (dir is not null && !File.Exists(Path.Combine(dir.FullName, "docs", "02-protocol.md")))
        dir = dir.Parent;
    if (dir is null) throw new InvalidOperationException("Cannot locate repository root (docs/02-protocol.md not found).");
    outputPath = Path.Combine(dir.FullName, "shared", "protocol", "vectors.json");
}

// Fixed test inputs — no randomness, so every run is byte-for-byte identical.
byte[] serverNonce = Seq(0xA0, 8);
byte[] phoneNonce = Seq(0xB0, 8);
byte[] installId = Seq(0xC0, 16);
const string pin = "123456";
byte[] provisioningKey = KeyDerivation.ProvisioningKey(serverNonce, Encoding.ASCII.GetBytes(pin));
byte[] sessionKey = KeyDerivation.SessionKey(serverNonce, phoneNonce, provisioningKey);
byte[] wrongPinKey = KeyDerivation.ProvisioningKey(serverNonce, Encoding.ASCII.GetBytes("654321"));
byte[] wrongSessionKey = Seq(0x11, 32);
const uint sessionId = 0x12345678u;
const uint sequence = 1u;
const byte phoneToPc = ProtocolConstants.DirectionPhoneToPc;
const byte pcToPhone = ProtocolConstants.DirectionPcToPhone;

byte[] pairingNonce = KeyDerivation.PairingNonce(provisioningKey, serverNonce, phoneToPc);
byte[] pairResponseNonce = KeyDerivation.PairingNonce(provisioningKey, serverNonce, pcToPhone);
byte[] sessionNonce = KeyDerivation.SessionNonce(sessionKey, sessionId, sequence, phoneToPc);
byte[] pairingPlain = new byte[22];
phoneNonce.CopyTo(pairingPlain, 0);
Encoding.ASCII.GetBytes(pin).CopyTo(pairingPlain, 8);

var state = new GamepadState(0x0001, 3, 1000, -1000, -500, 2000, 128, 0, 123456789u);
var extremes = new GamepadState(0x07FF, 8, short.MinValue, short.MaxValue, short.MaxValue, short.MinValue, 255, 255, uint.MaxValue);
var rumble = new RumbleCommand(200, 100, 0xFFFF, 1);
var status = new StatusInfo(1000, 3, 12, 3);

List<Dictionary<string, string>> cases = [];

static Dictionary<string, string> B(string name, string type, string operation) => new()
{
    ["name"] = name,
    ["type"] = type,
    ["operation"] = operation,
    ["version"] = "1",
    ["direction"] = "0",
    ["session_id"] = "0",
    ["sequence"] = "0",
    ["key"] = "",
    ["nonce"] = "",
    ["header"] = "",
    ["plaintext"] = "",
    ["aad"] = "",
    ["ciphertext"] = "",
    ["tag"] = "",
    ["packet"] = "",
    ["expected_error"] = ""
};

void FillProtected(Dictionary<string, string> d, byte[] packet, byte[] key, byte[] nonce, byte[] plaintext)
{
    d["packet"] = Hex(packet);
    d["header"] = Hex(packet[..16]);
    d["aad"] = Hex(packet[..16]);
    d["key"] = Hex(key);
    d["nonce"] = Hex(nonce);
    d["plaintext"] = Hex(plaintext);
    d["ciphertext"] = Hex(packet[16..^16]);
    d["tag"] = Hex(packet[^16..]);
}

byte[] inputPacket = PacketCodec.EncodeInput(sessionKey, sessionId, sequence, state);
byte[] pairRequestPacket = PacketCodec.EncodePairRequest(serverNonce, provisioningKey, phoneNonce, pin);

// ---- positive cases ----

{
    var d = B("discover_basic", "DISCOVER", "discover");
    byte[] p = PacketCodec.EncodeDiscover("TestPhone", 1);
    d["packet"] = Hex(p);
    d["header"] = Hex(p[..16]);
    d["plaintext"] = Hex(p[16..]);
    d["d_name"] = "TestPhone";
    d["d_version"] = "1";
    cases.Add(d);
}
{
    var d = B("offer_basic", "OFFER", "offer");
    byte[] p = PacketCodec.EncodeOffer(new OfferData("TestPC", 1, 27381, serverNonce, installId));
    d["packet"] = Hex(p);
    d["header"] = Hex(p[..16]);
    d["plaintext"] = Hex(p[16..]);
    d["d_name"] = "TestPC";
    d["d_version"] = "1";
    d["d_port"] = "27381";
    d["d_server_nonce"] = Hex(serverNonce);
    d["d_install_id"] = Hex(installId);
    cases.Add(d);
}
{
    var d = B("pair_request_basic", "PAIR_REQUEST", "pair_request");
    FillProtected(d, pairRequestPacket, provisioningKey, pairingNonce, pairingPlain);
    d["server_nonce"] = Hex(serverNonce);
    d["pin"] = pin;
    d["direction"] = "0";
    d["d_pin"] = pin;
    d["d_phone_nonce"] = Hex(phoneNonce);
    cases.Add(d);
}
{
    var d = B("pair_response_basic", "PAIR_RESPONSE", "pair_response");
    byte[] p = PacketCodec.EncodePairResponse(serverNonce, provisioningKey, 0, sessionId);
    FillProtected(d, p, provisioningKey, pairResponseNonce, PairRespBytes(sessionId));
    d["server_nonce"] = Hex(serverNonce);
    d["direction"] = "1";
    d["d_status"] = "0";
    d["d_session_id"] = Hex(BitConverter.GetBytes(sessionId));
    cases.Add(d);
}
{
    var d = B("input_basic", "INPUT", "input");
    FillProtected(d, inputPacket, sessionKey, sessionNonce, GamepadBytes(state));
    d["session_id"] = Hex(BitConverter.GetBytes(sessionId));
    d["sequence"] = "1";
    d["direction"] = "0";
    d["d_buttons"] = "1";
    d["d_dpad"] = "3";
    d["d_lx"] = "1000";
    d["d_ly"] = "-1000";
    d["d_rx"] = "-500";
    d["d_ry"] = "2000";
    d["d_lt"] = "128";
    d["d_rt"] = "0";
    d["d_timestamp"] = "123456789";
    cases.Add(d);
}
{
    var d = B("input_extremes", "INPUT", "input");
    uint seq2 = 2;
    byte[] p = PacketCodec.EncodeInput(sessionKey, sessionId, seq2, extremes);
    byte[] n = KeyDerivation.SessionNonce(sessionKey, sessionId, seq2, phoneToPc);
    FillProtected(d, p, sessionKey, n, GamepadBytes(extremes));
    d["session_id"] = Hex(BitConverter.GetBytes(sessionId));
    d["sequence"] = "2";
    d["direction"] = "0";
    d["d_buttons"] = "2047";
    d["d_dpad"] = "8";
    d["d_lx"] = "-32768";
    d["d_ly"] = "32767";
    d["d_rx"] = "32767";
    d["d_ry"] = "-32768";
    d["d_lt"] = "255";
    d["d_rt"] = "255";
    d["d_timestamp"] = "4294967295";
    cases.Add(d);
}
{
    var d = B("rumble_basic", "RUMBLE", "rumble");
    byte[] p = PacketCodec.EncodeRumble(sessionKey, sessionId, sequence, rumble);
    byte[] n = KeyDerivation.SessionNonce(sessionKey, sessionId, sequence, pcToPhone);
    FillProtected(d, p, sessionKey, n, RumbleBytes(rumble));
    d["session_id"] = Hex(BitConverter.GetBytes(sessionId));
    d["sequence"] = "1";
    d["direction"] = "1";
    d["d_left"] = "200";
    d["d_right"] = "100";
    d["d_duration"] = "65535";
    d["d_mode"] = "1";
    cases.Add(d);
}
{
    var d = B("heartbeat_ping", "PING", "ping");
    byte[] p = PacketCodec.EncodeHeartbeat(sessionKey, sessionId, 3, MessageType.Ping, phoneToPc);
    byte[] n = KeyDerivation.SessionNonce(sessionKey, sessionId, 3, phoneToPc);
    FillProtected(d, p, sessionKey, n, []);
    d["session_id"] = Hex(BitConverter.GetBytes(sessionId));
    d["sequence"] = "3";
    d["direction"] = "0";
    cases.Add(d);
}
{
    var d = B("status_basic", "STATUS", "status");
    byte[] p = PacketCodec.EncodeStatus(sessionKey, sessionId, 7, status);
    byte[] n = KeyDerivation.SessionNonce(sessionKey, sessionId, 7, pcToPhone);
    FillProtected(d, p, sessionKey, n, StatusBytes(status));
    d["session_id"] = Hex(BitConverter.GetBytes(sessionId));
    d["sequence"] = "7";
    d["direction"] = "1";
    d["d_received"] = "1000";
    d["d_dropped"] = "3";
    d["d_rtt"] = "12";
    d["d_flags"] = "3";
    cases.Add(d);
}
{
    var d = B("error_basic", "ERROR", "error");
    byte[] p = PacketCodec.EncodeError(ErrorCode.UnknownSession, "unknown session");
    d["packet"] = Hex(p);
    d["header"] = Hex(p[..16]);
    d["plaintext"] = Hex(p[16..]);
    d["d_code"] = "4";
    d["d_message"] = "unknown session";
    cases.Add(d);
}
{
    var d = B("replay_accept", "REPLAY", "replay_window");
    d["prior_sequence"] = "5";
    d["sequence"] = "6";
    cases.Add(d);
}

// ---- negative cases ----

{
    var d = B("bad_tag", "INPUT", "input");
    byte[] p = (byte[])inputPacket.Clone();
    p[^1] ^= 0x01;
    FillProtected(d, p, sessionKey, sessionNonce, GamepadBytes(state));
    d["session_id"] = Hex(BitConverter.GetBytes(sessionId));
    d["sequence"] = "1";
    d["direction"] = "0";
    d["expected_error"] = "2"; // AuthenticationFailed
    cases.Add(d);
}
{
    var d = B("bad_key", "INPUT", "input");
    byte[] n = KeyDerivation.SessionNonce(wrongSessionKey, sessionId, sequence, phoneToPc);
    FillProtected(d, inputPacket, wrongSessionKey, n, GamepadBytes(state));
    d["session_id"] = Hex(BitConverter.GetBytes(sessionId));
    d["sequence"] = "1";
    d["direction"] = "0";
    d["expected_error"] = "2"; // AuthenticationFailed
    cases.Add(d);
}
{
    var d = B("wrong_pin", "PAIR_REQUEST", "pair_request");
    d["packet"] = Hex(pairRequestPacket);
    d["server_nonce"] = Hex(serverNonce);
    d["key"] = Hex(wrongPinKey);
    d["nonce"] = Hex(KeyDerivation.PairingNonce(wrongPinKey, serverNonce, phoneToPc));
    d["direction"] = "0";
    d["expected_error"] = "2"; // AuthenticationFailed
    cases.Add(d);
}
{
    var d = B("sequence_zero", "INPUT", "input");
    Header h = new(1, MessageType.Input, ProtocolConstants.FlagProtected, sessionId, 0);
    byte[] n = KeyDerivation.SessionNonce(sessionKey, sessionId, 0, phoneToPc);
    byte[] p = PacketCodec.Seal(h, GamepadBytes(state), sessionKey, n);
    FillProtected(d, p, sessionKey, n, GamepadBytes(state));
    d["session_id"] = Hex(BitConverter.GetBytes(sessionId));
    d["sequence"] = "0";
    d["direction"] = "0";
    d["expected_error"] = "8"; // ReplayViolation
    cases.Add(d);
}
{
    var d = B("replay_duplicate", "REPLAY", "replay_window");
    d["prior_sequence"] = "5";
    d["sequence"] = "5";
    d["expected_error"] = "8"; // ReplayViolation
    cases.Add(d);
}
{
    var d = B("replay_old", "REPLAY", "replay_window");
    d["prior_sequence"] = "100";
    d["sequence"] = "50";
    d["expected_error"] = "8"; // ReplayViolation
    cases.Add(d);
}
{
    var d = B("bad_magic", "INPUT", "input");
    byte[] p = (byte[])inputPacket.Clone();
    p[0] = 0x00;
    d["packet"] = Hex(p);
    d["key"] = Hex(sessionKey);
    d["expected_error"] = "1"; // Malformed
    cases.Add(d);
}
{
    var d = B("bad_version", "INPUT", "input");
    byte[] p = (byte[])inputPacket.Clone();
    p[4] = 0x02;
    d["packet"] = Hex(p);
    d["key"] = Hex(sessionKey);
    d["expected_error"] = "7"; // UnsupportedVersion
    cases.Add(d);
}
{
    var d = B("truncated", "INPUT", "input");
    d["packet"] = Hex(inputPacket[..10]);
    d["key"] = Hex(sessionKey);
    d["expected_error"] = "1"; // Malformed
    cases.Add(d);
}
{
    var d = B("bad_dpad", "INPUT", "input");
    var badState = state with { Dpad = 9 };
    byte[] p = PacketCodec.EncodeInput(sessionKey, sessionId, 4, badState);
    byte[] n = KeyDerivation.SessionNonce(sessionKey, sessionId, 4, phoneToPc);
    FillProtected(d, p, sessionKey, n, GamepadBytes(badState));
    d["session_id"] = Hex(BitConverter.GetBytes(sessionId));
    d["sequence"] = "4";
    d["direction"] = "0";
    d["expected_error"] = "1"; // Malformed
    cases.Add(d);
}

// ---- key derivation / nonce vectors ----

{
    var d = B("hkdf_provisioning", "KDF", "kdf_provisioning");
    d["server_nonce"] = Hex(serverNonce);
    d["pin"] = pin;
    d["expected"] = Hex(provisioningKey);
    cases.Add(d);
}
{
    var d = B("hkdf_session", "KDF", "kdf_session");
    d["server_nonce"] = Hex(serverNonce);
    d["phone_nonce"] = Hex(phoneNonce);
    d["provisioning_key"] = Hex(provisioningKey);
    d["expected"] = Hex(sessionKey);
    cases.Add(d);
}
{
    var d = B("hkdf_nonce_prefix", "KDF", "kdf_nonce_prefix");
    d["key"] = Hex(sessionKey);
    d["expected"] = Hex(KeyDerivation.NoncePrefix(sessionKey));
    cases.Add(d);
}
{
    var d = B("nonce_pairing", "NONCE", "nonce_pairing");
    d["key"] = Hex(provisioningKey);
    d["server_nonce"] = Hex(serverNonce);
    d["direction"] = "0";
    d["expected"] = Hex(pairingNonce);
    cases.Add(d);
}
{
    var d = B("nonce_session", "NONCE", "nonce_session");
    d["key"] = Hex(sessionKey);
    d["session_id"] = Hex(BitConverter.GetBytes(sessionId));
    d["sequence"] = "1";
    d["direction"] = "0";
    d["expected"] = Hex(sessionNonce);
    cases.Add(d);
}
{
    var d = B("next_sequence_wrap", "SEQUENCE", "next_sequence");
    d["sequence"] = "4294967295";
    d["expected"] = "1";
    cases.Add(d);
}

var root = new Dictionary<string, object>
{
    ["format"] = "phonepad-vectors-1",
    ["protocol_version"] = "1",
    ["generated_by"] = "Companion.VectorGenerator",
    ["expected_error_format"] = "decimal protocol error code (see docs/02-protocol.md section 9)",
    ["case_count"] = cases.Count.ToString(),
    ["cases"] = cases
};

string json = JsonSerializer.Serialize(root, new JsonSerializerOptions { WriteIndented = true });
Directory.CreateDirectory(Path.GetDirectoryName(outputPath)!);
File.WriteAllText(outputPath, json);
Console.WriteLine($"Wrote {cases.Count} golden vectors to {outputPath}");
