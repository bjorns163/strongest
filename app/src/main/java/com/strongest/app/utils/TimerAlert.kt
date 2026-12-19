package com.strongest.app.utils

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.net.toUri
import com.strongest.app.data.repository.SILENT_SOUND

/** The buzz and sound a timer ends with; shared by the rest timer and the cardio timer. */
internal object TimerAlert {
    /** [soundUri] follows the settings value: null is the default sound. [onDone] runs once it has played. */
    fun play(context: Context, soundUri: String?, onDone: () -> Unit) {
        vibrate(context)
        if (soundUri == SILENT_SOUND) {
            onDone()
            return
        }
        val uri = soundUri?.toUri() ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        if (uri == null) {
            onDone()
            return
        }
        // Media rather than notification usage: plays in silent/vibrate mode and through Do Not
        // Disturb (media is allowed by default), follows the media volume and goes to headphones.
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val audioManager = context.getSystemService(AudioManager::class.java)
        // Transient-may-duck: music playing in another app is briefly lowered, not paused.
        val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes)
            .build()
        audioManager?.requestAudioFocus(focusRequest)
        val player = MediaPlayer()
        var finished = false
        fun finish() {
            if (finished) return
            finished = true
            player.release()
            audioManager?.abandonAudioFocusRequest(focusRequest)
            onDone()
        }
        try {
            player.setAudioAttributes(attributes)
            player.setDataSource(context, uri)
            player.setOnPreparedListener { it.start() }
            player.setOnCompletionListener { finish() }
            player.setOnErrorListener { _, _, _ -> finish(); true }
            player.prepareAsync()
        } catch (_: Exception) {
            finish()
        }
    }

    private fun vibrate(context: Context) {
        try {
            val effect = VibrationEffect.createWaveform(longArrayOf(0, 200, 100, 200, 100, 200), -1)
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Vibrator::class.java)
            } ?: return
            // Alarm usage so the buzz still comes through silent mode and Do Not Disturb.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(
                    effect,
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
                )
            }
        } catch (_: Exception) {
        }
    }
}

/** A partial wake lock that keeps a timer ticking with the screen off; not reference counted. */
internal class TimerWakeLock(private val tag: String) {
    private var lock: PowerManager.WakeLock? = null

    fun hold(context: Context, timeoutMs: Long) {
        val l = lock ?: context.getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag)
            ?.apply { setReferenceCounted(false) }
            ?.also { lock = it }
        l?.acquire(timeoutMs)
    }

    fun release() {
        lock?.takeIf { it.isHeld }?.release()
    }
}
