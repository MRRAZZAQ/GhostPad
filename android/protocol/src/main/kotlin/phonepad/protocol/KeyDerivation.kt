package phonepad.protocol

import java.nio.charset.StandardCharsets
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** HKDF-SHA256 and AES-GCM nonce derivation, identical to the C# implementation. */
object KeyDerivation {
    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    fun hkdf(salt: ByteArray, ikm: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..32) { "HKDF length must be 1..32" }
        val prk = hmacSha256(salt, ikm)
        val okm = hmacSha256(prk, info + byteArrayOf(0x01))
        return okm.copyOfRange(0, length)
    }

    fun provisioningKey(serverNonce: ByteArray, pinAscii: ByteArray): ByteArray =
        hkdf(serverNonce, pinAscii, ProtocolConstants.PAIR_INFO, ProtocolConstants.KEY_LENGTH)

    fun sessionKey(serverNonce: ByteArray, phoneNonce: ByteArray, provisioningKey: ByteArray): ByteArray =
        hkdf(serverNonce + phoneNonce, provisioningKey, ProtocolConstants.SESSION_INFO, ProtocolConstants.KEY_LENGTH)

    fun noncePrefix(key: ByteArray): ByteArray =
        hkdf(ProtocolConstants.ZERO_SALT, key, ProtocolConstants.NONCE_INFO, 3)

    fun pairingNonce(provisioningKey: ByteArray, serverNonce: ByteArray, direction: Byte): ByteArray {
        require(serverNonce.size == 8) { "serverNonce must be 8 bytes" }
        return noncePrefix(provisioningKey) + serverNonce + byteArrayOf(direction)
    }

    fun sessionNonce(sessionKey: ByteArray, sessionId: Long, sequence: Long, direction: Byte): ByteArray {
        require(sequence != 0L) { "Sequence zero is reserved" }
        return noncePrefix(sessionKey) + ByteUtil.u32le(sessionId) + ByteUtil.u32le(sequence) + byteArrayOf(direction)
    }

    fun pinAscii(pin: String): ByteArray = pin.toByteArray(StandardCharsets.US_ASCII)
}
