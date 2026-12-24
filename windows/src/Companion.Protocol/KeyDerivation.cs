using System.Security.Cryptography;

namespace Companion.Protocol;

/// <summary>HKDF-SHA256 and AES-GCM nonce derivation. No socket or driver dependencies.</summary>
public static class KeyDerivation
{
    public static byte[] Hkdf(byte[] salt, byte[] ikm, byte[] info, int length)
    {
        if (length is < 1 or > 32) throw new ArgumentOutOfRangeException(nameof(length));
        byte[] prk = HMACSHA256.HashData(salt, ikm);
        byte[] input = new byte[info.Length + 1];
        info.CopyTo(input, 0);
        input[^1] = 0x01;
        byte[] okm = HMACSHA256.HashData(prk, input);
        return okm[..length];
    }

    public static byte[] ProvisioningKey(byte[] serverNonce, byte[] pinAscii) =>
        Hkdf(serverNonce, pinAscii, ProtocolConstants.PairInfo, ProtocolConstants.KeyLength);

    public static byte[] SessionKey(byte[] serverNonce, byte[] phoneNonce, byte[] provisioningKey)
    {
        byte[] salt = new byte[16];
        serverNonce.CopyTo(salt, 0);
        phoneNonce.CopyTo(salt, 8);
        return Hkdf(salt, provisioningKey, ProtocolConstants.SessionInfo, ProtocolConstants.KeyLength);
    }

    public static byte[] NoncePrefix(byte[] key) =>
        Hkdf(ProtocolConstants.ZeroSalt, key, ProtocolConstants.NonceInfo, 3);

    public static byte[] PairingNonce(byte[] provisioningKey, byte[] serverNonce, byte direction)
    {
        byte[] nonce = new byte[ProtocolConstants.NonceLength];
        NoncePrefix(provisioningKey).CopyTo(nonce, 0);
        serverNonce.CopyTo(nonce, 3);
        nonce[11] = direction;
        return nonce;
    }

    public static byte[] SessionNonce(byte[] sessionKey, uint sessionId, uint sequence, byte direction)
    {
        byte[] nonce = new byte[ProtocolConstants.NonceLength];
        NoncePrefix(sessionKey).CopyTo(nonce, 0);
        BitConverter.GetBytes(sessionId).CopyTo(nonce, 3);
        BitConverter.GetBytes(sequence).CopyTo(nonce, 7);
        nonce[11] = direction;
        return nonce;
    }
}
