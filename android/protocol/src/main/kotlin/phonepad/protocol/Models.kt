package phonepad.protocol

/** Protocol-independent models mirroring Companion.Core and the payload records. */
data class GamepadState(
    val buttons: Int,
    val dpad: Int,
    val leftX: Int,
    val leftY: Int,
    val rightX: Int,
    val rightY: Int,
    val leftTrigger: Int,
    val rightTrigger: Int,
    val timestampMs: Long
) {
    companion object { const val ENCODED_LENGTH = 18 }
}

data class RumbleCommand(
    val left: Int,
    val right: Int,
    val durationMs: Int,
    val mode: Int
) {
    companion object { const val ENCODED_LENGTH = 6 }
}

data class StatusInfo(
    val packetsReceived: Long,
    val packetsDropped: Long,
    val rttMs: Int,
    val flags: Int
) {
    companion object { const val ENCODED_LENGTH = 12 }
}

data class DiscoverRequest(val phoneName: String, val highestVersion: Int)
data class OfferData(
    val pcName: String,
    val version: Int,
    val port: Int,
    val serverNonce: ByteArray,
    val installId: ByteArray
)
data class PairRequest(val phoneNonce: ByteArray, val pin: String)
data class PairResponse(val status: Int, val sessionId: Long)
data class ErrorData(val code: Int, val message: String)
