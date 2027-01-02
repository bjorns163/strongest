package com.strongest.app.ui.workout

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.strongest.app.R
import com.strongest.app.data.model.Equipment
import com.strongest.app.data.model.Exercise
import com.strongest.app.data.model.ExerciseType
import com.strongest.app.data.model.ExerciseNote
import com.strongest.app.data.model.MuscleGroup
import com.strongest.app.data.model.Routine
import com.strongest.app.data.model.RoutineExercise
import com.strongest.app.data.model.RoutineGroup
import com.strongest.app.data.model.RoutineSet
import com.strongest.app.data.model.SetLog
import com.strongest.app.data.model.SetType
import com.strongest.app.data.model.WorkoutExercise
import com.strongest.app.data.repository.SettingsRepository
import com.strongest.app.data.repository.WorkoutRepository
import com.strongest.app.data.repository.WorkoutSnapshot
import com.strongest.app.ui.navigation.WarmUpSetSpec
import com.strongest.app.utils.ACTION_COMPLETE_SET
import com.strongest.app.utils.ACTION_FINISH_CARDIO
import com.strongest.app.utils.ACTION_FINISH_WORKOUT
import com.strongest.app.utils.ACTION_START_CARDIO
import com.strongest.app.utils.CardioTimer
import com.strongest.app.utils.CardioTimerState
import com.strongest.app.utils.ACTION_RATE_SET
import com.strongest.app.utils.ACTION_SKIP_RATING
import com.strongest.app.utils.EXTRA_RPE
import com.strongest.app.utils.RestTimer
import com.strongest.app.utils.WorkoutForegroundService
import com.strongest.app.utils.WorkoutNotificationBus
import com.strongest.app.utils.WorkoutNotificationState
import com.strongest.app.utils.WorkoutPrInfo
import com.strongest.app.utils.computeWorkoutPrs
import com.strongest.app.utils.ProgressionMethod
import com.strongest.app.utils.ProgressionSuggestion
import com.strongest.app.utils.defaultWeightStepKg
import com.strongest.app.utils.lastTopReps
import com.strongest.app.utils.resolveProgressionTarget
import com.strongest.app.utils.selectProgressionTrack
import com.strongest.app.utils.suggestProgression
import com.strongest.app.utils.takesProgressionSuggestion
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

data class WorkoutUiState(
    val exercises: List<Exercise> = emptyList(),
    val routines: List<Routine> = emptyList(),
    val selectedMuscleGroup: MuscleGroup? = null,
    val selectedEquipment: Equipment? = null,
    val searchQuery: String = "",
    val ongoingWorkoutId: Long? = null,
    val isLoading: Boolean = false,
)

@HiltViewModel
class WorkoutViewModel @Inject constructor(
    private val repository: WorkoutRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(WorkoutUiState())
    val uiState: StateFlow<WorkoutUiState> = _uiState.asStateFlow()

    val exercises = repository.getAllExercises()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val routines = repository.getAllRoutines()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val routineGroups: StateFlow<List<RoutineGroup>> = repository.getAllRoutineGroups()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    /** routineId -> start time of the latest finished workout from that routine. */
    val routineLastPerformed: StateFlow<Map<Long, Long>> = repository.getRoutineLastPerformed()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyMap())

    val exerciseUsageCounts: StateFlow<Map<Long, Int>> = repository.getExerciseUsageCounts()
        .map { list -> list.associate { it.exerciseId to it.workoutCount } }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyMap())

    init {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            repository.seedExercisesIfEmpty()
            repository.syncRoutineNamesIntoHistory()
            val ongoing = repository.getOngoingWorkout()
            _uiState.update {
                it.copy(
                    isLoading = false,
                    ongoingWorkoutId = ongoing?.id
                )
            }
        }
    }

    fun setSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun setMuscleGroup(group: MuscleGroup?) {
        _uiState.update { it.copy(selectedMuscleGroup = group) }
    }

    fun setEquipment(equipment: Equipment?) {
        _uiState.update { it.copy(selectedEquipment = equipment) }
    }

    fun startWorkout(routineId: Long? = null, routineName: String? = null) {
        viewModelScope.launch {
            val workoutId = repository.startWorkout(routineId, routineName)
            _uiState.update { it.copy(ongoingWorkoutId = workoutId) }
        }
    }

    fun resumeWorkout() {
        viewModelScope.launch {
            val ongoing = repository.getOngoingWorkout()
            _uiState.update { it.copy(ongoingWorkoutId = ongoing?.id) }
        }
    }

    fun cancelWorkout() {
        viewModelScope.launch {
            repository.getOngoingWorkout()?.let { ongoing ->
                // Its screen may be long gone while the notification and rest timer live on.
                RestTimer.cancelFor(ongoing.id)
                CardioTimer.cancelFor(ongoing.id)
                WorkoutNotificationBus.clear()
                repository.deleteWorkout(ongoing)
            }
            _uiState.update { it.copy(ongoingWorkoutId = null) }
        }
    }

    fun refreshOngoingWorkout() {
        viewModelScope.launch {
            val ongoing = repository.getOngoingWorkout()
            _uiState.update { it.copy(ongoingWorkoutId = ongoing?.id) }
        }
    }
}

data class ActiveWorkoutState(
    val workoutId: Long? = null,
    val workoutName: String? = null,
    val workoutExercises: List<WorkoutExerciseUi> = emptyList(),
    val isFinished: Boolean = false,
    /** The workout was deleted from elsewhere (e.g. a data import) while this screen was alive. */
    val workoutDeleted: Boolean = false,
    val isViewMode: Boolean = false,
    val isEditingHistory: Boolean = false,
    val startTime: Long = 0L,
    val endTime: Long? = null,
    val restTimerSeconds: Int = 90,
    val lastSetRestSeconds: Int = 150,
    val timerAdjustmentSeconds: Int = 30,
    val keepScreenOn: Boolean = false,
    val notificationSoundUri: String? = null,
    val rpeTrackingEnabled: Boolean = false,
    val activeTimerSetId: Long? = null,
    val timerRemainingSeconds: Int = 0,
    val timerTotalSeconds: Int = 0,
    val isTimerRunning: Boolean = false,
    /** The cardio set of this workout being timed, if any. */
    val cardioTimer: CardioTimerState? = null,
    val showFinishDialog: Boolean = false,
    val uncompletedSetsCount: Int = 0,
    val showExistingWorkoutDialog: Boolean = false,
    val showRoutineSaveDialog: Boolean = false,
    val showNewRoutineNameDialog: Boolean = false,
    val sourceRoutineId: Long? = null,
    val sourceRoutineExists: Boolean = false,
    val hasStructuralChanges: Boolean = false,
    val weightUnit: com.strongest.app.data.repository.WeightUnit = com.strongest.app.data.repository.WeightUnit.KG,
    val workoutNotificationEnabled: Boolean = true
)

data class WorkoutExerciseUi(
    val exerciseId: Long,
    val workoutExerciseId: Long,
    val exerciseName: String,
    val muscleGroup: MuscleGroup = MuscleGroup.OTHER,
    val equipment: Equipment = Equipment.NONE,
    val type: ExerciseType = ExerciseType.ISOLATION,
    val sets: List<SetUi>,
    val previousSets: List<PreviousSetInfo> = emptyList(),
    val noteText: String = "",
    /** Today's progression suggestion; null when off or there is no history to go on. */
    val suggestion: ProgressionSuggestion? = null,
    /** The routine's progression target for this exercise, kept so saving back to it keeps them. */
    val repMin: Int? = null,
    val repMax: Int? = null,
    val targetRpe: Int? = null
)

private val setUiKeys = AtomicLong()

data class SetUi(
    val setId: Long? = null,
    val setNumber: Int,
    val weight: Float = 0f,
    val reps: Int = 0,
    val rpe: Float? = null,
    val setType: SetType = SetType.NORMAL,
    val isCompleted: Boolean = false,
    val completedAt: Long = 0L,
    val restSeconds: Int = 90,
    val previousSetInfo: PreviousSetInfo? = null,
    /** Stable row identity for the UI (setId stays null until the set is saved). */
    val uiKey: Long = setUiKeys.incrementAndGet()
)

data class PreviousSetInfo(
    val weight: Float,
    val reps: Int,
    val setType: SetType = SetType.NORMAL
)

@HiltViewModel
class ActiveWorkoutViewModel @Inject constructor(
    private val repository: WorkoutRepository,
    private val settingsRepository: SettingsRepository,
    @param:ApplicationContext private val context: Context
) : ViewModel() {

    private val _state = MutableStateFlow(ActiveWorkoutState())
    val state: StateFlow<ActiveWorkoutState> = _state.asStateFlow()

    val workoutPrs: StateFlow<List<WorkoutPrInfo>> =
        combine(
            _state.map { it.workoutId }.distinctUntilChanged(),
            repository.getAllCompletedHistoryRows()
        ) { workoutId, rows ->
            if (workoutId == null) emptyList() else computeWorkoutPrs(rows, workoutId)
        }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    private var workoutActionsReceiver: BroadcastReceiver? = null
    private var isWorkoutActionsReceiverRegistered = false
    private var isServiceStarted = false
    // True once the user has committed to finishing; stops the state collector from re-publishing
    // the ongoing-workout notification while a post-workout (e.g. routine-save) dialog is shown.
    private var isFinishing = false
    private var isCancelling = false
    // The set (by uiKey) completed from the notification that it's asking an RPE for.
    private var pendingRatingSetKey: Long? = null
    private val persistOrderMutex = Mutex()
    private val setDeleteMutex = Mutex()

    private fun ensureWorkoutActionsReceiverRegistered() {
        if (isWorkoutActionsReceiverRegistered) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                // The rest-timer buttons are handled by WorkoutForegroundService.
                when (intent?.action) {
                    ACTION_COMPLETE_SET -> completeCurrentSetFromNotification()
                    ACTION_FINISH_WORKOUT -> doFinishWorkout()
                    ACTION_START_CARDIO -> startNextCardioSetFromNotification()
                    ACTION_FINISH_CARDIO -> finishCardioSet()
                    ACTION_RATE_SET -> rateSetFromNotification(intent.getIntExtra(EXTRA_RPE, 0))
                    ACTION_SKIP_RATING -> {
                        pendingRatingSetKey = null
                        publishNotificationState()
                    }
                }
            }
        }
        workoutActionsReceiver = receiver
        val filter = IntentFilter().apply {
            addAction(ACTION_COMPLETE_SET)
            addAction(ACTION_FINISH_WORKOUT)
            addAction(ACTION_START_CARDIO)
            addAction(ACTION_FINISH_CARDIO)
            addAction(ACTION_RATE_SET)
            addAction(ACTION_SKIP_RATING)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        isWorkoutActionsReceiverRegistered = true
    }

    private fun unregisterWorkoutActionsReceiver() {
        if (!isWorkoutActionsReceiverRegistered) return
        workoutActionsReceiver?.let {
            try { context.unregisterReceiver(it) } catch (_: Exception) {}
        }
        workoutActionsReceiver = null
        isWorkoutActionsReceiverRegistered = false
    }

    private fun ensureServiceStarted() {
        // A fresh/resumed workout is not in the finishing state.
        isFinishing = false
        if (isServiceStarted) return
        if (!_state.value.workoutNotificationEnabled) return
        WorkoutForegroundService.start(context)
        isServiceStarted = true
    }

    private fun stopServiceAndClearNotification() {
        WorkoutNotificationBus.clear()
        if (isServiceStarted) {
            WorkoutForegroundService.stop(context)
            isServiceStarted = false
        }
    }

    private suspend fun persistExerciseOrderAndIds() = persistOrderMutex.withLock {
        val workoutId = _state.value.workoutId ?: return@withLock
        // Snapshot the list inside the lock so we don't race with concurrent state mutations.
        val snapshot = _state.value.workoutExercises
        snapshot.forEachIndexed { idx, ex ->
            repository.updateWorkoutExercise(
                WorkoutExercise(
                    id = ex.workoutExerciseId,
                    workoutId = workoutId,
                    exerciseId = ex.exerciseId,
                    orderIndex = idx
                )
            )
        }
    }

    private fun findNextUncompletedSet(): Pair<WorkoutExerciseUi, SetUi>? {
        for (ex in _state.value.workoutExercises) {
            for (set in ex.sets) {
                if (!set.isCompleted) return ex to set
            }
        }
        return null
    }

    private fun completeCurrentSetFromNotification() {
        val next = findNextUncompletedSet() ?: return
        val [ex, set] = next
        val setIndex = ex.sets.indexOf(set)
        if (setIndex >= 0) {
            // Same rule as the in-app prompt after ticking a set.
            val askRpe = _state.value.rpeTrackingEnabled && set.rpe == null &&
                set.setType != SetType.WARM_UP && ex.muscleGroup != MuscleGroup.CARDIO
            pendingRatingSetKey = if (askRpe) set.uiKey else null
            logSetInternal(ex.workoutExerciseId, setIndex)
        }
    }

    private fun rateSetFromNotification(rpe: Int) {
        val key = pendingRatingSetKey ?: return
        pendingRatingSetKey = null
        if (rpe in 1..10) {
            for (ex in _state.value.workoutExercises) {
                val index = ex.sets.indexOfFirst { it.uiKey == key }
                if (index >= 0) {
                    updateSetRpe(ex.workoutExerciseId, index, rpe.toFloat())
                    break
                }
            }
        }
        // Back to the rest bar even when nothing above changed the state.
        publishNotificationState()
    }

    /** The set still waiting for its RPE, or null once it's rated, gone, or nothing is waiting. */
    private fun pendingRatingSet(s: ActiveWorkoutState): Pair<WorkoutExerciseUi, SetUi>? {
        val key = pendingRatingSetKey ?: return null
        for (ex in s.workoutExercises) {
            val set = ex.sets.firstOrNull { it.uiKey == key } ?: continue
            // Not saved yet (logSet still running): keep waiting, show the usual state meanwhile.
            if (!set.isCompleted) return null
            // Rated in the app instead.
            if (set.rpe != null) break
            return ex to set
        }
        pendingRatingSetKey = null
        return null
    }

    private fun publishNotificationState() {
        val s = _state.value
        if (s.workoutId == null || s.isViewMode || s.isFinished || isFinishing) return
        val name = s.workoutName?.takeIf { it.isNotBlank() } ?: context.getString(R.string.workout_default_name)
        val base = baseNotificationState(s, name)
        val rating = pendingRatingSet(s)
        WorkoutNotificationBus.publish(
            if (rating == null) base else {
                val [ex, set] = rating
                WorkoutNotificationState.RateSet(
                    workoutName = name,
                    workoutStartTime = s.startTime,
                    exerciseName = ex.exerciseName,
                    setNumber = set.setNumber,
                    weightKg = set.weight,
                    reps = set.reps,
                    then = base,
                    weightUnit = s.weightUnit
                )
            }
        )
    }

    private fun baseNotificationState(s: ActiveWorkoutState, name: String): WorkoutNotificationState {
        s.cardioTimer?.let { timer ->
            for (ex in s.workoutExercises) {
                val set = ex.sets.firstOrNull { it.setId == timer.setId } ?: continue
                return WorkoutNotificationState.CardioRunning(
                    workoutName = name,
                    workoutStartTime = s.startTime,
                    exerciseName = ex.exerciseName,
                    setNumber = set.setNumber,
                    level = set.weight,
                    weightUnit = s.weightUnit
                )
            }
        }
        if (s.isTimerRunning && s.timerRemainingSeconds > 0) {
            val next = findNextUncompletedSet()
            val notif = if (next != null) {
                val [ex, set] = next
                WorkoutNotificationState.Resting(
                    workoutName = name,
                    workoutStartTime = s.startTime,
                    nextExerciseName = ex.exerciseName,
                    nextSetNumber = set.setNumber,
                    nextWeightKg = set.weight,
                    nextReps = set.reps,
                    adjustmentSeconds = s.timerAdjustmentSeconds,
                    weightUnit = s.weightUnit,
                    nextIsCardio = ex.muscleGroup == MuscleGroup.CARDIO
                )
            } else {
                WorkoutNotificationState.AllDone(name, s.startTime, s.weightUnit)
            }
            return notif
        }

        val next = findNextUncompletedSet()
        return when {
            next != null -> {
                val [ex, set] = next
                WorkoutNotificationState.SetReady(
                    workoutName = name,
                    workoutStartTime = s.startTime,
                    exerciseName = ex.exerciseName,
                    setNumber = set.setNumber,
                    totalSetsInExercise = ex.sets.size,
                    weightKg = set.weight,
                    reps = set.reps,
                    weightUnit = s.weightUnit,
                    isCardio = ex.muscleGroup == MuscleGroup.CARDIO
                )
            }
            s.workoutExercises.isEmpty() -> WorkoutNotificationState.WaitingForExercises(name, s.startTime, s.weightUnit)
            else -> WorkoutNotificationState.AllDone(name, s.startTime, s.weightUnit)
        }
    }

    fun adjustTimer(seconds: Int) {
        RestTimer.adjust(context, seconds)
    }

    init {
        viewModelScope.launch {
            settingsRepository.settingsFlow.collect { settings ->
                _state.update {
                    it.copy(
                        restTimerSeconds = settings.defaultRestSeconds,
                        lastSetRestSeconds = settings.lastSetRestSeconds,
                        timerAdjustmentSeconds = settings.timerAdjustmentSeconds,
                        keepScreenOn = settings.keepScreenOn,
                        notificationSoundUri = settings.notificationSoundUri,
                        rpeTrackingEnabled = settings.rpeTrackingEnabled,
                        weightUnit = settings.weightUnit,
                        workoutNotificationEnabled = settings.workoutNotificationEnabled
                    )
                }
            }
        }
        viewModelScope.launch {
            // The rest timer outlives this screen; mirror it so a reopened workout shows a rest
            // that kept running in the meantime. Only this workout's rest, never another one's.
            combine(RestTimer.state, _state.map { it.workoutId }.distinctUntilChanged()) { rest, workoutId ->
                rest?.takeIf { workoutId != null && it.workoutId == workoutId }
            }.collect { rest ->
                _state.update {
                    it.copy(
                        activeTimerSetId = rest?.setId,
                        timerRemainingSeconds = rest?.remainingSeconds ?: 0,
                        timerTotalSeconds = rest?.totalSeconds ?: it.timerTotalSeconds,
                        isTimerRunning = rest != null
                    )
                }
            }
        }
        viewModelScope.launch {
            // Like the rest timer, a timed cardio set keeps running without this screen.
            combine(CardioTimer.state, _state.map { it.workoutId }.distinctUntilChanged()) { cardio, workoutId ->
                cardio?.takeIf { workoutId != null && it.workoutId == workoutId }
            }.collect { cardio -> _state.update { it.copy(cardioTimer = cardio) } }
        }
        viewModelScope.launch {
            _state.collect { publishNotificationState() }
        }
        viewModelScope.launch {
            // This screen can sit in a tab's saved back stack while its workout is deleted
            // elsewhere (Settings → Import replaces every workout). Any later write then failed
            // the workout's foreign key and crashed the app, so close the screen instead.
            _state.map { it.workoutId }.distinctUntilChanged().collectLatest { id ->
                if (id == null) return@collectLatest
                val deleted = repository.observeWorkout(id).map { it == null }.firstOrNull { it } == true
                if (deleted && !isCancelling) onWorkoutDeletedElsewhere(id)
            }
        }
    }

    private fun onWorkoutDeletedElsewhere(workoutId: Long) {
        RestTimer.cancelFor(workoutId)
        CardioTimer.cancelFor(workoutId)
        stopServiceAndClearNotification()
        unregisterWorkoutActionsReceiver()
        loadedWorkoutId = null
        _state.update {
            it.copy(workoutId = null, workoutExercises = emptyList(), workoutDeleted = true)
        }
    }

    override fun onCleared() {
        // Left the screen mid-edit without saving: undo it. viewModelScope is already canceled.
        historyEditSnapshot?.let { snapshot ->
            historyEditSnapshot = null
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { repository.restoreWorkout(snapshot) }
        }
        unregisterWorkoutActionsReceiver()
        // Leaving the screen doesn't end the workout (it stays ongoing and resumable): the rest
        // timer keeps running and the notification stays up, minus the set/finish actions that
        // need this screen, until the workout is reopened.
        if (isServiceStarted) WorkoutNotificationBus.detach()
    }

    // The screen re-runs its load effect every time it re-enters composition (e.g. back from the
    // exercise picker). Reloading then races addExercises(): the DB read can pick up the freshly
    // inserted rows before addExercises() appends them again, duplicating LazyColumn keys.
    private var loadedWorkoutId: Long? = null

    fun loadWorkout(workoutId: Long) {
        if (loadedWorkoutId == workoutId) return
        loadedWorkoutId = workoutId
        viewModelScope.launch {
            _state.update { it.copy(workoutId = workoutId) }
            val workout = repository.getWorkoutById(workoutId)
            if (workout != null) {
                _state.update {
                    it.copy(
                        workoutName = workout.workoutName ?: workout.routineName,
                        startTime = workout.startTime,
                        sourceRoutineId = workout.routineId
                    )
                }
            }
            loadWorkoutExercises(workoutId, isOngoing = true)
            ensureWorkoutActionsReceiverRegistered()
            ensureServiceStarted()
        }
    }

    private var isInitializingWorkout = false
    private var pendingRoutineId: Long? = null

    fun startNewWorkoutIfNeeded() {
        if (_state.value.workoutId != null || isInitializingWorkout) return
        isInitializingWorkout = true
        viewModelScope.launch {
            val existingOngoing = repository.getOngoingWorkout()
            if (existingOngoing != null) {
                pendingRoutineId = null
                _state.update { it.copy(showExistingWorkoutDialog = true) }
                isInitializingWorkout = false
                return@launch
            }

            val calendar = java.util.Calendar.getInstance()
            val hour = calendar.get(java.util.Calendar.HOUR_OF_DAY)
            val defaultName = context.getString(
                when (hour) {
                    in 5..11 -> R.string.workout_name_morning
                    in 12..16 -> R.string.workout_name_afternoon
                    else -> R.string.workout_name_evening
                }
            )
            val startTime = System.currentTimeMillis()
            val workoutId = repository.startWorkout(null, null, defaultName)
            _state.update { it.copy(workoutId = workoutId, workoutName = defaultName, startTime = startTime) }
            ensureWorkoutActionsReceiverRegistered()
            ensureServiceStarted()
            isInitializingWorkout = false
        }
    }

    fun resumeExistingWorkout() {
        viewModelScope.launch {
            val existing = repository.getOngoingWorkout() ?: return@launch
            _state.update { it.copy(showExistingWorkoutDialog = false) }
            loadWorkout(existing.id)
        }
    }

    fun discardExistingAndStartNew() {
        viewModelScope.launch {
            val existing = repository.getOngoingWorkout()
            if (existing != null) {
                RestTimer.cancelFor(existing.id)
                CardioTimer.cancelFor(existing.id)
                repository.deleteWorkout(existing)
            }
            _state.update { it.copy(showExistingWorkoutDialog = false) }
            val routineId = pendingRoutineId
            pendingRoutineId = null
            if (routineId != null) {
                startWorkoutFromRoutine(routineId)
            } else {
                startNewWorkoutIfNeeded()
            }
        }
    }

    fun startWorkoutFromRoutine(routineId: Long) {
        if (_state.value.workoutId != null || isInitializingWorkout) return
        isInitializingWorkout = true
        viewModelScope.launch {
            val existingOngoing = repository.getOngoingWorkout()
            if (existingOngoing != null) {
                pendingRoutineId = routineId
                _state.update { it.copy(showExistingWorkoutDialog = true) }
                isInitializingWorkout = false
                return@launch
            }
            val full = repository.getRoutineWithExercisesAndSets(routineId)
            val routine = full?.routine
            val routineExercises = full?.exercises ?: emptyList()
            val routineSets = full?.sets ?: emptyMap()
            val routineName = routine?.name ?: context.getString(R.string.workout_default_name)
            val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            val workoutName = context.getString(
                when (hour) {
                    in 5..11 -> R.string.routine_workout_name_morning
                    in 12..16 -> R.string.routine_workout_name_afternoon
                    else -> R.string.routine_workout_name_evening
                },
                routineName
            )
            val startTime = System.currentTimeMillis()
            val workoutId = repository.startWorkout(routineId, routineName, workoutName)

            val uiExercises = mutableListOf<WorkoutExerciseUi>()
            for (re in routineExercises) {
                val exercise = repository.getExerciseById(re.exerciseId)
                val previousSets = repository.getPreviousSessionSets(re.exerciseId)
                    .map { PreviousSetInfo(it.weightKg, it.reps, it.setType) }
                val workoutExerciseId = repository.addExerciseToWorkout(workoutId, re.exerciseId, uiExercises.size)
                val note = repository.getNote(re.exerciseId)

                val savedSets = routineSets[re.id] ?: emptyList()
                val setCount = if (savedSets.isNotEmpty()) savedSets.size else re.defaultSets

                val uiSets = List(setCount) { setIdx ->
                    val saved = savedSets.getOrNull(setIdx)
                    val weight = saved?.weight ?: re.defaultWeight
                    val reps = saved?.reps ?: re.defaultReps
                    val setType = saved?.setType ?: SetType.NORMAL
                    // Cardio keeps the routine's own rest, which is none by default.
                    val restSec = if (setIdx == setCount - 1 && exercise?.muscleGroup != MuscleGroup.CARDIO) {
                        _state.value.lastSetRestSeconds
                    } else {
                        saved?.restSeconds ?: re.restSeconds
                    }

                    val setId = repository.logSet(
                        workoutExerciseId, setIdx + 1,
                        weight, reps, null, setType,
                        restSeconds = restSec, completedAt = 0
                    )
                    SetUi(
                        setId = setId,
                        setNumber = setIdx + 1,
                        weight = weight,
                        reps = reps,
                        setType = setType,
                        restSeconds = restSec,
                        previousSetInfo = previousSets.getOrNull(setIdx)
                    )
                }
                val plannedReps = savedSets
                    .filter { it.setType.takesProgressionSuggestion() }
                    .maxByOrNull { it.weight }?.reps ?: re.defaultReps
                val suggestion = progressionSuggestionFor(
                    exercise, routineId, re.repMin, re.repMax, re.targetRpe, plannedReps
                )
                uiExercises.add(
                    WorkoutExerciseUi(
                        exerciseId = re.exerciseId,
                        workoutExerciseId = workoutExerciseId,
                        exerciseName = exercise?.name ?: context.getString(R.string.unknown_exercise),
                        muscleGroup = exercise?.muscleGroup ?: MuscleGroup.OTHER,
                        equipment = exercise?.equipment ?: Equipment.NONE,
                        type = exercise?.type ?: ExerciseType.ISOLATION,
                        noteText = note?.noteText ?: "",
                        sets = prefillSuggestion(workoutExerciseId, uiSets, suggestion),
                        previousSets = previousSets,
                        suggestion = suggestion,
                        repMin = re.repMin,
                        repMax = re.repMax,
                        targetRpe = re.targetRpe
                    )
                )
            }

            _state.update {
                it.copy(
                    workoutId = workoutId,
                    workoutName = workoutName,
                    workoutExercises = uiExercises,
                    startTime = startTime,
                    sourceRoutineId = routineId
                )
            }
            ensureWorkoutActionsReceiverRegistered()
            ensureServiceStarted()
            isInitializingWorkout = false
        }
    }

    fun updateWorkoutName(name: String) {
        _state.update { it.copy(workoutName = name) }
    }

    private suspend fun loadWorkoutExercises(workoutId: Long, isOngoing: Boolean = false) {
        val details = repository.getWorkoutWithDetails(workoutId)
        if (details != null) {
            // A resumed workout shows the suggestion again (without refilling the sets, which may
            // already hold the user's own numbers) and keeps the routine's progression targets.
            val routineId = if (isOngoing) details.workout.routineId else null
            val routineTargets = routineId
                ?.let { repository.getRoutineWithExercisesAndSets(it)?.exercises }
                ?.distinctBy { it.exerciseId }
                ?.associateBy { it.exerciseId }
                ?: emptyMap()
            val exercisesUi = details.exercises.map { exerciseWithSets ->
                val exercise = repository.getExerciseById(exerciseWithSets.workoutExercise.exerciseId)
                val routineTarget = routineTargets[exerciseWithSets.workoutExercise.exerciseId]
                val suggestion = if (isOngoing) {
                    progressionSuggestionFor(
                        exercise, routineId,
                        routineTarget?.repMin, routineTarget?.repMax, routineTarget?.targetRpe
                    )
                } else null
                val previousSets = repository.getPreviousSessionSets(
                    exerciseWithSets.workoutExercise.exerciseId
                ).map { PreviousSetInfo(it.weightKg, it.reps, it.setType) }

                val note = repository.getNote(exerciseWithSets.workoutExercise.exerciseId)

                val setsToShow = if (isOngoing) {
                    exerciseWithSets.sets
                } else {
                    exerciseWithSets.sets.filter { it.completedAt > 0 }
                }

                WorkoutExerciseUi(
                    exerciseId = exerciseWithSets.workoutExercise.exerciseId,
                    workoutExerciseId = exerciseWithSets.workoutExercise.id,
                    exerciseName = exercise?.name ?: context.getString(R.string.unknown_exercise),
                    muscleGroup = exercise?.muscleGroup ?: MuscleGroup.OTHER,
                    equipment = exercise?.equipment ?: Equipment.NONE,
                    type = exercise?.type ?: ExerciseType.ISOLATION,
                    noteText = note?.noteText ?: "",
                    sets = setsToShow.map { set ->
                        val prevInfo = previousSets.getOrNull(set.setNumber - 1)
                        SetUi(
                            setId = set.id,
                            setNumber = set.setNumber,
                            weight = set.weightKg,
                            reps = set.reps,
                            rpe = set.rpe,
                            setType = set.setType,
                            isCompleted = set.completedAt > 0,
                            completedAt = set.completedAt,
                            restSeconds = set.restSeconds,
                            previousSetInfo = prevInfo
                        )
                    },
                    previousSets = previousSets,
                    suggestion = suggestion,
                    repMin = routineTarget?.repMin,
                    repMax = routineTarget?.repMax,
                    targetRpe = routineTarget?.targetRpe
                )
            }
            _state.update { it.copy(workoutExercises = exercisesUi) }
        }
    }

    fun addExercise(exerciseId: Long) {
        viewModelScope.launch {
            val workoutId = _state.value.workoutId ?: return@launch
            val orderIndex = _state.value.workoutExercises.size
            val workoutExerciseId = repository.addExerciseToWorkout(workoutId, exerciseId, orderIndex)
            val exercise = repository.getExerciseById(exerciseId)
            val previousSets = repository.getPreviousSessionSets(exerciseId)
                .map { PreviousSetInfo(it.weightKg, it.reps, it.setType) }
            val defaultRest = defaultRestFor(exercise?.muscleGroup, isLastSet = false)
            val lastSetRest = defaultRestFor(exercise?.muscleGroup, isLastSet = true)
            val note = repository.getNote(exerciseId)

            val setCount = if (previousSets.isNotEmpty()) previousSets.size else 1
            val uiSets = mutableListOf<SetUi>()
            for (setIdx in 0 until setCount) {
                val rest = if (setIdx == setCount - 1) lastSetRest else defaultRest
                val setType = previousSets.getOrNull(setIdx)?.setType ?: SetType.NORMAL
                val setId = repository.logSet(
                    workoutExerciseId, setIdx + 1,
                    previousSets.getOrNull(setIdx)?.weight ?: 0f,
                    previousSets.getOrNull(setIdx)?.reps ?: 0,
                    null, setType, restSeconds = rest, completedAt = 0
                )
                uiSets.add(
                    SetUi(
                        setId = setId,
                        setNumber = setIdx + 1,
                        weight = previousSets.getOrNull(setIdx)?.weight ?: 0f,
                        reps = previousSets.getOrNull(setIdx)?.reps ?: 0,
                        setType = setType,
                        restSeconds = rest,
                        previousSetInfo = previousSets.getOrNull(setIdx)
                    )
                )
            }

            val suggestion = progressionSuggestionFor(exercise, _state.value.sourceRoutineId)
            val newExercise = WorkoutExerciseUi(
                exerciseId = exerciseId,
                workoutExerciseId = workoutExerciseId,
                exerciseName = exercise?.name ?: context.getString(R.string.unknown_exercise),
                muscleGroup = exercise?.muscleGroup ?: MuscleGroup.OTHER,
                equipment = exercise?.equipment ?: Equipment.NONE,
                type = exercise?.type ?: ExerciseType.ISOLATION,
                noteText = note?.noteText ?: "",
                sets = prefillSuggestion(workoutExerciseId, uiSets, suggestion),
                previousSets = previousSets,
                suggestion = suggestion
            )
            _state.update {
                it.copy(
                    workoutExercises = (it.workoutExercises + newExercise).distinctBy { e -> e.workoutExerciseId }
                )
            }
            persistExerciseOrderAndIds()
        }
    }

    fun addExercises(exerciseIds: List<Long>) {
        viewModelScope.launch {
            val workoutId = _state.value.workoutId ?: return@launch
            val newExercises = mutableListOf<WorkoutExerciseUi>()
            for (exerciseId in exerciseIds) {
                val orderIndex = _state.value.workoutExercises.size + newExercises.size
                val workoutExerciseId = repository.addExerciseToWorkout(workoutId, exerciseId, orderIndex)
                val exercise = repository.getExerciseById(exerciseId)
                val previousSets = repository.getPreviousSessionSets(exerciseId)
                    .map { PreviousSetInfo(it.weightKg, it.reps, it.setType) }
                val note = repository.getNote(exerciseId)
                val defaultRest = defaultRestFor(exercise?.muscleGroup, isLastSet = false)
                val lastSetRest = defaultRestFor(exercise?.muscleGroup, isLastSet = true)

                val setCount = if (previousSets.isNotEmpty()) previousSets.size else 1
                val uiSets = mutableListOf<SetUi>()
                for (setIdx in 0 until setCount) {
                    val rest = if (setIdx == setCount - 1) lastSetRest else defaultRest
                    val setType = previousSets.getOrNull(setIdx)?.setType ?: SetType.NORMAL
                    val setId = repository.logSet(
                        workoutExerciseId, setIdx + 1,
                        previousSets.getOrNull(setIdx)?.weight ?: 0f,
                        previousSets.getOrNull(setIdx)?.reps ?: 0,
                        null, setType, restSeconds = rest, completedAt = 0
                    )
                    uiSets.add(
                        SetUi(
                            setId = setId,
                            setNumber = setIdx + 1,
                            weight = previousSets.getOrNull(setIdx)?.weight ?: 0f,
                            reps = previousSets.getOrNull(setIdx)?.reps ?: 0,
                            setType = setType,
                            restSeconds = rest,
                            previousSetInfo = previousSets.getOrNull(setIdx)
                        )
                    )
                }

                val suggestion = progressionSuggestionFor(exercise, _state.value.sourceRoutineId)
                newExercises.add(
                    WorkoutExerciseUi(
                        exerciseId = exerciseId,
                        workoutExerciseId = workoutExerciseId,
                        exerciseName = exercise?.name ?: context.getString(R.string.unknown_exercise),
                        muscleGroup = exercise?.muscleGroup ?: MuscleGroup.OTHER,
                        equipment = exercise?.equipment ?: Equipment.NONE,
                        type = exercise?.type ?: ExerciseType.ISOLATION,
                        noteText = note?.noteText ?: "",
                        sets = prefillSuggestion(workoutExerciseId, uiSets, suggestion),
                        previousSets = previousSets,
                        suggestion = suggestion
                    )
                )
            }
            _state.update {
                it.copy(
                    workoutExercises = (it.workoutExercises + newExercises).distinctBy { e -> e.workoutExerciseId }
                )
            }
            persistExerciseOrderAndIds()
        }
    }

    fun removeExercise(workoutExerciseId: Long) {
        viewModelScope.launch {
            _state.value.workoutExercises.find { it.workoutExerciseId == workoutExerciseId }
                ?.let { ex -> cancelCardioTimerFor(ex.sets.map { it.setId }) }
            repository.removeExerciseFromWorkout(workoutExerciseId)
            _state.update {
                it.copy(
                    workoutExercises = it.workoutExercises.filter { e -> e.workoutExerciseId != workoutExerciseId }
                )
            }
            persistExerciseOrderAndIds()
        }
    }

    fun reorderExercise(fromIndex: Int, toIndex: Int) {
        val exercises = _state.value.workoutExercises.toMutableList()
        if (fromIndex !in exercises.indices || toIndex !in exercises.indices) return
        val item = exercises.removeAt(fromIndex)
        exercises.add(toIndex, item)
        _state.update { it.copy(workoutExercises = exercises) }
        viewModelScope.launch { persistExerciseOrderAndIds() }
    }

    fun addSet(workoutExerciseId: Long) {
        viewModelScope.launch {
            val exerciseIndex = _state.value.workoutExercises.indexOfFirst { it.workoutExerciseId == workoutExerciseId }
            if (exerciseIndex == -1) return@launch

            val exercise = _state.value.workoutExercises[exerciseIndex]
            val lastSet = exercise.sets.lastOrNull()
            val newSetNumber = (lastSet?.setNumber ?: 0) + 1
            val defaultRest = defaultRestFor(exercise.muscleGroup, isLastSet = false)
            val lastSetRest = defaultRestFor(exercise.muscleGroup, isLastSet = true)

            val prevInfo = exercise.previousSets.getOrNull(newSetNumber - 1)

            val setId = repository.logSet(
                workoutExerciseId, newSetNumber,
                lastSet?.weight ?: 0f, lastSet?.reps ?: 0, null, lastSet?.setType ?: SetType.NORMAL,
                restSeconds = lastSetRest, completedAt = 0
            )

            val updatedSets = exercise.sets.toMutableList()
            if (updatedSets.isNotEmpty()) {
                val idx = updatedSets.lastIndex
                val demoted = updatedSets[idx].copy(restSeconds = defaultRest)
                updatedSets[idx] = demoted
                persistSet(workoutExerciseId, demoted)
            }

            val newSet = SetUi(
                setId = setId,
                setNumber = newSetNumber,
                weight = lastSet?.weight ?: 0f,
                reps = lastSet?.reps ?: 0,
                setType = lastSet?.setType ?: SetType.NORMAL,
                restSeconds = lastSetRest,
                previousSetInfo = prevInfo
            )

            updatedSets.add(newSet)
            val updatedExercises = _state.value.workoutExercises.toMutableList()
            updatedExercises[exerciseIndex] = exercise.copy(sets = updatedSets)
            _state.update { it.copy(workoutExercises = updatedExercises) }
        }
    }

    fun addWarmUpSets(workoutExerciseId: Long, warmUpSets: List<WarmUpSetSpec>) {
        viewModelScope.launch {
            val exerciseIndex = _state.value.workoutExercises.indexOfFirst { it.workoutExerciseId == workoutExerciseId }
            if (exerciseIndex == -1) return@launch

            val exercise = _state.value.workoutExercises[exerciseIndex]
            if (warmUpSets.isEmpty()) return@launch

            val defaultRest = _state.value.restTimerSeconds

            // Adding from the calculator replaces the warm-ups this exercise already has instead
            // of stacking a second batch on top of them. Completed warm-ups are work the user
            // actually did, so those stay; only the untouched ones are swapped out.
            val [existingWarmUps, workingSets] = exercise.sets.partition { it.setType == SetType.WARM_UP }
            val keptWarmUps = existingWarmUps.filter { it.isCompleted }
            for (stale in existingWarmUps.filter { !it.isCompleted }) {
                val staleId = stale.setId ?: continue
                repository.deleteSet(
                    SetLog(
                        id = staleId,
                        workoutExerciseId = workoutExerciseId,
                        setNumber = stale.setNumber,
                        weightKg = stale.weight,
                        reps = stale.reps,
                        setType = stale.setType
                    )
                )
            }

            val firstNewNumber = keptWarmUps.size + 1
            val newWarmUps = warmUpSets.mapIndexed { index, spec ->
                val setNumber = firstNewNumber + index
                val setId = repository.logSet(
                    workoutExerciseId, setNumber,
                    spec.weightKg, spec.reps, null, SetType.WARM_UP,
                    restSeconds = defaultRest, completedAt = 0
                )
                SetUi(
                    setId = setId,
                    setNumber = setNumber,
                    weight = spec.weightKg,
                    reps = spec.reps,
                    setType = SetType.WARM_UP,
                    restSeconds = defaultRest
                )
            }

            val combined = (keptWarmUps + newWarmUps + workingSets)
                .mapIndexed { idx, set -> set.copy(setNumber = idx + 1) }
            combined.forEach { persistSetNow(workoutExerciseId, it) }

            val updatedExercises = _state.value.workoutExercises.toMutableList()
            updatedExercises[exerciseIndex] = exercise.copy(sets = combined)
            _state.update { it.copy(workoutExercises = updatedExercises) }
        }
    }

    private fun persistSet(workoutExerciseId: Long, set: SetUi) {
        viewModelScope.launch { persistSetNow(workoutExerciseId, set) }
    }

    private suspend fun persistSetNow(workoutExerciseId: Long, set: SetUi) {
        val id = set.setId ?: return
        repository.updateSet(
            SetLog(
                id = id,
                workoutExerciseId = workoutExerciseId,
                setNumber = set.setNumber,
                weightKg = set.weight,
                reps = set.reps,
                rpe = set.rpe,
                setType = set.setType,
                restSeconds = set.restSeconds,
                completedAt = set.completedAt
            )
        )
    }

    fun updateSet(workoutExerciseId: Long, setIndex: Int, weight: Float, reps: Int) {
        val exerciseIndex = _state.value.workoutExercises.indexOfFirst { it.workoutExerciseId == workoutExerciseId }
        if (exerciseIndex == -1) return

        val exercise = _state.value.workoutExercises[exerciseIndex]
        if (setIndex !in exercise.sets.indices) return

        val updatedSets = exercise.sets.toMutableList()
        updatedSets[setIndex] = updatedSets[setIndex].copy(weight = weight, reps = reps)

        // Fill down weight/reps to all uncompleted sets below this one,
        // unless this is a warm-up set (its values are not meant for the working sets)
        val fillDown = updatedSets[setIndex].setType != SetType.WARM_UP
        if (fillDown) {
            for (i in (setIndex + 1)..updatedSets.lastIndex) {
                if (!updatedSets[i].isCompleted) {
                    updatedSets[i] = updatedSets[i].copy(weight = weight, reps = reps)
                }
            }
        }

        val updatedExercises = _state.value.workoutExercises.toMutableList()
        updatedExercises[exerciseIndex] = exercise.copy(sets = updatedSets)
        _state.update { it.copy(workoutExercises = updatedExercises) }

        for (i in setIndex..updatedSets.lastIndex) {
            if (i == setIndex || (fillDown && !exercise.sets[i].isCompleted)) {
                persistSet(workoutExerciseId, updatedSets[i])
            }
        }
    }

    fun updateSetRest(workoutExerciseId: Long, setIndex: Int, restSeconds: Int) {
        val exerciseIndex = _state.value.workoutExercises.indexOfFirst { it.workoutExerciseId == workoutExerciseId }
        if (exerciseIndex == -1) return

        val exercise = _state.value.workoutExercises[exerciseIndex]
        if (setIndex !in exercise.sets.indices) return

        val updatedSets = exercise.sets.toMutableList()
        updatedSets[setIndex] = updatedSets[setIndex].copy(restSeconds = restSeconds)

        // Fill down rest to uncompleted sets below, but never overwrite the last set's timer
        val lastIdx = updatedSets.lastIndex
        for (i in (setIndex + 1) until lastIdx) {
            if (!updatedSets[i].isCompleted) {
                updatedSets[i] = updatedSets[i].copy(restSeconds = restSeconds)
            }
        }

        val updatedExercises = _state.value.workoutExercises.toMutableList()
        updatedExercises[exerciseIndex] = exercise.copy(sets = updatedSets)
        _state.update { it.copy(workoutExercises = updatedExercises) }

        persistSet(workoutExerciseId, updatedSets[setIndex])
        for (i in (setIndex + 1) until lastIdx) {
            if (!exercise.sets[i].isCompleted) {
                persistSet(workoutExerciseId, updatedSets[i])
            }
        }
    }

    fun updateSetRpe(workoutExerciseId: Long, setIndex: Int, rpe: Float?) {
        val exerciseIndex = _state.value.workoutExercises.indexOfFirst { it.workoutExerciseId == workoutExerciseId }
        if (exerciseIndex == -1) return

        val exercise = _state.value.workoutExercises[exerciseIndex]
        if (setIndex !in exercise.sets.indices) return
        val updatedSet = exercise.sets[setIndex].copy(rpe = rpe)
        val updatedSets = exercise.sets.toMutableList().apply { this[setIndex] = updatedSet }

        val updatedExercises = _state.value.workoutExercises.toMutableList()
        updatedExercises[exerciseIndex] = exercise.copy(sets = updatedSets)
        _state.update { it.copy(workoutExercises = updatedExercises) }

        persistSet(workoutExerciseId, updatedSet)
    }

    fun toggleWarmUp(workoutExerciseId: Long, setIndex: Int) {
        val exerciseIndex = _state.value.workoutExercises.indexOfFirst { it.workoutExerciseId == workoutExerciseId }
        if (exerciseIndex == -1) return

        val exercise = _state.value.workoutExercises[exerciseIndex]
        if (setIndex !in exercise.sets.indices) return

        val updatedSets = exercise.sets.toMutableList()
        val current = updatedSets[setIndex]
        val toggled = current.copy(
            setType = if (current.setType == SetType.WARM_UP) SetType.NORMAL else SetType.WARM_UP
        )
        updatedSets[setIndex] = toggled

        val updatedExercises = _state.value.workoutExercises.toMutableList()
        updatedExercises[exerciseIndex] = exercise.copy(sets = updatedSets)
        _state.update { it.copy(workoutExercises = updatedExercises) }

        persistSet(workoutExerciseId, toggled)
    }

    fun logSet(workoutExerciseId: Long, setIndex: Int) {
        // Ticked in the app, which asks for this set's RPE itself: stop asking for an older one.
        pendingRatingSetKey = null
        logSetInternal(workoutExerciseId, setIndex)
    }

    private fun logSetInternal(workoutExerciseId: Long, setIndex: Int) {
        viewModelScope.launch { logSetNow(workoutExerciseId, setIndex) }
    }

    private suspend fun logSetNow(workoutExerciseId: Long, setIndex: Int, startRest: Boolean = true) {
        run {
            val exercise = _state.value.workoutExercises.find { it.workoutExerciseId == workoutExerciseId } ?: return
            val set = exercise.sets[setIndex]
            // Preserve the existing completedAt if this set was already completed; only stamp now on first completion.
            val completedAt = if (set.isCompleted && set.completedAt > 0) set.completedAt else System.currentTimeMillis()

            val resolvedSetId = if (set.setId != null) {
                repository.updateSet(
                    SetLog(
                        id = set.setId,
                        workoutExerciseId = workoutExerciseId,
                        setNumber = set.setNumber,
                        weightKg = set.weight,
                        reps = set.reps,
                        rpe = set.rpe,
                        setType = set.setType,
                        restSeconds = set.restSeconds,
                        completedAt = completedAt
                    )
                )
                set.setId
            } else {
                repository.logSet(
                    workoutExerciseId, set.setNumber, set.weight, set.reps, set.rpe, set.setType,
                    restSeconds = set.restSeconds, completedAt = completedAt
                )
            }

            val updatedSets = exercise.sets.toMutableList()
            updatedSets[setIndex] = set.copy(
                setId = resolvedSetId,
                isCompleted = true,
                completedAt = completedAt
            )
            val updatedExercises = _state.value.workoutExercises.toMutableList()
            val exerciseIndex = updatedExercises.indexOfFirst { it.workoutExerciseId == workoutExerciseId }
            updatedExercises[exerciseIndex] = exercise.copy(sets = updatedSets)
            _state.update { it.copy(workoutExercises = updatedExercises) }
            if (startRest) startRestTimer(resolvedSetId, set.restSeconds)
        }
    }

    /** Rest for a new set. Cardio sets don't rest by default: a rest timer after a bike ride is noise. */
    private fun defaultRestFor(muscleGroup: MuscleGroup?, isLastSet: Boolean): Int = when {
        muscleGroup == MuscleGroup.CARDIO -> 0
        isLastSet -> _state.value.lastSetRestSeconds
        else -> _state.value.restTimerSeconds
    }

    // --- Timed cardio sets ---

    private fun timedCardioHere(): CardioTimerState? =
        CardioTimer.state.value?.takeIf { it.workoutId == _state.value.workoutId }

    /** Starts timing a cardio set, counting down from its duration. One at a time. */
    fun startCardioSet(workoutExerciseId: Long, setIndex: Int) {
        val workoutId = _state.value.workoutId ?: return
        val set = _state.value.workoutExercises
            .find { it.workoutExerciseId == workoutExerciseId }?.sets?.getOrNull(setIndex) ?: return
        val setId = set.setId ?: return
        if (set.isCompleted || timedCardioHere() != null) return
        // Starting the next set ends the rest before it.
        cancelRestTimer()
        CardioTimer.start(context, workoutId, setId, set.reps, _state.value.notificationSoundUri)
    }

    private fun startNextCardioSetFromNotification() {
        val [ex, set] = findNextUncompletedSet() ?: return
        if (ex.muscleGroup != MuscleGroup.CARDIO) return
        startCardioSet(ex.workoutExerciseId, ex.sets.indexOf(set))
    }

    fun pauseCardioSet() = CardioTimer.pause()

    fun resumeCardioSet() = CardioTimer.resume(context)

    /** Logs the timed cardio set with the time it actually ran, then rests if it has rest. */
    fun finishCardioSet() {
        viewModelScope.launch { completeTimedCardioSet(startRest = true) }
    }

    private suspend fun completeTimedCardioSet(startRest: Boolean) {
        val timed = timedCardioHere() ?: return
        val elapsed = CardioTimer.stop() ?: return
        val exercise = _state.value.workoutExercises
            .find { ex -> ex.sets.any { it.setId == timed.setId } } ?: return
        val setIndex = exercise.sets.indexOfFirst { it.setId == timed.setId }
        // Only this set takes the time done; the sets after it keep their planned duration.
        _state.update { s ->
            s.copy(workoutExercises = s.workoutExercises.map { ex ->
                if (ex.workoutExerciseId != exercise.workoutExerciseId) ex
                else ex.copy(sets = ex.sets.mapIndexed { i, set -> if (i == setIndex) set.copy(reps = elapsed) else set })
            })
        }
        logSetNow(exercise.workoutExerciseId, setIndex, startRest)
    }

    /** Stops timing when the set being timed is among [setIds] (deleted, or its exercise removed). */
    private fun cancelCardioTimerFor(setIds: Collection<Long?>) {
        val timed = timedCardioHere() ?: return
        if (timed.setId in setIds) CardioTimer.cancel()
    }

    /**
     * Deletes the set whose row has [setUiKey]. Found by key rather than position: a swipe's
     * position can be stale by the time it lands (a repeated drag-stop, or a second swipe while
     * the first delete is still running), which deleted the wrong set or crashed. A set that is
     * already gone is ignored. Deletes run one at a time, each against the latest state.
     */
    fun deleteSet(workoutExerciseId: Long, setUiKey: Long) {
        viewModelScope.launch {
            setDeleteMutex.withLock { deleteSetLocked(workoutExerciseId, setUiKey) }
        }
    }

    private suspend fun deleteSetLocked(workoutExerciseId: Long, setUiKey: Long) {
        val exercise = _state.value.workoutExercises.find { it.workoutExerciseId == workoutExerciseId } ?: return
        val setIndex = exercise.sets.indexOfFirst { it.uiKey == setUiKey }
        if (setIndex == -1) return
        val set = exercise.sets[setIndex]
        cancelCardioTimerFor(listOf(set.setId))

        val wasLastSet = setIndex == exercise.sets.lastIndex
        val updatedSets = exercise.sets.toMutableList()
        updatedSets.removeAt(setIndex)

        val renumberedSets = updatedSets.mapIndexed { idx, s ->
            s.copy(
                setNumber = idx + 1,
                previousSetInfo = exercise.previousSets.getOrNull(idx)
            )
        }.toMutableList()
        if (wasLastSet && renumberedSets.isNotEmpty()) {
            val lastIdx = renumberedSets.lastIndex
            renumberedSets[lastIdx] = renumberedSets[lastIdx].copy(
                restSeconds = defaultRestFor(exercise.muscleGroup, isLastSet = true)
            )
        }

        // Update the screen before the database work, so the next delete (and any row still
        // showing this set) sees the set gone straight away.
        _state.update { state ->
            state.copy(workoutExercises = state.workoutExercises.map {
                if (it.workoutExerciseId == workoutExerciseId) it.copy(sets = renumberedSets) else it
            })
        }

        if (set.setId != null) {
            repository.deleteSet(
                SetLog(
                    id = set.setId,
                    workoutExerciseId = workoutExerciseId,
                    setNumber = set.setNumber,
                    weightKg = set.weight,
                    reps = set.reps,
                    setType = set.setType
                )
            )
        }

        // Write the new numbering back. Without this the DB keeps the pre-delete numbers
        // (1, 3, 4), which resurface when the workout is reloaded, misalign the
        // previous-session hints (looked up by setNumber) and carry the gaps into exports.
        // Every set is rewritten rather than just the shifted tail: the last set's rest time
        // may also have changed, and a handful of rows is not worth the bookkeeping.
        renumberedSets.forEach { persistSetNow(workoutExerciseId, it) }
    }

    fun startRestTimer(setId: Long?, durationSeconds: Int) {
        val workoutId = _state.value.workoutId ?: return
        // No rest (cardio's default): nothing to count down, and no alert a second later.
        if (durationSeconds <= 0) {
            cancelRestTimer()
            return
        }
        RestTimer.start(context, workoutId, setId, durationSeconds, _state.value.notificationSoundUri)
    }

    fun cancelRestTimer() {
        RestTimer.cancelFor(_state.value.workoutId)
    }

    /** The workout is ending: stop its rest and any cardio set being timed. */
    private fun cancelTimers() {
        cancelRestTimer()
        CardioTimer.cancelFor(_state.value.workoutId)
    }

    fun skipRestTimer() {
        cancelRestTimer()
    }

    fun finishWorkout() {
        // A cardio set still being timed counts as done with the time it ran.
        if (timedCardioHere() != null) {
            viewModelScope.launch {
                completeTimedCardioSet(startRest = false)
                askToFinishWorkout()
            }
        } else {
            askToFinishWorkout()
        }
    }

    private fun askToFinishWorkout() {
        val uncompletedCount = _state.value.workoutExercises
            .flatMap { it.sets }
            .count { !it.isCompleted }

        if (uncompletedCount > 0) {
            _state.update { it.copy(showFinishDialog = true, uncompletedSetsCount = uncompletedCount) }
        } else {
            proceedToRoutineSaveOrFinish()
        }
    }

    fun markUncompletedAsDone() {
        viewModelScope.launch {
            val workoutId = _state.value.workoutId ?: return@launch
            // Mark finishing up front: marking every set complete below produces an "all done" state
            // that the notification collector would otherwise publish before we get to clear it.
            isFinishing = true
            val now = System.currentTimeMillis()

            val updatedExercises = _state.value.workoutExercises.map { exercise ->
                val updatedSets = exercise.sets.map { set ->
                    if (!set.isCompleted && set.setId != null) {
                        repository.updateSet(
                            SetLog(
                                id = set.setId,
                                workoutExerciseId = exercise.workoutExerciseId,
                                setNumber = set.setNumber,
                                weightKg = set.weight,
                                reps = set.reps,
                                rpe = set.rpe,
                                setType = set.setType,
                                restSeconds = set.restSeconds,
                                completedAt = now
                            )
                        )
                        set.copy(isCompleted = true, completedAt = now)
                    } else set
                }
                exercise.copy(sets = updatedSets)
            }
            _state.update { it.copy(workoutExercises = updatedExercises) }

            proceedToRoutineSaveOrFinish()
        }
    }

    fun discardUncompletedSets() {
        viewModelScope.launch {
            val workoutId = _state.value.workoutId ?: return@launch
            isFinishing = true

            for (exercise in _state.value.workoutExercises) {
                for (set in exercise.sets) {
                    if (!set.isCompleted && set.setId != null) {
                        repository.deleteSet(
                            SetLog(
                                id = set.setId,
                                workoutExerciseId = exercise.workoutExerciseId,
                                setNumber = set.setNumber,
                                weightKg = set.weight,
                                reps = set.reps,
                                setType = set.setType
                            )
                        )
                    }
                }
            }

            // Drop any exercises that ended up with no completed sets so they don't linger
            // in history or the saved workout detail.
            repository.removeEmptyWorkoutExercises(workoutId)
            _state.update { state ->
                state.copy(
                    workoutExercises = state.workoutExercises.filter { ex ->
                        ex.sets.any { it.isCompleted }
                    }
                )
            }

            proceedToRoutineSaveOrFinish()
        }
    }

    fun dismissFinishDialog() {
        _state.update { it.copy(showFinishDialog = false, uncompletedSetsCount = 0) }
    }

    private fun proceedToRoutineSaveOrFinish() {
        // The user has committed to finishing, so the active session is over: stop the rest timer
        // and clear the ongoing-workout notification now. This is reached from every finish path
        // (discard, mark-done, empty, clean finish); doing it here ensures the notification clears
        // even when a routine-save dialog is shown next. doFinishWorkout() repeats this idempotently.
        // isFinishing keeps the _state collector from re-publishing the notification while that
        // dialog is open (a non-routine/empty workout doesn't set isFinished until doFinishWorkout).
        isFinishing = true
        cancelTimers()
        stopServiceAndClearNotification()
        viewModelScope.launch {
            val sourceRoutineId = _state.value.sourceRoutineId
            val workoutExercises = _state.value.workoutExercises
            if (workoutExercises.isEmpty()) {
                doFinishWorkout()
                return@launch
            }

            val routineFull = sourceRoutineId?.let { repository.getRoutineWithExercisesAndSets(it) }
            val sourceRoutineExists = routineFull != null

            var hasStructuralChanges = false
            var hasValueChanges = false
            if (routineFull != null) {
                val routineExerciseIds = routineFull.exercises.map { it.exerciseId }
                val workoutExerciseIds = workoutExercises.map { it.exerciseId }
                hasStructuralChanges = routineExerciseIds != workoutExerciseIds
                if (!hasStructuralChanges) {
                    outer@ for ([idx, we] in workoutExercises.withIndex()) {
                        val re = routineFull.exercises[idx]
                        val routineSets = routineFull.sets[re.id] ?: emptyList()
                        if (routineSets.size != we.sets.size) {
                            hasValueChanges = true
                            break
                        }
                        for ([sIdx, ws] in we.sets.withIndex()) {
                            val rs = routineSets[sIdx]
                            if (rs.weight != ws.weight || rs.reps != ws.reps || rs.setType != ws.setType) {
                                hasValueChanges = true
                                break@outer
                            }
                        }
                    }
                }
            }

            val noChangesFromRoutine = sourceRoutineExists && !hasStructuralChanges && !hasValueChanges
            if (noChangesFromRoutine) {
                doFinishWorkout()
                return@launch
            }

            _state.update {
                it.copy(
                    showFinishDialog = false,
                    uncompletedSetsCount = 0,
                    showRoutineSaveDialog = true,
                    sourceRoutineExists = sourceRoutineExists,
                    hasStructuralChanges = hasStructuralChanges
                )
            }
        }
    }

    fun dismissRoutineSaveDialog() {
        _state.update { it.copy(showRoutineSaveDialog = false) }
        doFinishWorkout()
    }

    fun updateRoutineSetsOnlyAndFinish() {
        viewModelScope.launch {
            val routineId = _state.value.sourceRoutineId
            val routineExercises = routineId?.let { repository.getRoutineWithExercisesAndSets(it) }?.exercises
            if (routineId != null && routineExercises != null) {
                // Match by identity, not position, so this also works after exercises were added,
                // removed, replaced or reordered: the nth occurrence of an exercise in the routine
                // takes the sets of its nth occurrence in the workout. Exercises only in the workout
                // are left out and routine exercises not done keep their sets; changing which
                // exercises the routine has is what "Update full routine" is for.
                val remaining = _state.value.workoutExercises
                    .groupBy { it.exerciseId }
                    .mapValues { [_, list] -> ArrayDeque(list) }
                val setsByPosition = routineExercises.map { re ->
                    remaining[re.exerciseId]?.removeFirstOrNull()?.sets
                        ?.takeIf { it.isNotEmpty() }
                        ?.mapIndexed { idx, s ->
                            RoutineSet(
                                routineExerciseId = 0,
                                setNumber = idx + 1,
                                weight = s.weight,
                                reps = s.reps,
                                restSeconds = s.restSeconds,
                                setType = s.setType
                            )
                        }
                }
                repository.updateRoutineSetsOnly(routineId, setsByPosition)
            }
            _state.update { it.copy(showRoutineSaveDialog = false) }
            doFinishWorkout()
        }
    }

    fun updateRoutineFullAndFinish() {
        viewModelScope.launch {
            val routineId = _state.value.sourceRoutineId
            val routine = routineId?.let { repository.getRoutineById(it) }
            if (routineId != null && routine != null) {
                val [exercises, setsMap] = buildRoutineFromWorkout()
                repository.saveRoutineExercises(routineId, exercises, setsMap)
                repository.updateRoutine(routine.copy(updatedAt = System.currentTimeMillis()))
            }
            _state.update { it.copy(showRoutineSaveDialog = false) }
            doFinishWorkout()
        }
    }

    fun showSaveAsNewRoutineDialog() {
        _state.update { it.copy(showRoutineSaveDialog = false, showNewRoutineNameDialog = true) }
    }

    fun dismissNewRoutineNameDialog() {
        _state.update { it.copy(showNewRoutineNameDialog = false) }
        doFinishWorkout()
    }

    fun saveAsNewRoutineAndFinish(name: String) {
        viewModelScope.launch {
            val trimmed = name.trim()
            if (trimmed.isNotEmpty()) {
                val [exercises, setsMap] = buildRoutineFromWorkout()
                val routineId = repository.saveRoutine(trimmed, "", exercises, setsMap)
                linkToNewRoutine(routineId, trimmed)
            }
            _state.update { it.copy(showNewRoutineNameDialog = false) }
            doFinishWorkout()
        }
    }

    /**
     * An empty workout saved as a new routine becomes that routine's first session, so it shows
     * in history under the routine's name and the routine counts it as done. A name the user typed
     * stays. A workout started from another routine keeps belonging to that one.
     */
    private suspend fun linkToNewRoutine(routineId: Long, routineName: String) {
        val workoutId = _state.value.workoutId ?: return
        if (_state.value.sourceRoutineId != null) return
        val current = _state.value.workoutName
        val workoutName = when (current) {
            context.getString(R.string.workout_name_morning) ->
                context.getString(R.string.routine_workout_name_morning, routineName)
            context.getString(R.string.workout_name_afternoon) ->
                context.getString(R.string.routine_workout_name_afternoon, routineName)
            context.getString(R.string.workout_name_evening) ->
                context.getString(R.string.routine_workout_name_evening, routineName)
            null, "", context.getString(R.string.workout_default_name) -> routineName
            else -> current
        }
        repository.linkWorkoutToRoutine(workoutId, routineId, routineName)
        _state.update { it.copy(workoutName = workoutName) }
    }

    private fun buildRoutineFromWorkout(): Pair<List<RoutineExercise>, Map<Long, List<RoutineSet>>> {
        val exercises = mutableListOf<RoutineExercise>()
        val setsMap = mutableMapOf<Long, List<RoutineSet>>()
        _state.value.workoutExercises.forEachIndexed { idx, ex ->
            val localId = (idx + 1).toLong()
            val firstSet = ex.sets.firstOrNull()
            exercises.add(
                RoutineExercise(
                    id = localId,
                    routineId = 0,
                    exerciseId = ex.exerciseId,
                    orderIndex = idx,
                    defaultSets = ex.sets.size.coerceAtLeast(1),
                    defaultReps = firstSet?.reps ?: 10,
                    defaultWeight = firstSet?.weight ?: 0f,
                    restSeconds = firstSet?.restSeconds ?: 90,
                    repMin = ex.repMin,
                    repMax = ex.repMax,
                    targetRpe = ex.targetRpe
                )
            )
            setsMap[localId] = ex.sets.mapIndexed { sIdx, s ->
                RoutineSet(
                    routineExerciseId = 0,
                    setNumber = sIdx + 1,
                    weight = s.weight,
                    reps = s.reps,
                    restSeconds = s.restSeconds,
                    setType = s.setType
                )
            }
        }
        return exercises to setsMap
    }

    private fun doFinishWorkout() {
        // Block publishNotificationState() from re-publishing while we tear down.
        isFinishing = true
        cancelTimers()
        stopServiceAndClearNotification()
        unregisterWorkoutActionsReceiver()
        _state.update { it.copy(showFinishDialog = false, uncompletedSetsCount = 0) }
        viewModelScope.launch {
            val workoutId = _state.value.workoutId ?: return@launch
            persistExerciseOrderAndIds()
            repository.finishWorkout(workoutId, _state.value.workoutName)
            _state.update { it.copy(isFinished = true) }
        }
    }

    fun replaceExercise(workoutExerciseId: Long, newExerciseId: Long) {
        viewModelScope.launch {
            val exerciseIndex = _state.value.workoutExercises.indexOfFirst { it.workoutExerciseId == workoutExerciseId }
            if (exerciseIndex == -1) return@launch

            val oldExercise = _state.value.workoutExercises[exerciseIndex]
            val newExercise = repository.getExerciseById(newExerciseId) ?: return@launch
            val previousSets = repository.getPreviousSessionSets(newExerciseId)
                .map { PreviousSetInfo(it.weightKg, it.reps, it.setType) }
            val defaultRest = defaultRestFor(newExercise.muscleGroup, isLastSet = false)
            val lastSetRest = defaultRestFor(newExercise.muscleGroup, isLastSet = true)
            cancelCardioTimerFor(oldExercise.sets.map { it.setId })
            // Notes are per-exercise: refresh so the replaced exercise doesn't keep the old note.
            val newNote = repository.getNote(newExerciseId)

            oldExercise.sets.forEach { set ->
                set.setId?.let { id ->
                    repository.deleteSet(
                        SetLog(
                            id = id,
                            workoutExerciseId = workoutExerciseId,
                            setNumber = set.setNumber,
                            weightKg = set.weight,
                            reps = set.reps,
                            setType = set.setType
                        )
                    )
                }
            }

            val setCount = if (previousSets.isNotEmpty()) previousSets.size else oldExercise.sets.size.coerceAtLeast(1)
            val uiSets = mutableListOf<SetUi>()
            for (setIdx in 0 until setCount) {
                val rest = if (setIdx == setCount - 1) lastSetRest else defaultRest
                val setType = previousSets.getOrNull(setIdx)?.setType ?: SetType.NORMAL
                val setId = repository.logSet(
                    workoutExerciseId, setIdx + 1,
                    previousSets.getOrNull(setIdx)?.weight ?: 0f,
                    previousSets.getOrNull(setIdx)?.reps ?: 0,
                    null, setType, restSeconds = rest, completedAt = 0
                )
                uiSets.add(
                    SetUi(
                        setId = setId,
                        setNumber = setIdx + 1,
                        weight = previousSets.getOrNull(setIdx)?.weight ?: 0f,
                        reps = previousSets.getOrNull(setIdx)?.reps ?: 0,
                        setType = setType,
                        restSeconds = rest,
                        previousSetInfo = previousSets.getOrNull(setIdx)
                    )
                )
            }

            // The routine's rep range was for the exercise being replaced; keep it as the target.
            val suggestion = progressionSuggestionFor(
                newExercise, _state.value.sourceRoutineId,
                oldExercise.repMin, oldExercise.repMax, oldExercise.targetRpe
            )
            val updatedExercises = _state.value.workoutExercises.toMutableList()
            updatedExercises[exerciseIndex] = oldExercise.copy(
                exerciseId = newExerciseId,
                exerciseName = newExercise.name,
                muscleGroup = newExercise.muscleGroup,
                equipment = newExercise.equipment,
                type = newExercise.type,
                noteText = newNote?.noteText ?: "",
                sets = prefillSuggestion(workoutExerciseId, uiSets, suggestion),
                previousSets = previousSets,
                suggestion = suggestion
            )
            _state.update { it.copy(workoutExercises = updatedExercises) }
            persistExerciseOrderAndIds()
        }
    }

    fun loadCompletedWorkout(workoutId: Long) {
        // The screen asks again each time it comes back into view (e.g. from the exercise picker);
        // reloading then would flip an in-progress edit back to view mode.
        if (_state.value.workoutId == workoutId) return
        viewModelScope.launch {
            _state.update { it.copy(workoutId = workoutId, isViewMode = true) }
            val workout = repository.getWorkoutById(workoutId)
            if (workout != null) {
                _state.update {
                    it.copy(
                        workoutName = workout.workoutName ?: workout.routineName,
                        startTime = workout.startTime,
                        endTime = workout.endTime,
                        sourceRoutineId = workout.routineId
                    )
                }
            }
            loadWorkoutExercises(workoutId)
        }
    }

    /**
     * Edits to a finished workout go straight to the database, like in an active workout, so a
     * copy is taken first: Save keeps the changes, Cancel (or leaving) puts the copy back.
     */
    private var historyEditSnapshot: WorkoutSnapshot? = null

    fun enterHistoryEditMode() {
        _state.update { it.copy(isViewMode = false, isEditingHistory = true) }
        viewModelScope.launch {
            val workoutId = _state.value.workoutId ?: return@launch
            historyEditSnapshot = repository.snapshotWorkout(workoutId)
            loadWorkoutExercises(workoutId, isOngoing = true)
        }
    }

    /** Whether saving now would change anything compared to before Edit was pressed. */
    suspend fun hasUnsavedHistoryChanges(): Boolean {
        val snapshot = historyEditSnapshot ?: return false
        val current = repository.snapshotWorkout(snapshot.workout.id) ?: return true
        val originalName = snapshot.workout.workoutName ?: snapshot.workout.routineName
        return current != snapshot || _state.value.workoutName != originalName
    }

    /** Throws away every change made since Edit was pressed, then runs [onDiscarded]. */
    fun cancelHistoryEdit(onDiscarded: () -> Unit = {}) {
        val snapshot = historyEditSnapshot
        historyEditSnapshot = null
        viewModelScope.launch {
            if (snapshot != null) repository.restoreWorkout(snapshot)
            val workoutId = _state.value.workoutId
            val workout = workoutId?.let { repository.getWorkoutById(it) }
            _state.update {
                it.copy(
                    isViewMode = true,
                    isEditingHistory = false,
                    workoutName = workout?.let { w -> w.workoutName ?: w.routineName } ?: it.workoutName,
                    startTime = workout?.startTime ?: it.startTime,
                    endTime = workout?.endTime ?: it.endTime
                )
            }
            if (workoutId != null) loadWorkoutExercises(workoutId)
            onDiscarded()
        }
    }

    fun exitHistoryEditMode() {
        historyEditSnapshot = null
        viewModelScope.launch {
            val workoutId = _state.value.workoutId ?: return@launch
            val workout = repository.getWorkoutById(workoutId)
            if (workout != null) {
                val newEndTime = workout.endTime ?: System.currentTimeMillis()
                if (workout.endTime == null) {
                    repository.updateWorkout(workout.copy(endTime = newEndTime, workoutName = _state.value.workoutName))
                } else if (_state.value.workoutName != workout.workoutName) {
                    repository.updateWorkout(workout.copy(workoutName = _state.value.workoutName))
                }
                _state.update { it.copy(endTime = newEndTime) }
            }
            persistExerciseOrderAndIds()
            markAllSetsCompleted()
            _state.update { it.copy(isViewMode = true, isEditingHistory = false) }
            loadWorkoutExercises(workoutId)
        }
    }

    private suspend fun markAllSetsCompleted() {
        val now = System.currentTimeMillis()
        for (exercise in _state.value.workoutExercises) {
            for (set in exercise.sets) {
                if (!set.isCompleted && set.setId != null) {
                    repository.updateSet(
                        SetLog(
                            id = set.setId,
                            workoutExerciseId = exercise.workoutExerciseId,
                            setNumber = set.setNumber,
                            weightKg = set.weight,
                            reps = set.reps,
                            rpe = set.rpe,
                            setType = set.setType,
                            restSeconds = set.restSeconds,
                            completedAt = now
                        )
                    )
                }
            }
        }
        // Reflect the new completion state in memory so subsequent edits don't re-stamp completedAt.
        _state.update { state ->
            state.copy(
                workoutExercises = state.workoutExercises.map { ex ->
                    ex.copy(sets = ex.sets.map { s ->
                        if (!s.isCompleted) s.copy(isCompleted = true, completedAt = now) else s
                    })
                }
            )
        }
    }

    fun updateWorkoutStartTime(newStartMillis: Long) {
        viewModelScope.launch {
            val workoutId = _state.value.workoutId ?: return@launch
            val workout = repository.getWorkoutById(workoutId) ?: return@launch
            val durationMs = (workout.endTime ?: System.currentTimeMillis()) - workout.startTime
            val newEnd = if (workout.endTime != null) newStartMillis + durationMs else workout.endTime
            repository.updateWorkout(workout.copy(startTime = newStartMillis, endTime = newEnd))
            _state.update { it.copy(startTime = newStartMillis, endTime = newEnd) }
        }
    }

    /**
     * Sets when a finished workout ended, e.g. one left running for hours by mistake. Unlike the
     * start time this changes the duration. An end before the start is moved up to the start.
     */
    fun updateWorkoutEndTime(newEndMillis: Long) {
        viewModelScope.launch {
            val workoutId = _state.value.workoutId ?: return@launch
            val workout = repository.getWorkoutById(workoutId) ?: return@launch
            val newEnd = newEndMillis.coerceAtLeast(workout.startTime)
            repository.updateWorkout(workout.copy(endTime = newEnd))
            _state.update { it.copy(endTime = newEnd) }
        }
    }

    fun cancelWorkout(onCancelled: () -> Unit) {
        // Deleting below would otherwise also trip the deleted-elsewhere watcher.
        isCancelling = true
        cancelTimers()
        stopServiceAndClearNotification()
        unregisterWorkoutActionsReceiver()
        viewModelScope.launch {
            val workoutId = _state.value.workoutId ?: return@launch
            val workout = repository.getWorkoutById(workoutId)
            if (workout != null) {
                repository.deleteWorkout(workout)
            }
            _state.value = ActiveWorkoutState()
            onCancelled()
        }
    }

    // --- Progression suggestions ---

    /**
     * Today's suggestion for [exercise], following its sessions in [routineId] when there are
     * any, or its latest sessions from any routine when Settings → Progression says so.
     * Cardio, stretches and holds are logged as time, so they get none.
     */
    private suspend fun progressionSuggestionFor(
        exercise: Exercise?,
        routineId: Long?,
        repMin: Int? = null,
        repMax: Int? = null,
        targetRpe: Int? = null,
        plannedReps: Int? = null
    ): ProgressionSuggestion? {
        if (exercise == null) return null
        if (exercise.muscleGroup == MuscleGroup.CARDIO || exercise.muscleGroup == MuscleGroup.STRETCHING ||
            exercise.type == ExerciseType.ISOMETRIC
        ) return null
        val settings = settingsRepository.settingsFlow.first()
        // RPE only steers suggestions while it is being logged.
        val config = settings.progression.copy(
            useRpe = settings.progression.useRpe && settings.rpeTrackingEnabled
        )
        if (!config.enabled) return null
        val prefs = repository.getExerciseSettings(exercise.id)
        val method = prefs?.progressionMethod
            ?.let { name -> ProgressionMethod.entries.firstOrNull { it.name == name } }
            ?: ProgressionMethod.DOUBLE
        if (method == ProgressionMethod.OFF) return null
        val track = selectProgressionTrack(
            repository.getProgressionSessions(exercise.id),
            routineId,
            config.acrossRoutines
        )
        if (track.isEmpty()) return null
        val target = resolveProgressionTarget(
            repMin, repMax, targetRpe, plannedReps ?: lastTopReps(track), config,
            highRep = prefs?.highRep == true
        )
        val lastWeight = track.first().sets
            .filter { it.setType.takesProgressionSuggestion() }
            .maxOfOrNull { it.weightKg } ?: 0f
        val step = prefs?.weightStepKg
            ?: defaultWeightStepKg(exercise.equipment, settings.weightUnit, lastWeight)
        return suggestProgression(track, method, target, step, config, System.currentTimeMillis())
    }

    /** Writes [suggestion] into the sets when Settings → Progression says to fill them in. */
    private suspend fun prefillSuggestion(
        workoutExerciseId: Long,
        sets: List<SetUi>,
        suggestion: ProgressionSuggestion?
    ): List<SetUi> {
        if (suggestion == null || !settingsRepository.settingsFlow.first().progression.autoFill) return sets
        return applySuggestionTo(workoutExerciseId, sets, suggestion)
    }

    /**
     * Puts the suggested weight and reps on the open top-weight working sets. Warm-ups, drop
     * sets, lighter back-off sets and sets already done keep what they have.
     */
    private suspend fun applySuggestionTo(
        workoutExerciseId: Long,
        sets: List<SetUi>,
        suggestion: ProgressionSuggestion
    ): List<SetUi> {
        fun open(set: SetUi) = !set.isCompleted && set.setType.takesProgressionSuggestion()
        val top = sets.filter(::open).maxOfOrNull { it.weight } ?: return sets
        return sets.map { set ->
            if (open(set) && kotlin.math.abs(set.weight - top) < 0.01f) {
                set.copy(weight = suggestion.weightKg, reps = suggestion.reps)
                    .also { persistSetNow(workoutExerciseId, it) }
            } else set
        }
    }

    /** Tapping the suggestion: fill it in now (e.g. after editing, or with autofill off). */
    fun applySuggestion(workoutExerciseId: Long) {
        viewModelScope.launch {
            val exercise = _state.value.workoutExercises
                .firstOrNull { it.workoutExerciseId == workoutExerciseId } ?: return@launch
            val suggestion = exercise.suggestion ?: return@launch
            val updated = applySuggestionTo(workoutExerciseId, exercise.sets, suggestion)
            _state.update { st ->
                st.copy(workoutExercises = st.workoutExercises.map {
                    if (it.workoutExerciseId == workoutExerciseId) it.copy(sets = updated) else it
                })
            }
        }
    }

    /** Re-works the suggestion after this exercise's progression preferences changed. */
    fun refreshSuggestion(workoutExerciseId: Long) {
        viewModelScope.launch {
            val ex = _state.value.workoutExercises
                .firstOrNull { it.workoutExerciseId == workoutExerciseId } ?: return@launch
            val suggestion = progressionSuggestionFor(
                repository.getExerciseById(ex.exerciseId), _state.value.sourceRoutineId,
                ex.repMin, ex.repMax, ex.targetRpe
            )
            _state.update { st ->
                st.copy(workoutExercises = st.workoutExercises.map {
                    if (it.workoutExerciseId == workoutExerciseId) it.copy(suggestion = suggestion) else it
                })
            }
        }
    }

    fun saveExerciseNote(exerciseId: Long, noteText: String) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            repository.upsertNote(ExerciseNote(exerciseId = exerciseId, noteText = noteText, updatedAt = now))
            _state.update { state ->
                state.copy(
                    workoutExercises = state.workoutExercises.map { we ->
                        if (we.exerciseId == exerciseId) we.copy(noteText = noteText) else we
                    }
                )
            }
        }
    }

    fun createCustomExercise(exercise: Exercise, onCreated: (Exercise) -> Unit = {}) {
        viewModelScope.launch {
            val id = repository.insertCustomExercise(exercise)
            onCreated(exercise.copy(id = id))
        }
    }
}
