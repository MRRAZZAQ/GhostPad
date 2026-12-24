package phonepad.protocol

object ProtocolConstants {
    const val VERSION: Byte = 1
    const val HEADER_LENGTH = 16
    const val TAG_LENGTH = 16
    const val NONCE_LENGTH = 12
    const val KEY_LENGTH = 32
    const val MAX_DATAGRAM = 256
    const val PORT = 27381

    const val FLAG_PROTECTED: Byte = 1
    const val DIRECTION_PHONE_TO_PC: Byte = 0
    const val DIRECTION_PC_TO_PHONE: Byte = 1

    val MAGIC = byteArrayOf(0x50, 0x50, 0x44, 0x31) // "PPD1"
    val PAIR_INFO = "PhonePad-v1-pair".toByteArray(Charsets.US_ASCII)
    val SESSION_INFO = "PhonePad-v1-session".toByteArray(Charsets.US_ASCII)
    val NONCE_INFO = "PhonePad-v1-nonce".toByteArray(Charsets.US_ASCII)
    val ZERO_SALT = ByteArray(32)
}

enum class MessageType(val value: Int) {
    DISCOVER(1),
    OFFER(2),
    PAIR_REQUEST(3),
    PAIR_RESPONSE(4),
    INPUT(5),
    RUMBLE(6),
    PING(7),
    PONG(8),
    ERROR(9),
    STATUS(10);

    companion object {
        fun from(value: Int): MessageType = entries.firstOrNull { it.value == value }
            ?: throw ProtocolException(ErrorCode.MALFORMED, "Unknown message type $value")
    }
}

enum class ErrorCode(val value: Int) {
    MALFORMED(1),
    AUTHENTICATION_FAILED(2),
    WRONG_PIN(3),
    UNKNOWN_SESSION(4),
    BACKEND_UNAVAILABLE(5),
    PAYLOAD_TOO_LARGE(6),
    UNSUPPORTED_VERSION(7),
    REPLAY_VIOLATION(8)
}

class ProtocolException(
    val code: ErrorCode,
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)
