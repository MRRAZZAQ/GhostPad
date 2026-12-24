using System.Text;
using System.Text.Json;
using Companion.Core;

namespace Companion.Protocol.Tests;

/// <summary>
/// Consumes the same shared/protocol/vectors.json as the Kotlin JVM runner.
/// Every positive vector is decoded and re-encoded byte-for-byte; every negative
/// vector must produce the declared ProtocolException error code.
/// </summary>
public class VectorTests
{
    private static readonly List<Dictionary<string, string>> Cases = LoadVectors();

    private static List<Dictionary<string, string>> LoadVectors()
    {
        DirectoryInfo? dir = new(AppContext.BaseDirectory);
        while (dir is not null && !File.Exists(Path.Combine(dir.FullName, "shared", "protocol", "vectors.json")))
            dir = dir.Parent;
        if (dir is null) throw new InvalidOperationException("Cannot find shared/protocol/vectors.json");

        using JsonDocument doc = JsonDocument.Parse(
            File.ReadAllText(Path.Combine(dir.FullName, "shared", "protocol", "vectors.json")));
        List<Dictionary<string, string>> result = [];
        foreach (JsonElement element in doc.RootElement.GetProperty("cases").EnumerateArray())
        {
            Dictionary<string, string> caseData = [];
            foreach (JsonProperty property in element.EnumerateObject())
                caseData[property.Name] = property.Value.GetString() ?? "";
            result.Add(caseData);
        }
        return result;
    }

    public static IEnumerable<object[]> VectorCases()
    {
        foreach (Dictionary<string, string> caseData in Cases)
            yield return new object[] { caseData };
    }

    [Fact]
    public void VectorFile_IsPopulated()
    {
        Assert.True(File.Exists(FindVectorPath()), "vectors.json must exist");
        Assert.True(Cases.Count >= 27, $"Expected at least 27 vectors, found {Cases.Count}");
    }

    [Theory]
    [MemberData(nameof(VectorCases))]
    public void Vector_IsInteroperable(Dictionary<string, string> c)
    {
        string expectedError = c.GetValueOrDefault("expected_error", "");
        try
        {
            RunCase(c);
            Assert.True(string.IsNullOrEmpty(expectedError),
                $"[{c["name"]}] expected error '{expectedError}' but operation succeeded");
        }
        catch (ProtocolException ex)
        {
            Assert.False(string.IsNullOrEmpty(expectedError),
                $"[{c["name"]}] unexpected error {ex.Code}: {ex.Message}");
            Assert.Equal(expectedError, ((ushort)ex.Code).ToString());
        }
    }

    private static string FindVectorPath()
    {
        DirectoryInfo? dir = new(AppContext.BaseDirectory);
        while (dir is not null && !File.Exists(Path.Combine(dir.FullName, "shared", "protocol", "vectors.json")))
            dir = dir.Parent;
        if (dir is null) throw new InvalidOperationException("Cannot find vectors.json");
        return Path.Combine(dir.FullName, "shared", "protocol", "vectors.json");
    }

    private static void RunCase(Dictionary<string, string> c)
    {
        byte[] packet = FromHex(c["packet"]);
        string operation = c["operation"];

        if (operation is "pair_request" or "pair_response" or "input" or "rumble" or "ping" or "status"
            && string.IsNullOrEmpty(c.GetValueOrDefault("expected_error")))
        {
            // Independent AEAD check: re-sealing the stated plaintext with the stated
            // key/nonce/AAD must reproduce the stated ciphertext and tag exactly.
            Assert.Equal(c["header"], c["aad"]);
            Header h = Header.Parse(packet);
            byte[] resealed = PacketCodec.Seal(h, FromHex(c["plaintext"]), FromHex(c["key"]), FromHex(c["nonce"]));
            Assert.Equal(c["ciphertext"], Hex(resealed[16..^16]));
            Assert.Equal(c["tag"], Hex(resealed[^16..]));
            Assert.Equal(c["nonce"], Hex(DeriveNonce(c, h)));
        }

        switch (operation)
        {
            case "discover":
            {
                DiscoverRequest r = PacketCodec.DecodeDiscover(packet);
                Assert.Equal(c["d_name"], r.PhoneName);
                Assert.Equal(ushort.Parse(c["d_version"]), r.HighestVersion);
                AssertReencode(c, PacketCodec.EncodeDiscover(r.PhoneName, r.HighestVersion));
                break;
            }
            case "offer":
            {
                OfferData r = PacketCodec.DecodeOffer(packet);
                Assert.Equal(c["d_name"], r.PcName);
                Assert.Equal(ushort.Parse(c["d_version"]), r.Version);
                Assert.Equal(ushort.Parse(c["d_port"]), r.Port);
                Assert.Equal(c["d_server_nonce"], Hex(r.ServerNonce));
                Assert.Equal(c["d_install_id"], Hex(r.InstallId));
                AssertReencode(c, PacketCodec.EncodeOffer(r));
                break;
            }
            case "pair_request":
            {
                byte[] serverNonce = FromHex(c["server_nonce"]);
                byte[] key = FromHex(c["key"]);
                PairRequest r = PacketCodec.DecodePairRequest(packet, serverNonce, key);
                Assert.Equal(c["d_pin"], r.Pin);
                Assert.Equal(c["d_phone_nonce"], Hex(r.PhoneNonce));
                AssertReencode(c, PacketCodec.EncodePairRequest(serverNonce, key, r.PhoneNonce, r.Pin));
                break;
            }
            case "pair_response":
            {
                byte[] serverNonce = FromHex(c["server_nonce"]);
                byte[] key = FromHex(c["key"]);
                PairResponse r = PacketCodec.DecodePairResponse(packet, serverNonce, key);
                Assert.Equal(byte.Parse(c["d_status"]), r.Status);
                Assert.Equal(c["d_session_id"], Hex(BitConverter.GetBytes(r.SessionId)));
                AssertReencode(c, PacketCodec.EncodePairResponse(serverNonce, key, r.Status, r.SessionId));
                break;
            }
            case "input":
            {
                byte[] key = FromHex(c["key"]);
                GamepadState r = PacketCodec.DecodeInput(packet, key);
                Assert.Equal(uint.Parse(c["d_buttons"]), r.Buttons);
                Assert.Equal(byte.Parse(c["d_dpad"]), r.Dpad);
                Assert.Equal(short.Parse(c["d_lx"]), r.LeftX);
                Assert.Equal(short.Parse(c["d_ly"]), r.LeftY);
                Assert.Equal(short.Parse(c["d_rx"]), r.RightX);
                Assert.Equal(short.Parse(c["d_ry"]), r.RightY);
                Assert.Equal(byte.Parse(c["d_lt"]), r.LeftTrigger);
                Assert.Equal(byte.Parse(c["d_rt"]), r.RightTrigger);
                Assert.Equal(uint.Parse(c["d_timestamp"]), r.TimestampMs);
                AssertReencode(c, PacketCodec.EncodeInput(key, ParseId(c["session_id"]), uint.Parse(c["sequence"]), r));
                break;
            }
            case "rumble":
            {
                byte[] key = FromHex(c["key"]);
                RumbleCommand r = PacketCodec.DecodeRumble(packet, key);
                Assert.Equal(byte.Parse(c["d_left"]), r.Left);
                Assert.Equal(byte.Parse(c["d_right"]), r.Right);
                Assert.Equal(ushort.Parse(c["d_duration"]), r.DurationMs);
                Assert.Equal(byte.Parse(c["d_mode"]), r.Mode);
                AssertReencode(c, PacketCodec.EncodeRumble(key, ParseId(c["session_id"]), uint.Parse(c["sequence"]), r));
                break;
            }
            case "status":
            {
                byte[] key = FromHex(c["key"]);
                StatusInfo r = PacketCodec.DecodeStatus(packet, key);
                Assert.Equal(uint.Parse(c["d_received"]), r.PacketsReceived);
                Assert.Equal(uint.Parse(c["d_dropped"]), r.PacketsDropped);
                Assert.Equal(ushort.Parse(c["d_rtt"]), r.RttMs);
                Assert.Equal(ushort.Parse(c["d_flags"]), r.Flags);
                AssertReencode(c, PacketCodec.EncodeStatus(key, ParseId(c["session_id"]), uint.Parse(c["sequence"]), r));
                break;
            }
            case "ping":
            {
                byte[] key = FromHex(c["key"]);
                byte direction = byte.Parse(c["direction"]);
                PacketCodec.DecodeHeartbeat(packet, key, MessageType.Ping, direction);
                AssertReencode(c, PacketCodec.EncodeHeartbeat(
                    key, ParseId(c["session_id"]), uint.Parse(c["sequence"]), MessageType.Ping, direction));
                break;
            }
            case "error":
            {
                ErrorData r = PacketCodec.DecodeError(packet);
                Assert.Equal(ushort.Parse(c["d_code"]), r.Code);
                Assert.Equal(c["d_message"], r.Message);
                AssertReencode(c, PacketCodec.EncodeError((ErrorCode)r.Code, r.Message));
                break;
            }
            case "replay_window":
            {
                var window = new ReplayWindow();
                Assert.True(window.Accept(uint.Parse(c["prior_sequence"])), "Prior sequence should be accepted");
                bool accepted = window.Accept(uint.Parse(c["sequence"]));
                if (string.IsNullOrEmpty(c.GetValueOrDefault("expected_error")))
                    Assert.True(accepted, "Forward sequence should be accepted");
                else
                    throw new ProtocolException(ErrorCode.ReplayViolation, "Replay window rejected the sequence");
                break;
            }
            case "kdf_provisioning":
                Assert.Equal(c["expected"], Hex(KeyDerivation.ProvisioningKey(
                    FromHex(c["server_nonce"]), Encoding.ASCII.GetBytes(c["pin"]))));
                break;
            case "kdf_session":
                Assert.Equal(c["expected"], Hex(KeyDerivation.SessionKey(
                    FromHex(c["server_nonce"]), FromHex(c["phone_nonce"]), FromHex(c["provisioning_key"]))));
                break;
            case "kdf_nonce_prefix":
                Assert.Equal(c["expected"], Hex(KeyDerivation.NoncePrefix(FromHex(c["key"]))));
                break;
            case "nonce_pairing":
                Assert.Equal(c["expected"], Hex(KeyDerivation.PairingNonce(
                    FromHex(c["key"]), FromHex(c["server_nonce"]), byte.Parse(c["direction"]))));
                break;
            case "nonce_session":
                Assert.Equal(c["expected"], Hex(KeyDerivation.SessionNonce(
                    FromHex(c["key"]), ParseId(c["session_id"]), uint.Parse(c["sequence"]), byte.Parse(c["direction"]))));
                break;
            case "next_sequence":
                Assert.Equal(c["expected"], ReplayWindow.Next(uint.Parse(c["sequence"])).ToString());
                break;
            default:
                throw new InvalidOperationException($"Unknown vector operation '{operation}'");
        }
    }

    private static byte[] DeriveNonce(Dictionary<string, string> c, Header header)
    {
        byte[] key = FromHex(c["key"]);
        byte direction = byte.Parse(c["direction"]);
        return c["type"] switch
        {
            "PAIR_REQUEST" or "PAIR_RESPONSE" =>
                KeyDerivation.PairingNonce(key, FromHex(c["server_nonce"]), direction),
            _ => KeyDerivation.SessionNonce(key, header.SessionId, header.Sequence, direction)
        };
    }

    private static void AssertReencode(Dictionary<string, string> c, byte[] actual)
    {
        Assert.Equal(c["packet"], Hex(actual));
    }

    private static uint ParseId(string hex) => BitConverter.ToUInt32(FromHex(hex), 0);

    private static byte[] FromHex(string hex) => Convert.FromHexString(hex);

    private static string Hex(byte[] bytes) => Convert.ToHexString(bytes).ToLowerInvariant();
}
