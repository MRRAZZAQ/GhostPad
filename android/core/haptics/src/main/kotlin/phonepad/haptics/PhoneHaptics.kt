package phonepad.haptics

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import phonepad.protocol.RumbleCommand

/** Maps two motor strengths to the phone's available vibrator and intensity preference. */
class PhoneHaptics(context: Context) {
    private val vibrator: Vibrator = createVibrator(context)

    @Volatile var intensity: Int = 100
        set(value) { field = value.coerceIn(0, 100) }

    val available: Boolean get() = vibrator.hasVibrator()
    val amplitudeControlled: Boolean get() = vibrator.hasAmplitudeControl()
    val capabilitySummary: String get() = when {
        !available -> "This phone does not report a vibrator. Controller rumble will be unavailable."
        amplitudeControlled -> "Phone vibration available · variable strength supported."
        else -> "Phone vibration available · the phone controls vibration strength."
    }

    fun apply(command: RumbleCommand) {
        if (!available) return
        if (command.mode == 2 || intensity == 0 || (command.left == 0 && command.right == 0)) {
            vibrator.cancel()
            return
        }
        val strength = maxOf(command.left, command.right).coerceIn(0, 255)
        val scaled = (strength * intensity / 100).coerceIn(1, 255)
        val amplitude = if (amplitudeControlled) scaled else VibrationEffect.DEFAULT_AMPLITUDE
        val duration = command.durationMs.takeIf { it in 1..10_000 }?.toLong() ?: 250L
        val effect = if (command.mode == 1 && command.durationMs == 0xFFFF) {
            if (amplitudeControlled) {
                VibrationEffect.createWaveform(longArrayOf(0, 900), intArrayOf(0, amplitude), 0)
            } else {
                val on = (intensity * 9L).coerceAtLeast(1)
                VibrationEffect.createWaveform(longArrayOf(0, on, 900 - on), intArrayOf(0, amplitude, 0), 0)
            }
        } else {
            val effectiveDuration = if (amplitudeControlled) duration else duration * intensity / 100
            VibrationEffect.createOneShot(effectiveDuration.coerceAtLeast(30), amplitude)
        }
        vibrator.vibrate(effect)
    }

    fun test(levelPercent: Int = 100) {
        if (!available || intensity == 0) return
        val level = levelPercent.coerceIn(1, 100)
        val scaled = (level * intensity / 100).coerceIn(1, 100)
        val amplitude = if (amplitudeControlled) (255 * scaled / 100).coerceIn(1, 255) else VibrationEffect.DEFAULT_AMPLITUDE
        val duration = if (amplitudeControlled) 180L else (60L + scaled * 2L).coerceIn(60, 260)
        vibrator.vibrate(VibrationEffect.createOneShot(duration, amplitude))
    }

    fun stop() = vibrator.cancel()

    private fun createVibrator(context: Context): Vibrator = if (Build.VERSION.SDK_INT >= 31) {
        context.getSystemService(VibratorManager::class.java).defaultVibrator
    } else {
        legacyVibrator(context)
    }

    @Suppress("DEPRECATION")
    private fun legacyVibrator(context: Context): Vibrator =
        context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
}
