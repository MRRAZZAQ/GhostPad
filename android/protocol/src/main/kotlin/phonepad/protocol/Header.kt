package phonepad.protocol

/** Fixed 16-byte header on every protocol v1 datagram. */
data class Header(
    val version: Int,
    val type: MessageType,
    val flags: Int,
    val sessionId: Long,
    val sequence: Long
) {
    val isProtected: Boolean get() = (flags and ProtocolConstants.FLAG_PROTECTED.toInt()) != 0

    fun toBytes(): ByteArray {
        val bytes = ByteArray(ProtocolConstants.HEADER_LENGTH)
        ProtocolConstants.MAGIC.copyInto(bytes, 0)
        bytes[4] = version.toByte()
        bytes[5] = type.value.toByte()
        bytes[6] = flags.toByte()
        bytes[7] = 0
        ByteUtil.u32le(sessionId).copyInto(bytes, 8)
        ByteUtil.u32le(sequence).copyInto(bytes, 12)
        return bytes
    }

    companion object {
        fun parse(bytes: ByteArray): Header {
            if (bytes.size < ProtocolConstants.HEADER_LENGTH) {
                throw ProtocolException(ErrorCode.MALFORMED, "Header needs 16 bytes, got ${bytes.size}")
            }
            for (i in ProtocolConstants.MAGIC.indices) {
                if (bytes[i] != ProtocolConstants.MAGIC[i]) {
                    throw ProtocolException(ErrorCode.MALFORMED, "Bad magic; expected 'PPD1'")
                }
            }
            val version = bytes[4].toInt() and 0xFF
            if (version != ProtocolConstants.VERSION.toInt()) {
                throw ProtocolException(ErrorCode.UNSUPPORTED_VERSION, "Unsupported version $version")
            }
            val flags = bytes[6].toInt() and 0xFF
            if ((flags and ProtocolConstants.FLAG_PROTECTED.toInt().inv()) != 0) {
                throw ProtocolException(ErrorCode.MALFORMED, "Unknown flag bits $flags")
            }
            if (bytes[7] != 0.toByte()) {
                throw ProtocolException(ErrorCode.MALFORMED, "Header reserved byte is not zero")
            }

            return Header(
                version = version,
                type = MessageType.from(bytes[5].toInt() and 0xFF),
                flags = flags,
                sessionId = ByteUtil.readU32le(bytes, 8),
                sequence = ByteUtil.readU32le(bytes, 12)
            )
        }
    }
}
