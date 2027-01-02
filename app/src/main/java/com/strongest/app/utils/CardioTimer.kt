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

/**
 * A cardio set being timed. Times are on the [SystemClock.elapsedRealtime] timebase.
 * [targetSeconds] is the set's planned duration (0 = none, just count up).
 */
data class CardioTimerState(
    val workoutId: Long,
    val setId: Long,
    val targetSeconds: Int,
    /** Time run before the current stretch, i.e. up to the last pause. */
    val bankedMs: Long,
    /** When the current stretch started; null while paused. */
    val runningSince: Long?,
    val elapsedSeconds: Int
) {
    val isPaused: Boolean get() = runningSince == null

    /** Seconds left until the target; negative once past it. */
    val remainingSeconds: Int get() = targetSeconds - elapsedSeconds
}

/**
 * The app-wide cardio set timer: counts down from the set's duration, alerts at zero and keeps
 * counting past it, since the time actually done is what gets logged.
 *
 * Like [RestTimer] it lives outside the workout screen, so leaving that screen doesn't stop the
 * set, and holds a wake lock until the target so the alert comes on time with the screen off.
 * After that the count is worked out from the clock, so a late tick shows the right time.
 */
object CardioTimer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = MutableStateFlow<CardioTimerState?>(null)
    val state: StateFlow<CardioTimerState?> = _state.asStateFlow()

    private var tickJob: Job? = null
    private val wakeLock = TimerWakeLock("strongest:cardio_timer")
    private var alertSoundUri: String? = null

    /** Clock source; swapped in tests so the timer can run on virtual time. */
    internal var now: () -> Long = SystemClock::elapsedRealtime

    /** Starts timing [setId], replacing any cardio set already being timed. */
    fun start(context: Context, workoutId: Long, setId: Long, targetSeconds: Int, soundUri: String?) {
        alertSoundUri = soundUri
        _state.value = CardioTimerState(
            workoutId = workoutId,
            setId = setId,
            targetSeconds = targetSeconds.coerceAtLeast(0),
            bankedMs = 0L,
            runningSince = now(),
            elapsedSeconds = 0
        )
        run(context.applicationContext)
    }

    fun pause() {
        val current = _state.value ?: return
        val since = current.runningSince ?: return
        tickJob?.cancel()
        tickJob = null
        val banked = current.bankedMs + (now() - since)
        _state.value = current.copy(
            bankedMs = banked,
            runningSince = null,
            elapsedSeconds = (banked / 1000).toInt()
        )
        wakeLock.release()
    }

    fun resume(context: Context) {
        val current = _state.value ?: return
        if (!current.isPaused) return
        _state.value = current.copy(runningSince = now())
        run(context.applicationContext)
    }

    /** Stops the timer and returns how long the set ran, in seconds; null if nothing was running. */
    fun stop(): Int? {
        val current = _state.value ?: return null
        val elapsed = elapsedMs(current)
        cancel()
        return (elapsed / 1000).toInt()
    }

    /** Stops without logging anything (the set or workout is gone). */
    fun cancel() {
        tickJob?.cancel()
        tickJob = null
        _state.value = null
        wakeLock.release()
    }

    /** Cancels only if the set being timed belongs to [workoutId]. */
    fun cancelFor(workoutId: Long?) {
        if (workoutId != null && _state.value?.workoutId == workoutId) cancel()
    }

    private fun elapsedMs(s: CardioTimerState): Long =
        s.bankedMs + (s.runningSince?.let { now() - it } ?: 0L)

    private fun run(context: Context) {
        val current = _state.value ?: return
        val untilTargetMs = current.targetSeconds * 1000L - elapsedMs(current)
        if (untilTargetMs > 0) wakeLock.hold(context, untilTargetMs + ALERT_GRACE_MS)
        tickJob?.cancel()
        tickJob = scope.launch {
            while (true) {
                delay(1.seconds)
                val s = _state.value ?: return@launch
                if (s.isPaused) return@launch
                val elapsed = (elapsedMs(s) / 1000).toInt()
                val crossedTarget = s.targetSeconds > 0 &&
                    s.elapsedSeconds < s.targetSeconds && elapsed >= s.targetSeconds
                _state.value = s.copy(elapsedSeconds = elapsed)
                if (crossedTarget) {
                    TimerAlert.play(context, alertSoundUri) { wakeLock.release() }
                }
            }
        }
    }

    private const val ALERT_GRACE_MS = 15_000L
}
