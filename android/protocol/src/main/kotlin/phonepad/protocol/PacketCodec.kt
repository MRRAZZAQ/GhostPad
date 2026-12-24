package phonepad.protocol

import java.nio.charset.StandardCharsets
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure protocol v1 codec: byte arrays in, byte arrays out. No socket, driver or UI.
 * Mirrors the C# Companion.Protocol.PacketCodec exactly.
 */
object PacketCodec {
    private val C = ProtocolConstants

    fun combine(header: Header, payload: ByteArray): ByteArray {
        val result = header.toBytes() + payload
        ensureSize(result.size)
        return result
    }

    fun seal(header: Header, plaintext: ByteArray, key: ByteArray, nonce: ByteArray): ByteArray {
        require(nonce.size == C.NONCE_LENGTH) { "Nonce has wrong length" }
        require(key.size == C.KEY_LENGTH) { "Key has wrong length" }

        val aad = header.toBytes()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad)
        val encrypted = cipher.doFinal(plaintext) // ciphertext || 16-byte tag
        val result = aad + encrypted
        ensureSize(result.size)
        return result
    }

    fun open(datagram: ByteArray, key: ByteArray, nonce: ByteArray): ByteArray {
        if (datagram.size < C.HEADER_LENGTH + C.TAG_LENGTH) {
            throw ProtocolException(ErrorCode.MALFORMED, "Protected datagram too short")
        }
        val header = Header.parse(datagram)
        if (!header.isProtected) {
            throw ProtocolException(ErrorCode.MALFORMED, "Datagram is not AES-GCM protected")
        }
        require(nonce.size == C.NONCE_LENGTH) { "Nonce has wrong length" }
        require(key.size == C.KEY_LENGTH) { "Key has wrong length" }

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(datagram.copyOfRange(0, C.HEADER_LENGTH))
        return try {
            cipher.doFinal(datagram.copyOfRange(C.HEADER_LENGTH, datagram.size))
        } catch (ex: AEADBadTagException) {
            throw ProtocolException(ErrorCode.AUTHENTICATION_FAILED, "AES-GCM authentication failed", ex)
        }
    }

    private fun ensureSize(length: Int) {
        if (length > C.MAX_DATAGRAM) {
            throw ProtocolException(ErrorCode.PAYLOAD_TOO_LARGE, "Datagram length $length exceeds ${C.MAX_DATAGRAM}")
        }
    }

    private fun parseHeader(datagram: ByteArray, expected: MessageType): Header {
        val header = Header.parse(datagram)
        if (header.type != expected) {
            throw ProtocolException(ErrorCode.MALFORMED, "Expected $expected, got ${header.type}")
        }
        return header
    }

    private fun payload(datagram: ByteArray): ByteArray =
        datagram.copyOfRange(C.HEADER_LENGTH, datagram.size)

    private fun sessionNonceFor(header: Header, key: ByteArray, direction: Byte): ByteArray {
        if (header.sequence == 0L) {
            throw ProtocolException(ErrorCode.REPLAY_VIOLATION, "Session sequence zero is reserved")
        }
        return KeyDerivation.sessionNonce(key, header.sessionId, header.sequence, direction)
    }

    // ---------- DISCOVER ----------

    fun encodeDiscover(phoneName: String, highestVersion: Int): ByteArray {
        val header = Header(C.VERSION.toInt(), MessageType.DISCOVER, 0, 0L, 0L)
        return combine(header, serializeDiscover(phoneName, highestVersion))
    }

    fun decodeDiscover(datagram: ByteArray): DiscoverRequest {
        parseHeader(datagram, MessageType.DISCOVER)
        val p = payload(datagram)
        if (p.size != 36) throw ProtocolException(ErrorCode.MALFORMED, "DISCOVER payload must be 36 bytes")
        return DiscoverRequest(ByteUtil.readText(p, 0, 32), ByteUtil.readU16le(p, 32))
    }

    // ---------- OFFER ----------

    fun encodeOffer(offer: OfferData): ByteArray {
        val header = Header(C.VERSION.toInt(), MessageType.OFFER, 0, 0L, 0L)
        return combine(header, serializeOffer(offer))
    }

    fun decodeOffer(datagram: ByteArray): OfferData {
        parseHeader(datagram, MessageType.OFFER)
        val p = payload(datagram)
        if (p.size != 68) throw ProtocolException(ErrorCode.MALFORMED, "OFFER payload must be 68 bytes")
        return OfferData(
            pcName = ByteUtil.readText(p, 0, 32),
            version = ByteUtil.readU16le(p, 32),
            port = ByteUtil.readU16le(p, 34),
            serverNonce = p.copyOfRange(36, 44),
            installId = p.copyOfRange(44, 60)
        )
    }

    // ---------- PAIR_REQUEST ----------

    fun encodePairRequest(serverNonce: ByteArray, provisioningKey: ByteArray, phoneNonce: ByteArray, pin: String): ByteArray {
        val header = Header(C.VERSION.toInt(), MessageType.PAIR_REQUEST, C.FLAG_PROTECTED.toInt(), 0L, 0L)
        val nonce = KeyDerivation.pairingNonce(provisioningKey, serverNonce, C.DIRECTION_PHONE_TO_PC)
        return seal(header, serializePairRequest(phoneNonce, pin), provisioningKey, nonce)
    }

    fun decodePairRequest(datagram: ByteArray, serverNonce: ByteArray, provisioningKey: ByteArray): PairRequest {
        parseHeader(datagram, MessageType.PAIR_REQUEST)
        val nonce = KeyDerivation.pairingNonce(provisioningKey, serverNonce, C.DIRECTION_PHONE_TO_PC)
        val p = open(datagram, provisioningKey, nonce)
        if (p.size != 22) throw ProtocolException(ErrorCode.MALFORMED, "PAIR_REQ payload must be 22 bytes")
        return PairRequest(
            phoneNonce = p.copyOfRange(0, 8),
            pin = String(p, 8, 6, StandardCharsets.US_ASCII)
        )
    }

    // ---------- PAIR_RESPONSE ----------

    fun encodePairResponse(serverNonce: ByteArray, provisioningKey: ByteArray, status: Int, sessionId: Long): ByteArray {
        val header = Header(C.VERSION.toInt(), MessageType.PAIR_RESPONSE, C.FLAG_PROTECTED.toInt(), 0L, 0L)
        val nonce = KeyDerivation.pairingNonce(provisioningKey, serverNonce, C.DIRECTION_PC_TO_PHONE)
        return seal(header, serializePairResponse(status, sessionId), provisioningKey, nonce)
    }

    fun decodePairResponse(datagram: ByteArray, serverNonce: ByteArray, provisioningKey: ByteArray): PairResponse {
        parseHeader(datagram, MessageType.PAIR_RESPONSE)
        val nonce = KeyDerivation.pairingNonce(provisioningKey, serverNonce, C.DIRECTION_PC_TO_PHONE)
        val p = open(datagram, provisioningKey, nonce)
        if (p.size != 6) throw ProtocolException(ErrorCode.MALFORMED, "PAIR_RESP payload must be 6 bytes")
        return PairResponse(p[0].toInt() and 0xFF, ByteUtil.readU32le(p, 2))
    }

    // ---------- INPUT ----------

    fun encodeInput(sessionKey: ByteArray, sessionId: Long, sequence: Long, state: GamepadState): ByteArray {
        if (sequence == 0L) throw ProtocolException(ErrorCode.REPLAY_VIOLATION, "Sequence zero is reserved")
        val header = Header(C.VERSION.toInt(), MessageType.INPUT, C.FLAG_PROTECTED.toInt(), sessionId, sequence)
        val nonce = KeyDerivation.sessionNonce(sessionKey, sessionId, sequence, C.DIRECTION_PHONE_TO_PC)
        return seal(header, serializeGamepad(state), sessionKey, nonce)
    }

    fun decodeInput(datagram: ByteArray, sessionKey: ByteArray): GamepadState {
        val header = parseHeader(datagram, MessageType.INPUT)
        val nonce = sessionNonceFor(header, sessionKey, C.DIRECTION_PHONE_TO_PC)
        val p = open(datagram, sessionKey, nonce)
        if (p.size != GamepadState.ENCODED_LENGTH) {
            throw ProtocolException(ErrorCode.MALFORMED, "INPUT payload must be 18 bytes")
        }
        return deserializeGamepad(p)
    }

    // ---------- RUMBLE ----------

    fun encodeRumble(sessionKey: ByteArray, sessionId: Long, sequence: Long, command: RumbleCommand): ByteArray {
        if (sequence == 0L) throw ProtocolException(ErrorCode.REPLAY_VIOLATION, "Sequence zero is reserved")
        val header = Header(C.VERSION.toInt(), MessageType.RUMBLE, C.FLAG_PROTECTED.toInt(), sessionId, sequence)
        val nonce = KeyDerivation.sessionNonce(sessionKey, sessionId, sequence, C.DIRECTION_PC_TO_PHONE)
        return seal(header, serializeRumble(command), sessionKey, nonce)
    }

    fun decodeRumble(datagram: ByteArray, sessionKey: ByteArray): RumbleCommand {
        val header = parseHeader(datagram, MessageType.RUMBLE)
        val nonce = sessionNonceFor(header, sessionKey, C.DIRECTION_PC_TO_PHONE)
        val p = open(datagram, sessionKey, nonce)
        if (p.size != RumbleCommand.ENCODED_LENGTH) {
            throw ProtocolException(ErrorCode.MALFORMED, "RUMBLE payload must be 6 bytes")
        }
        return RumbleCommand(
            left = p[0].toInt() and 0xFF,
            right = p[1].toInt() and 0xFF,
            durationMs = ByteUtil.readU16le(p, 2),
            mode = p[4].toInt() and 0xFF
        )
    }

    // ---------- PING / PONG ----------

    fun encodeHeartbeat(sessionKey: ByteArray, sessionId: Long, sequence: Long, type: MessageType, direction: Byte): ByteArray {
        require(type == MessageType.PING || type == MessageType.PONG) { "Heartbeat type must be PING or PONG" }
        if (sequence == 0L) throw ProtocolException(ErrorCode.REPLAY_VIOLATION, "Sequence zero is reserved")
        val header = Header(C.VERSION.toInt(), type, C.FLAG_PROTECTED.toInt(), sessionId, sequence)
        val nonce = KeyDerivation.sessionNonce(sessionKey, sessionId, sequence, direction)
        return seal(header, ByteArray(0), sessionKey, nonce)
    }

    fun decodeHeartbeat(datagram: ByteArray, sessionKey: ByteArray, type: MessageType, direction: Byte) {
        val header = parseHeader(datagram, type)
        val nonce = sessionNonceFor(header, sessionKey, direction)
        val p = open(datagram, sessionKey, nonce)
        if (p.isNotEmpty()) throw ProtocolException(ErrorCode.MALFORMED, "Heartbeat payload must be empty")
    }

    // ---------- STATUS ----------

    fun encodeStatus(sessionKey: ByteArray, sessionId: Long, sequence: Long, status: StatusInfo): ByteArray {
        if (sequence == 0L) throw ProtocolException(ErrorCode.REPLAY_VIOLATION, "Sequence zero is reserved")
        val header = Header(C.VERSION.toInt(), MessageType.STATUS, C.FLAG_PROTECTED.toInt(), sessionId, sequence)
        val nonce = KeyDerivation.sessionNonce(sessionKey, sessionId, sequence, C.DIRECTION_PC_TO_PHONE)
        return seal(header, serializeStatus(status), sessionKey, nonce)
    }

    fun decodeStatus(datagram: ByteArray, sessionKey: ByteArray): StatusInfo {
        val header = parseHeader(datagram, MessageType.STATUS)
        val nonce = sessionNonceFor(header, sessionKey, C.DIRECTION_PC_TO_PHONE)
        val p = open(datagram, sessionKey, nonce)
        if (p.size != StatusInfo.ENCODED_LENGTH) {
            throw ProtocolException(ErrorCode.MALFORMED, "STATUS payload must be 12 bytes")
        }
        return StatusInfo(
            packetsReceived = ByteUtil.readU32le(p, 0),
            packetsDropped = ByteUtil.readU32le(p, 4),
            rttMs = ByteUtil.readU16le(p, 8),
            flags = ByteUtil.readU16le(p, 10)
        )
    }

    // ---------- ERROR ----------

    fun encodeError(code: ErrorCode, message: String): ByteArray {
        val header = Header(C.VERSION.toInt(), MessageType.ERROR, 0, 0L, 0L)
        return combine(header, serializeError(code, message))
    }

    fun decodeError(datagram: ByteArray): ErrorData {
        parseHeader(datagram, MessageType.ERROR)
        val p = payload(datagram)
        if (p.size !in 4..128) throw ProtocolException(ErrorCode.MALFORMED, "ERROR payload length out of range")
        val message = String(p, 4, p.size - 4, StandardCharsets.UTF_8).trimEnd('\u0000')
        return ErrorData(ByteUtil.readU16le(p, 0), message)
    }

    // ---------- payload serialization ----------

    private fun serializeDiscover(name: String, version: Int): ByteArray {
        val p = ByteArray(36)
        ByteUtil.writeText(p, 0, 32, name)
        ByteUtil.u16le(version).copyInto(p, 32)
        return p
    }

    private fun serializeOffer(offer: OfferData): ByteArray {
        if (offer.serverNonce.size != 8) throw ProtocolException(ErrorCode.MALFORMED, "serverNonce must be 8 bytes")
        if (offer.installId.size != 16) throw ProtocolException(ErrorCode.MALFORMED, "installId must be 16 bytes")
        val p = ByteArray(68)
        ByteUtil.writeText(p, 0, 32, offer.pcName)
        ByteUtil.u16le(offer.version).copyInto(p, 32)
        ByteUtil.u16le(offer.port).copyInto(p, 34)
        offer.serverNonce.copyInto(p, 36)
        offer.installId.copyInto(p, 44)
        return p
    }

    private fun serializePairRequest(phoneNonce: ByteArray, pin: String): ByteArray {
        if (phoneNonce.size != 8) throw ProtocolException(ErrorCode.MALFORMED, "phoneNonce must be 8 bytes")
        if (pin.length != 6 || pin.any { it !in '0'..'9' }) {
            throw ProtocolException(ErrorCode.MALFORMED, "PIN must be exactly 6 ASCII digits")
        }
        val p = ByteArray(22)
        phoneNonce.copyInto(p, 0)
        pin.toByteArray(StandardCharsets.US_ASCII).copyInto(p, 8)
        return p
    }

    private fun serializePairResponse(status: Int, sessionId: Long): ByteArray {
        val p = ByteArray(6)
        p[0] = status.toByte()
        ByteUtil.u32le(sessionId).copyInto(p, 2)
        return p
    }

    private fun serializeGamepad(state: GamepadState): ByteArray {
        val p = ByteArray(GamepadState.ENCODED_LENGTH)
        ByteUtil.u16le(state.buttons).copyInto(p, 0)
        p[2] = state.dpad.toByte()
        ByteUtil.i16le(state.leftX).copyInto(p, 4)
        ByteUtil.i16le(state.leftY).copyInto(p, 6)
        ByteUtil.i16le(state.rightX).copyInto(p, 8)
        ByteUtil.i16le(state.rightY).copyInto(p, 10)
        p[12] = state.leftTrigger.toByte()
        p[13] = state.rightTrigger.toByte()
        ByteUtil.u32le(state.timestampMs).copyInto(p, 14)
        return p
    }

    private fun deserializeGamepad(p: ByteArray): GamepadState {
        val dpad = p[2].toInt() and 0xFF
        if (dpad > 8) throw ProtocolException(ErrorCode.MALFORMED, "D-pad value $dpad is out of range 0..8")
        return GamepadState(
            buttons = ByteUtil.readU16le(p, 0),
            dpad = dpad,
            leftX = ByteUtil.readI16le(p, 4),
            leftY = ByteUtil.readI16le(p, 6),
            rightX = ByteUtil.readI16le(p, 8),
            rightY = ByteUtil.readI16le(p, 10),
            leftTrigger = p[12].toInt() and 0xFF,
            rightTrigger = p[13].toInt() and 0xFF,
            timestampMs = ByteUtil.readU32le(p, 14)
        )
    }

    private fun serializeRumble(command: RumbleCommand): ByteArray {
        val p = ByteArray(RumbleCommand.ENCODED_LENGTH)
        p[0] = command.left.toByte()
        p[1] = command.right.toByte()
        ByteUtil.u16le(command.durationMs).copyInto(p, 2)
        p[4] = command.mode.toByte()
        return p
    }

    private fun serializeStatus(status: StatusInfo): ByteArray {
        val p = ByteArray(StatusInfo.ENCODED_LENGTH)
        ByteUtil.u32le(status.packetsReceived).copyInto(p, 0)
        ByteUtil.u32le(status.packetsDropped).copyInto(p, 4)
        ByteUtil.u16le(status.rttMs).copyInto(p, 8)
        ByteUtil.u16le(status.flags).copyInto(p, 10)
        return p
    }

    private fun serializeError(code: ErrorCode, message: String): ByteArray {
        val text = message.trimEnd('\u0000').toByteArray(StandardCharsets.UTF_8)
        if (text.size > 124) throw ProtocolException(ErrorCode.MALFORMED, "ERROR message exceeds 124 bytes")
        val p = ByteArray(4 + text.size)
        ByteUtil.u16le(code.value).copyInto(p, 0)
        text.copyInto(p, 4)
        return p
    }
}
