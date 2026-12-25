package phonepad.input

import phonepad.protocol.GamepadState
import kotlin.math.hypot

/** Thread-safe mutable input model shared by the touch surface and UDP sender. */
class GamepadInputState(
    deadZone: Float = 0.08f,
    sensitivity: Float = 1f
) {
    private var deadZone = deadZone.coerceIn(0f, 0.5f)
    private var sensitivity = sensitivity.coerceIn(0.25f, 2f)
    private var buttons = 0
    private var dpad = 0
    private var leftX = 0f
    private var leftY = 0f
    private var rightX = 0f
    private var rightY = 0f
    private var leftTrigger = 0f
    private var rightTrigger = 0f
    private var invertY = false

    @Synchronized fun setButton(mask: Int, pressed: Boolean) {
        buttons = if (pressed) buttons or mask else buttons and mask.inv()
    }

    @Synchronized fun setDpad(value: Int) {
        dpad = value.coerceIn(0, 8)
    }

    @Synchronized fun setStick(left: Boolean, x: Float, y: Float) {
        val magnitude = hypot(x, y).coerceAtMost(1f)
        val adjusted = if (magnitude <= deadZone) 0f else ((magnitude - deadZone) / (1f - deadZone)).coerceIn(0f, 1f)
        val scale = if (magnitude == 0f) 0f else adjusted / magnitude
        val nx = (x * scale * sensitivity).coerceIn(-1f, 1f)
        val ny = (y * scale * sensitivity).coerceIn(-1f, 1f)
        if (left) { leftX = nx; leftY = ny } else { rightX = nx; rightY = ny }
    }

    @Synchronized fun setTrigger(left: Boolean, value: Float) {
        if (left) leftTrigger = value.coerceIn(0f, 1f) else rightTrigger = value.coerceIn(0f, 1f)
    }

    @Synchronized fun configure(deadZone: Float, sensitivity: Float) {
        this.deadZone = deadZone.coerceIn(0f, 0.5f)
        this.sensitivity = sensitivity.coerceIn(0.25f, 2f)
    }

    @Synchronized fun setInvertY(enabled: Boolean) {
        invertY = enabled
    }

    @Synchronized fun snapshot(): GamepadState = GamepadState(
        buttons = buttons,
        dpad = dpad,
        leftX = stickToShort(leftX),
        leftY = stickToShort(if (invertY) -leftY else leftY),
        rightX = stickToShort(rightX),
        rightY = stickToShort(if (invertY) -rightY else rightY),
        leftTrigger = (leftTrigger * 255f).toInt(),
        rightTrigger = (rightTrigger * 255f).toInt(),
        timestampMs = (System.nanoTime() / 1_000_000L) and 0xFFFF_FFFFL
    )

    private fun stickToShort(value: Float): Int =
        if (value < 0f) (value * 32768f).toInt() else (value * 32767f).toInt()
}
