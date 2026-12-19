package com.strongest.app.utils

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Resources
import android.os.Build
import android.os.IBinder
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.strongest.app.MainActivity
import com.strongest.app.R
import com.strongest.app.data.repository.WeightUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

private const val CHANNEL_ID = "workout_active_channel_v2"
private const val NOTIFICATION_ID = 2001

class WorkoutForegroundService : Service() {

    // The notification follows the language picked in Settings; Android 13+ does this by itself.
    override fun getResources(): Resources = AppLanguageManager.resources(this, super.getResources())

    // Main, not the default pool: notify() must not run concurrently with onDestroy()'s cancel().
    // A finishing workout emits a last update (rest cancelled) right before the state clears, and
    // when that notify() landed after the cancel it re-posted an ongoing notification that nothing
    // owned anymore, leaving it stuck in the shade.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var collectorJob: Job? = null

    private val notificationManager by lazy {
        getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }

    // The rest-timer and cardio pause buttons are handled here rather than by the workout screen,
    // so they keep working after that screen is gone. Set and finish actions still need the screen.
    private val timerActionsReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val adjustment = (WorkoutNotificationBus.state.value as? WorkoutNotificationState.Resting)
                ?.adjustmentSeconds ?: 0
            when (intent.action) {
                ACTION_TIMER_ADD -> RestTimer.adjust(context, adjustment)
                ACTION_TIMER_SUBTRACT -> RestTimer.adjust(context, -adjustment)
                ACTION_SKIP_REST -> RestTimer.cancel()
                ACTION_PAUSE_CARDIO -> CardioTimer.pause()
                ACTION_RESUME_CARDIO -> CardioTimer.resume(context)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        val filter = IntentFilter().apply {
            addAction(ACTION_TIMER_ADD)
            addAction(ACTION_TIMER_SUBTRACT)
            addAction(ACTION_SKIP_REST)
            addAction(ACTION_PAUSE_CARDIO)
            addAction(ACTION_RESUME_CARDIO)
        }
        ContextCompat.registerReceiver(this, timerActionsReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun ensureChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.active_workout),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = getString(R.string.notification_channel_desc)
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        notificationManager.createNotificationChannel(channel)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val initial = buildNotification(
            WorkoutNotificationBus.state.value,
            WorkoutNotificationBus.attached.value,
            RestTimer.state.value,
            CardioTimer.state.value
        )
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    initial,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, initial)
            }
        } catch (_: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException (Android 12+): the app is in the
            // background, e.g. battery-restricted. Crash reports showed this killing the app;
            // without the foreground slot there is nothing to show, so just stop.
            stopSelf()
            return START_NOT_STICKY
        }

        if (collectorJob == null) {
            collectorJob = scope.launch {
                combine(
                    WorkoutNotificationBus.state,
                    WorkoutNotificationBus.attached,
                    RestTimer.state,
                    CardioTimer.state
                ) { state, attached, rest, cardio -> Timers(state, attached, rest, cardio) }
                    .collectLatest { (state, attached, rest, cardio) ->
                    if (state == null) {
                        ServiceCompat.stopForeground(this@WorkoutForegroundService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        notificationManager.cancel(NOTIFICATION_ID)
                        stopSelf()
                    } else {
                        notificationManager.notify(NOTIFICATION_ID, buildNotification(state, attached, rest, cardio))
                    }
                }
            }
        }

        // Not sticky: after the process dies the workout state lives only in the database, so a
        // system restart would have nothing to show, and from the background Android 12+ refuses
        // to promote it to the foreground anyway.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        try { unregisterReceiver(timerActionsReceiver) } catch (_: Exception) {}
        scope.cancel()
        collectorJob = null
        notificationManager.cancel(NOTIFICATION_ID)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * [attached] is false once the workout screen is gone: the set and finish actions are left out
     * (nothing would handle them) and tapping the notification reopens the app instead.
     */
    private fun buildNotification(
        state: WorkoutNotificationState?,
        attached: Boolean,
        rest: RestTimerState?,
        cardio: CardioTimerState?
    ): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openAppPending = PendingIntent.getActivity(
            this, 0, openAppIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_dumbbell)
            .setContentIntent(openAppPending)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setShowWhen(true)
            .setRequestPromotedOngoing(true)
        
        // Rating needs the workout screen to take the answer; without it, skip straight on.
        if (state is WorkoutNotificationState.RateSet && !attached) {
            return buildNotification(state.then, attached, rest, cardio)
        }

        if (state != null && state.workoutStartTime > 0L) {
            builder.setWhen(state.workoutStartTime).setUsesChronometer(true)
        } else {
            builder.setUsesChronometer(false)
        }

        when (state) {
            null -> {
                builder.setContentTitle(getString(R.string.workout_default_name))
                    .setContentText(getString(R.string.notification_starting))
            }
            is WorkoutNotificationState.WaitingForExercises -> {
                builder.setContentTitle(state.workoutName)
                    .setContentText(getString(R.string.notification_tap_to_add))
            }
            is WorkoutNotificationState.SetReady -> {
                val text: String
                val bigText: String
                if (state.isCardio) {
                    val load = cardioLoad(state.weightKg, state.reps, state.weightUnit)
                    text = getString(
                        R.string.notification_set_ready_cardio,
                        state.exerciseName, state.setNumber, state.totalSetsInExercise, load
                    )
                    bigText = getString(
                        R.string.notification_set_ready_long_cardio,
                        state.exerciseName, state.setNumber, state.totalSetsInExercise, load
                    )
                } else {
                    val load = "${formatWeightForDisplay(state.weightKg, state.weightUnit)} ${weightUnitLabel(state.weightUnit)}"
                    text = getString(
                        R.string.notification_set_ready,
                        state.exerciseName, state.setNumber, state.totalSetsInExercise, load, state.reps
                    )
                    bigText = resources.getQuantityString(
                        R.plurals.notification_set_ready_long,
                        state.reps,
                        state.exerciseName, state.setNumber, state.totalSetsInExercise, load, state.reps
                    )
                }
                builder.setContentTitle(state.workoutName)
                    .setContentText(text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
                if (attached) {
                    // A cardio set is timed: it starts here and is completed when it's finished.
                    if (state.isCardio) {
                        builder.addAction(
                            0,
                            getString(R.string.start_set),
                            broadcastPending(REQ_START_CARDIO, ACTION_START_CARDIO)
                        )
                    } else {
                        builder.addAction(
                            0,
                            getString(R.string.notification_complete_set),
                            broadcastPending(REQ_COMPLETE, ACTION_COMPLETE_SET)
                        )
                    }
                }
            }
            is WorkoutNotificationState.CardioRunning -> {
                val detail = getString(
                    R.string.notification_cardio_detail,
                    state.exerciseName,
                    state.setNumber,
                    formatWeightForDisplay(state.level, state.weightUnit)
                )
                if (cardio == null) {
                    builder.setContentTitle(state.workoutName).setContentText(detail)
                    return builder.build()
                }
                val clock = cardioClock(cardio)
                builder.setContentTitle(cardioTimeLabel(cardio, clock))
                    .setContentText(detail)
                    .setShortCriticalText(clock)
                if (cardio.targetSeconds > 0) {
                    val progress = (cardio.elapsedSeconds * 100 / cardio.targetSeconds).coerceAtMost(100)
                    builder.setProgress(100, progress, false)
                }
                if (cardio.isPaused) {
                    builder.addAction(0, getString(R.string.resume), broadcastPending(REQ_CARDIO_PAUSE, ACTION_RESUME_CARDIO))
                } else {
                    builder.addAction(0, getString(R.string.pause), broadcastPending(REQ_CARDIO_PAUSE, ACTION_PAUSE_CARDIO))
                }
                if (attached) {
                    builder.addAction(
                        0,
                        getString(R.string.finish_set),
                        broadcastPending(REQ_FINISH_CARDIO, ACTION_FINISH_CARDIO)
                    )
                }
            }
            is WorkoutNotificationState.Resting -> {
                val nextText = if (state.nextIsCardio) {
                    getString(
                        R.string.notification_next_cardio,
                        state.nextExerciseName,
                        state.nextSetNumber,
                        cardioLoad(state.nextWeightKg, state.nextReps, state.weightUnit)
                    )
                } else {
                    getString(
                        R.string.notification_next,
                        state.nextExerciseName,
                        state.nextSetNumber,
                        "${formatWeightForDisplay(state.nextWeightKg, state.weightUnit)} ${weightUnitLabel(state.weightUnit)}",
                        state.nextReps
                    )
                }
                if (rest == null) {
                    // The rest ran out while the workout screen was closed, so nothing has
                    // published the next set yet: show what's next until the workout is reopened.
                    builder.setContentTitle(state.workoutName).setContentText(nextText)
                    return builder.build()
                }
                val mm = rest.remainingSeconds / 60
                val ss = rest.remainingSeconds % 60
                val timeText = String.format("%02d:%02d", mm, ss)
                val progress =
                    if (rest.totalSeconds > 0) rest.remainingSeconds * 100 / rest.totalSeconds else 0
                builder.setContentTitle(getString(R.string.notification_rest, timeText))
                    .setContentText(nextText)
                    .setProgress(100, progress, false)
                    .addAction(
                        0,
                        "-" + getString(R.string.seconds_short, state.adjustmentSeconds),
                        broadcastPending(REQ_MINUS, ACTION_TIMER_SUBTRACT)
                    )
                    .addAction(
                        0,
                        getString(R.string.skip),
                        broadcastPending(REQ_SKIP, ACTION_SKIP_REST)
                    )
                    .addAction(
                        0,
                        "+" + getString(R.string.seconds_short, state.adjustmentSeconds),
                        broadcastPending(REQ_PLUS, ACTION_TIMER_ADD)
                    )
                builder.setShortCriticalText(timeText)
            }
            is WorkoutNotificationState.RateSet -> {
                val title = getString(R.string.notification_rate_set, state.setNumber)
                val detail = resources.getQuantityString(
                    R.plurals.notification_rate_set_detail,
                    state.reps,
                    state.exerciseName,
                    "${formatWeightForDisplay(state.weightKg, state.weightUnit)} ${weightUnitLabel(state.weightUnit)}",
                    state.reps
                )
                // Custom views because the 1–10 scale can't fit in the three action slots. They
                // drop the promoted (status bar chip) look until it's answered, which is fine
                // before the rest bar shows.
                builder.setContentTitle(title)
                    .setContentText(detail)
                    .setStyle(NotificationCompat.DecoratedCustomViewStyle())
                    .setCustomContentView(rpeButtons(title, detail, expanded = false))
                    .setCustomBigContentView(rpeButtons(title, detail, expanded = true))
                    .addAction(
                        0,
                        getString(R.string.skip),
                        broadcastPending(REQ_SKIP_RATING, ACTION_SKIP_RATING)
                    )
            }
            is WorkoutNotificationState.AllDone -> {
                builder.setContentTitle(state.workoutName)
                    .setContentText(getString(R.string.notification_all_done))
                if (attached) {
                    builder.addAction(
                        0,
                        getString(R.string.notification_complete_workout),
                        broadcastPending(REQ_FINISH, ACTION_FINISH_WORKOUT)
                    )
                }
            }
        }

        return builder.build()
    }

    private fun rpeButtons(title: String, detail: String, expanded: Boolean): RemoteViews =
        RemoteViews(packageName, R.layout.notification_rpe).apply {
            setTextViewText(R.id.rpe_title, title)
            setTextViewText(R.id.rpe_detail, detail)
            if (!expanded) {
                // The collapsed height only fits one row; the header and title say what it's for.
                setViewVisibility(R.id.rpe_title, View.GONE)
                setViewVisibility(R.id.rpe_detail, View.GONE)
                setViewVisibility(R.id.rpe_row_low, View.GONE)
            }
            RPE_BUTTON_IDS.forEachIndexed { i, id ->
                val rpe = i + 1
                setOnClickPendingIntent(
                    id,
                    broadcastPending(REQ_RATE_BASE + rpe, ACTION_RATE_SET) { putExtra(EXTRA_RPE, rpe) }
                )
            }
        }

    /** "Level 5 - 20:00": cardio sets keep the level where weight goes and seconds in reps. */
    private fun cardioLoad(level: Float, seconds: Int, unit: WeightUnit): String =
        getString(R.string.cardio_level_duration, formatWeightForDisplay(level, unit), formatDuration(seconds))

    /** "14:32" while counting down, "+02:13" past the target, the time so far without one. */
    private fun cardioClock(cardio: CardioTimerState): String = when {
        cardio.targetSeconds <= 0 -> formatDuration(cardio.elapsedSeconds)
        cardio.remainingSeconds >= 0 -> formatDuration(cardio.remainingSeconds)
        else -> "+" + formatDuration(-cardio.remainingSeconds)
    }

    private fun cardioTimeLabel(cardio: CardioTimerState, clock: String): String = when {
        cardio.isPaused -> getString(R.string.cardio_paused, clock)
        cardio.targetSeconds > 0 && cardio.remainingSeconds >= 0 -> getString(R.string.cardio_time_left, clock)
        else -> clock
    }

    private fun broadcastPending(
        requestCode: Int,
        action: String,
        extras: Intent.() -> Unit = {}
    ): PendingIntent {
        val intent = Intent(action).apply {
            setPackage(packageName)
            extras()
        }
        return PendingIntent.getBroadcast(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }


    companion object {
        private const val REQ_COMPLETE = 11
        private const val REQ_SKIP = 12
        private const val REQ_PLUS = 13
        private const val REQ_MINUS = 14
        private const val REQ_FINISH = 15
        private const val REQ_SKIP_RATING = 16
        private const val REQ_START_CARDIO = 17
        private const val REQ_CARDIO_PAUSE = 18
        private const val REQ_FINISH_CARDIO = 19
        // One request code per RPE value (101–110) so each button keeps its own extra.
        private const val REQ_RATE_BASE = 100

        private val RPE_BUTTON_IDS = intArrayOf(
            R.id.rpe_1, R.id.rpe_2, R.id.rpe_3, R.id.rpe_4, R.id.rpe_5,
            R.id.rpe_6, R.id.rpe_7, R.id.rpe_8, R.id.rpe_9, R.id.rpe_10
        )

        fun start(context: Context) {
            val intent = Intent(context, WorkoutForegroundService::class.java)
            try {
                context.startForegroundService(intent)
            } catch (_: IllegalStateException) {
                // Android 12+ refuses when the app is already in the background (a workout load
                // can finish after the user left). The notification is skipped, the workout isn't.
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WorkoutForegroundService::class.java))
        }
    }
}

private data class Timers(
    val state: WorkoutNotificationState?,
    val attached: Boolean,
    val rest: RestTimerState?,
    val cardio: CardioTimerState?
)
