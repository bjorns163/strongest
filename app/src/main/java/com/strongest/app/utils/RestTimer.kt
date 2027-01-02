package com.strongest.app.utils

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

/** A running rest countdown for one workout. [endsAt] is on the [SystemClock.elapsedRealtime] timebase. */
data class RestTimerState(
    val workoutId: Long,
    val setId: Long?,
    val endsAt: Long,
    val totalSeconds: Int,
    val remainingSeconds: Int
)

/**
 * The app-wide rest timer: counts down, then plays the alert.
 *
 * It lives outside the workout screen on purpose. That screen's ViewModel is destroyed when the
 * user navigates back or swipes the app away, which used to cancel the rest silently. A partial
 * wake lock is held only while a rest runs, so the countdown keeps ticking and the alert fires on
 * time with the screen off instead of whenever the CPU next wakes up.
 */
object RestTimer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = MutableStateFlow<RestTimerState?>(null)
    val state: StateFlow<RestTimerState?> = _state.asStateFlow()

    private var tickJob: Job? = null
    private val wakeLock = TimerWakeLock("strongest:rest_timer")
    private var alertSoundUri: String? = null

    /** Clock source; swapped in tests so the countdown can run on virtual time. */
    internal var now: () -> Long = SystemClock::elapsedRealtime

    /** Starts (or restarts) a rest. [soundUri] follows the settings value: null is the default sound. */
    fun start(context: Context, workoutId: Long, setId: Long?, seconds: Int, soundUri: String?) {
        val appContext = context.applicationContext
        alertSoundUri = soundUri
        val endsAt = now() + seconds * 1000L
        _state.value = RestTimerState(workoutId, setId, endsAt, seconds, seconds)
        holdWakeLock(appContext, seconds * 1000L)
        tickJob?.cancel()
        tickJob = scope.launch {
            while (true) {
                delay(1.seconds)
                val current = _state.value ?: return@launch
                val remaining = ((current.endsAt - now()) / 1000).toInt()
                if (remaining <= 0) {
                    _state.value = null
                    TimerAlert.play(appContext, alertSoundUri) { releaseWakeLockIfIdle() }
                    return@launch
                }
                _state.value = current.copy(remainingSeconds = remaining)
            }
        }
    }

    /** Moves the end of the running rest by [seconds]; the total grows if the rest now runs longer. */
    fun adjust(context: Context, seconds: Int) {
        val current = _state.value ?: return
        val endsAt = current.endsAt + seconds * 1000L
        val remaining = ((endsAt - now()) / 1000).toInt().coerceAtLeast(0)
        _state.value = current.copy(
            endsAt = endsAt,
            remainingSeconds = remaining,
            totalSeconds = maxOf(current.totalSeconds, remaining)
        )
        holdWakeLock(context.applicationContext, remaining * 1000L)
    }

    /** Stops the rest without an alert (skipped, or the workout ended). */
    fun cancel() {
        tickJob?.cancel()
        tickJob = null
        _state.value = null
        releaseWakeLock()
    }

    /** Cancels only if the running rest belongs to [workoutId]. */
    fun cancelFor(workoutId: Long?) {
        if (workoutId != null && _state.value?.workoutId == workoutId) cancel()
    }

    private fun holdWakeLock(context: Context, durationMs: Long) {
        // The timeout is a safety net: the lock is released explicitly once the alert has played.
        wakeLock.hold(context, durationMs + ALERT_GRACE_MS)
    }

    private fun releaseWakeLock() = wakeLock.release()

    /** After an alert: a new rest may already have started and needs the lock to stay held. */
    private fun releaseWakeLockIfIdle() {
        if (_state.value == null) releaseWakeLock()
    }

    private const val ALERT_GRACE_MS = 15_000L
}
