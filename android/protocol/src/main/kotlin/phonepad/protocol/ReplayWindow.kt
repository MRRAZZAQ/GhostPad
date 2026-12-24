package phonepad.protocol

/**
 * Per-direction sequence validation. Sequence zero is reserved; wrap skips zero.
 * Forward distance 1..2^31-1 is accepted; duplicates and old packets are rejected.
 */
class ReplayWindow {
    private var last: Long = 0L

    val lastSequence: Long get() = last

    fun reset() {
        last = 0L
    }

    fun accept(sequence: Long): Boolean {
        if (sequence == 0L) return false
        val distance = (sequence - last) and 0xFFFF_FFFFL
        if (distance == 0L || distance > 0x8000_0000L) return false
        last = sequence
        return true
    }

    companion object {
        fun next(sequence: Long): Long = if (sequence == 0xFFFF_FFFFL) 1L else sequence + 1
    }
}
