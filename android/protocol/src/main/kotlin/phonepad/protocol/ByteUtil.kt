package phonepad.protocol

import java.nio.charset.StandardCharsets

/** Little-endian scalar helpers and hex/text utilities shared by the codec. */
internal object ByteUtil {
    fun u16le(value: Int): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte()
    )

    fun i16le(value: Int): ByteArray = u16le(value and 0xFFFF)

    fun u32le(value: Long): ByteArray = byteArrayOf(
        (value and 0xFFL).toByte(),
        ((value shr 8) and 0xFFL).toByte(),
        ((value shr 16) and 0xFFL).toByte(),
        ((value shr 24) and 0xFFL).toByte()
    )

    fun readU16le(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    fun readI16le(bytes: ByteArray, offset: Int): Int {
        val raw = readU16le(bytes, offset)
        return if (raw >= 0x8000) raw - 0x10000 else raw
    }

    fun readU32le(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFFL) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFFL) shl 24)

    fun writeText(destination: ByteArray, offset: Int, maxLength: Int, value: String) {
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        if (bytes.size > maxLength) {
            throw ProtocolException(ErrorCode.MALFORMED, "Text exceeds $maxLength bytes")
        }
        bytes.copyInto(destination, offset)
        // Remaining bytes stay zero (NUL padding).
    }

    fun readText(source: ByteArray, offset: Int, maxLength: Int): String {
        var length = 0
        while (length < maxLength && source[offset + length] != 0.toByte()) length++
        return String(source, offset, length, StandardCharsets.UTF_8)
    }

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    fun unhex(value: String): ByteArray {
        require(value.length % 2 == 0) { "Hex string must have even length" }
        return ByteArray(value.length / 2) { i ->
            ((Character.digit(value[i * 2], 16) shl 4) or Character.digit(value[i * 2 + 1], 16)).toByte()
        }
    }
}
