package com.strongest.app.ui.routines

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.strongest.app.data.model.Equipment
import com.strongest.app.data.model.Exercise
import com.strongest.app.data.model.ExerciseNote
import com.strongest.app.data.model.ExerciseType
import com.strongest.app.data.model.MuscleGroup
import com.strongest.app.data.model.Routine
import com.strongest.app.data.model.RoutineExercise
import com.strongest.app.data.model.RoutineGroup
import com.strongest.app.data.model.RoutineSet
import com.strongest.app.data.model.SetType
import com.strongest.app.data.repository.SettingsRepository
import com.strongest.app.data.repository.WorkoutRepository
import com.strongest.app.ui.navigation.WarmUpSetSpec
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

data class RoutineExerciseUi(
    val exerciseId: Long,
    val exerciseName: String,
    val routineExerciseId: Long,
    val muscleGroup: String = "",
    val equipment: Equipment = Equipment.NONE,
    val type: ExerciseType = ExerciseType.ISOLATION,
    val sets: List<RoutineSetUi>,
    val noteText: String = "",
    val previousSets: List<com.strongest.app.ui.workout.PreviousSetInfo> = emptyList(),
    /** Progression rep range and target RPE for this routine; null = Settings defaults. */
    val repMin: Int? = null,
    val repMax: Int? = null,
    val targetRpe: Int? = null
)

private val routineSetUiKeys = AtomicLong()

data class RoutineSetUi(
    val setNumber: Int,
    val weight: Float = 0f,
    val reps: Int = 10,
    val restSeconds: Int = 90,
    val setType: SetType = SetType.NORMAL,
    val previousSetInfo: com.strongest.app.ui.workout.PreviousSetInfo? = null,
    /** Stable row identity for the UI, so a deleted set's row goes with it. */
    val uiKey: Long = routineSetUiKeys.incrementAndGet()
)

data class RoutineBuilderState(
    val routineId: Long? = null,
    val routineName: String = "",
    val routineDescription: String = "",
    val groupId: Long? = null,
    val exercises: List<RoutineExerciseUi> = emptyList(),
    val isSaving: Boolean = false
)

@HiltViewModel
class RoutineBuilderViewModel @Inject constructor(
    private val repository: WorkoutRepository,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private val _state = MutableStateFlow(RoutineBuilderState())
    val state: StateFlow<RoutineBuilderState> = _state.asStateFlow()

    private val _exercises = MutableStateFlow<List<Exercise>>(emptyList())
    val exercises: StateFlow<List<Exercise>> = _exercises.asStateFlow()

    val groups: StateFlow<List<RoutineGroup>> = repository.getAllRoutineGroups()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    private var defaultRestSeconds: Int = 90
    private var lastSetRestSeconds: Int = 150
    private var routineLoaded: Boolean = false
    private var tempIdCounter: Long = -1L
    private fun nextTempId(): Long = tempIdCounter--

    init {
        viewModelScope.launch {
            // Follow the database rather than a one-off snapshot: an exercise created from the
            // picker while this editor is open has to be addable (and usable as a replacement).
            repository.getAllExercises().collect { _exercises.value = it }
        }
        viewModelScope.launch {
            settingsRepository.settingsFlow.collect { settings ->
                defaultRestSeconds = settings.defaultRestSeconds
                lastSetRestSeconds = settings.lastSetRestSeconds
            }
        }
    }

    fun loadRoutine(routineId: Long) {
        if (routineLoaded) return
        routineLoaded = true
        viewModelScope.launch {
            val full = repository.getRoutineWithExercisesAndSets(routineId)
            if (full != null) {
                val uiExercises = full.exercises.map { re ->
                    val exercise = repository.getExerciseById(re.exerciseId)
                    val note = repository.getNote(re.exerciseId)
                    val previousSets = repository.getPreviousSessionSets(re.exerciseId)
                    val savedSets = full.sets[re.id] ?: emptyList()
                    val previousSetInfos = previousSets.map {
                        com.strongest.app.ui.workout.PreviousSetInfo(it.weightKg, it.reps, it.setType)
                    }
                    val sets = if (savedSets.isNotEmpty()) {
                        savedSets.map { s ->
                            RoutineSetUi(
                                setNumber = s.setNumber,
                                weight = s.weight,
                                reps = s.reps,
                                restSeconds = s.restSeconds,
                                setType = s.setType,
                                previousSetInfo = previousSetInfos.getOrNull(s.setNumber - 1)
                            )
                        }
                    } else {
                        List(re.defaultSets) { setIdx ->
                            RoutineSetUi(
                                setNumber = setIdx + 1,
                                weight = re.defaultWeight,
                                reps = re.defaultReps,
                                restSeconds = re.restSeconds,
                                previousSetInfo = previousSetInfos.getOrNull(setIdx)
                            )
                        }
                    }
                    RoutineExerciseUi(
                        exerciseId = re.exerciseId,
                        // Empty when the exercise no longer exists; the screen shows a localized "Unknown".
                        exerciseName = exercise?.name ?: "",
                        routineExerciseId = re.id,
                        muscleGroup = exercise?.muscleGroup?.name ?: "",
                        equipment = exercise?.equipment ?: Equipment.NONE,
                        type = exercise?.type ?: ExerciseType.ISOLATION,
                        noteText = note?.noteText ?: "",
                        sets = sets,
                        previousSets = previousSetInfos,
                        repMin = re.repMin,
                        repMax = re.repMax,
                        targetRpe = re.targetRpe
                    )
                }
                _state.update {
                    it.copy(
                        routineId = routineId,
                        routineName = full.routine.name,
                        routineDescription = full.routine.description,
                        groupId = full.routine.groupId,
                        exercises = uiExercises
                    )
                }
            }
        }
    }

    fun addExercise(exerciseId: Long) {
        viewModelScope.launch {
            val found = findExercise(exerciseId) ?: return@launch
            val previousSets = repository.getPreviousSessionSets(exerciseId)
            val defaultSetCount = if (previousSets.isNotEmpty()) previousSets.size else 3
            val defaultWeight = previousSets.firstOrNull()?.weightKg ?: 0f
            val defaultReps = previousSets.firstOrNull()?.reps ?: 10
            val note = repository.getNote(exerciseId)

            val previousSetInfos = previousSets.map {
                com.strongest.app.ui.workout.PreviousSetInfo(it.weightKg, it.reps, it.setType)
            }
            val newExercise = RoutineExerciseUi(
                exerciseId = exerciseId,
                exerciseName = found.name,
                routineExerciseId = nextTempId(),
                muscleGroup = found.muscleGroup.name,
                equipment = found.equipment,
                type = found.type,
                noteText = note?.noteText ?: "",
                sets = List(defaultSetCount) { i ->
                    val prev = previousSets.getOrNull(i)
                    RoutineSetUi(
                        setNumber = i + 1,
                        weight = prev?.weightKg ?: defaultWeight,
                        reps = prev?.reps ?: defaultReps,
                        restSeconds = restFor(found.muscleGroup.name, isLastSet = i == defaultSetCount - 1),
                        setType = prev?.setType ?: SetType.NORMAL,
                        previousSetInfo = previousSetInfos.getOrNull(i)
                    )
                },
                previousSets = previousSetInfos
            )
            _state.update { it.copy(exercises = it.exercises + newExercise) }
        }
    }

    /**
     * The exercise from the live list, or straight from the database when it was created a moment
     * ago and the list hasn't caught up yet. Silently returning null here used to drop exercises
     * created in the picker.
     */
    private suspend fun findExercise(exerciseId: Long): Exercise? =
        _exercises.value.find { it.id == exerciseId } ?: repository.getExerciseById(exerciseId)

    /** Rest for a new set. Cardio sets don't rest by default. */
    private fun restFor(muscleGroup: String, isLastSet: Boolean): Int = when {
        muscleGroup == MuscleGroup.CARDIO.name -> 0
        isLastSet -> lastSetRestSeconds
        else -> defaultRestSeconds
    }

    fun addExercises(exerciseIds: List<Long>) {
        exerciseIds.forEach { addExercise(it) }
    }

    fun removeExercise(routineExerciseId: Long) {
        _state.update {
            it.copy(exercises = it.exercises.filter { e -> e.routineExerciseId != routineExerciseId })
        }
    }

    fun addSet(routineExerciseId: Long) {
        val exerciseIndex = _state.value.exercises.indexOfFirst { it.routineExerciseId == routineExerciseId }
        if (exerciseIndex == -1) return

        val exercise = _state.value.exercises[exerciseIndex]
        val lastSet = exercise.sets.lastOrNull()
        val newSetNumber = (lastSet?.setNumber ?: 0) + 1
        val newSet = RoutineSetUi(
            setNumber = newSetNumber,
            weight = lastSet?.weight ?: 0f,
            reps = lastSet?.reps ?: 10,
            restSeconds = restFor(exercise.muscleGroup, isLastSet = true),
            setType = lastSet?.setType ?: SetType.NORMAL,
            previousSetInfo = exercise.previousSets.getOrNull(newSetNumber - 1)
        )

        val updatedExercises = _state.value.exercises.toMutableList()
        val updatedSets = exercise.sets.toMutableList()
        if (updatedSets.isNotEmpty()) {
            updatedSets[updatedSets.lastIndex] = updatedSets[updatedSets.lastIndex]
                .copy(restSeconds = restFor(exercise.muscleGroup, isLastSet = false))
        }
        updatedSets.add(newSet)
        updatedExercises[exerciseIndex] = exercise.copy(sets = updatedSets)
        _state.update { it.copy(exercises = updatedExercises) }
    }

    fun addWarmUpSets(routineExerciseId: Long, warmUpSets: List<WarmUpSetSpec>) {
        val exerciseIndex = _state.value.exercises.indexOfFirst { it.routineExerciseId == routineExerciseId }
        if (exerciseIndex == -1) return

        val exercise = _state.value.exercises[exerciseIndex]
        if (warmUpSets.isEmpty()) return

        val newWarmUps = warmUpSets.mapIndexed { index, spec ->
            RoutineSetUi(
                setNumber = index + 1,
                weight = spec.weightKg,
                reps = spec.reps,
                restSeconds = defaultRestSeconds,
                setType = SetType.WARM_UP
            )
        }
        // Replace the routine's existing warm-ups rather than prepending another batch. Routine
        // sets are a draft with no completed state, so all of them go.
        val workingSets = exercise.sets.filter { it.setType != SetType.WARM_UP }
        val combined = (newWarmUps + workingSets)
            .mapIndexed { idx, set -> set.copy(setNumber = idx + 1) }

        val updatedExercises = _state.value.exercises.toMutableList()
        updatedExercises[exerciseIndex] = exercise.copy(sets = combined)
        _state.update { it.copy(exercises = updatedExercises) }
    }

    /** Deletes the set whose row has [setUiKey]; found by key since a swipe's position can be stale. */
    fun deleteSet(routineExerciseId: Long, setUiKey: Long) {
        val exerciseIndex = _state.value.exercises.indexOfFirst { it.routineExerciseId == routineExerciseId }
        if (exerciseIndex == -1) return

        val exercise = _state.value.exercises[exerciseIndex]
        val setIndex = exercise.sets.indexOfFirst { it.uiKey == setUiKey }
        if (setIndex == -1) return
        val wasLastSet = setIndex == exercise.sets.lastIndex
        val updatedSets = exercise.sets.toMutableList()
        updatedSets.removeAt(setIndex)

        val renumbered = updatedSets.mapIndexed { idx, s ->
            s.copy(
                setNumber = idx + 1,
                previousSetInfo = exercise.previousSets.getOrNull(idx)
            )
        }.toMutableList()
        if (wasLastSet && renumbered.isNotEmpty()) {
            renumbered[renumbered.lastIndex] = renumbered[renumbered.lastIndex]
                .copy(restSeconds = restFor(exercise.muscleGroup, isLastSet = true))
        }

        val updatedExercises = _state.value.exercises.toMutableList()
        updatedExercises[exerciseIndex] = exercise.copy(sets = renumbered)
        _state.update { it.copy(exercises = updatedExercises) }
    }

    fun updateSet(routineExerciseId: Long, setIndex: Int, weight: Float, reps: Int) {
        val exerciseIndex = _state.value.exercises.indexOfFirst { it.routineExerciseId == routineExerciseId }
        if (exerciseIndex == -1) return

        val exercise = _state.value.exercises[exerciseIndex]
        if (setIndex !in exercise.sets.indices) return
        val updatedSets = exercise.sets.toMutableList()
        updatedSets[setIndex] = updatedSets[setIndex].copy(weight = weight, reps = reps)
        // Warm-up values are not meant for the working sets, so don't fill them down
        if (updatedSets[setIndex].setType != SetType.WARM_UP) {
            for (i in (setIndex + 1)..updatedSets.lastIndex) {
                updatedSets[i] = updatedSets[i].copy(weight = weight, reps = reps)
            }
        }

        val updatedExercises = _state.value.exercises.toMutableList()
        updatedExercises[exerciseIndex] = exercise.copy(sets = updatedSets)
        _state.update { it.copy(exercises = updatedExercises) }
    }

    fun updateSetRest(routineExerciseId: Long, setIndex: Int, restSeconds: Int) {
        val exerciseIndex = _state.value.exercises.indexOfFirst { it.routineExerciseId == routineExerciseId }
        if (exerciseIndex == -1) return

        val exercise = _state.value.exercises[exerciseIndex]
        val updatedSets = exercise.sets.toMutableList()
        updatedSets[setIndex] = updatedSets[setIndex].copy(restSeconds = restSeconds)
        val lastIdx = updatedSets.lastIndex
        for (i in (setIndex + 1) until lastIdx) {
            updatedSets[i] = updatedSets[i].copy(restSeconds = restSeconds)
        }

        val updatedExercises = _state.value.exercises.toMutableList()
        updatedExercises[exerciseIndex] = exercise.copy(sets = updatedSets)
        _state.update { it.copy(exercises = updatedExercises) }
    }

    fun toggleWarmUp(routineExerciseId: Long, setIndex: Int) {
        val exerciseIndex = _state.value.exercises.indexOfFirst { it.routineExerciseId == routineExerciseId }
        if (exerciseIndex == -1) return

        val exercise = _state.value.exercises[exerciseIndex]
        if (setIndex !in exercise.sets.indices) return
        val updatedSets = exercise.sets.toMutableList()
        val current = updatedSets[setIndex]
        updatedSets[setIndex] = current.copy(
            setType = if (current.setType == SetType.WARM_UP) SetType.NORMAL else SetType.WARM_UP
        )

        val updatedExercises = _state.value.exercises.toMutableList()
        updatedExercises[exerciseIndex] = exercise.copy(sets = updatedSets)
        _state.update { it.copy(exercises = updatedExercises) }
    }

    fun reorderExercise(fromIndex: Int, toIndex: Int) {
        if (fromIndex == toIndex) return
        val exercises = _state.value.exercises.toMutableList()
        val item = exercises.removeAt(fromIndex)
        exercises.add(toIndex, item)
        _state.update { it.copy(exercises = exercises) }
    }

    fun replaceExercise(routineExerciseId: Long, newExerciseId: Long) {
        viewModelScope.launch {
            val exerciseIndex = _state.value.exercises.indexOfFirst { it.routineExerciseId == routineExerciseId }
            if (exerciseIndex == -1) return@launch

            val oldExercise = _state.value.exercises[exerciseIndex]
            val newExercise = findExercise(newExerciseId) ?: return@launch

            val previousSets = repository.getPreviousSessionSets(newExerciseId)

            val previousSetInfos = previousSets.map {
                com.strongest.app.ui.workout.PreviousSetInfo(it.weightKg, it.reps, it.setType)
            }
            val setCount = if (previousSets.isNotEmpty()) previousSets.size else oldExercise.sets.size.coerceAtLeast(1)
            val newSets = List(setCount) { i ->
                val prev = previousSets.getOrNull(i)
                RoutineSetUi(
                    setNumber = i + 1,
                    weight = prev?.weightKg ?: 0f,
                    reps = prev?.reps ?: 10,
                    restSeconds = restFor(newExercise.muscleGroup.name, isLastSet = i == setCount - 1),
                    setType = prev?.setType ?: SetType.NORMAL,
                    previousSetInfo = previousSetInfos.getOrNull(i)
                )
            }

            val updatedExercises = _state.value.exercises.toMutableList()
            updatedExercises[exerciseIndex] = oldExercise.copy(
                exerciseId = newExerciseId,
                exerciseName = newExercise.name,
                muscleGroup = newExercise.muscleGroup.name,
                equipment = newExercise.equipment,
                type = newExercise.type,
                sets = newSets,
                previousSets = previousSetInfos
            )
            _state.update { it.copy(exercises = updatedExercises) }
        }
    }

    /** Sets (or with nulls, clears back to the defaults) the progression target of one exercise. */
    fun updateProgressionTarget(routineExerciseId: Long, repMin: Int?, repMax: Int?, targetRpe: Int?) {
        _state.update { st ->
            st.copy(exercises = st.exercises.map { e ->
                if (e.routineExerciseId == routineExerciseId) {
                    e.copy(repMin = repMin, repMax = repMax, targetRpe = targetRpe)
                } else e
            })
        }
    }

    fun updateName(name: String) {
        _state.update { it.copy(routineName = name) }
    }

    fun updateDescription(desc: String) {
        _state.update { it.copy(routineDescription = desc) }
    }

    fun updateGroup(groupId: Long?) {
        _state.update { it.copy(groupId = groupId) }
    }

    fun saveRoutine() {
        if (_state.value.routineName.isBlank()) return

        viewModelScope.launch {
            _state.update { it.copy(isSaving = true) }

            val stateVal = _state.value
            val routineExercises = stateVal.exercises.mapIndexed { index, re ->
                val firstSet = re.sets.firstOrNull()
                RoutineExercise(
                    // Keep the original routineExerciseId (including negative temp values) so the
                    // repository can correctly look up per-set data in routineSetsMap.
                    // The repository inserts with id=0 anyway, so negative IDs are never written to DB.
                    id = re.routineExerciseId,
                    routineId = stateVal.routineId ?: 0,
                    exerciseId = re.exerciseId,
                    orderIndex = index,
                    defaultSets = re.sets.size,
                    defaultReps = firstSet?.reps ?: 10,
                    defaultWeight = firstSet?.weight ?: 0f,
                    restSeconds = firstSet?.restSeconds ?: defaultRestSeconds,
                    repMin = re.repMin,
                    repMax = re.repMax,
                    targetRpe = re.targetRpe
                )
            }

            val routineSetsMap = mutableMapOf<Long, List<RoutineSet>>()
            for (re in stateVal.exercises) {
                val sets = re.sets.map { rs ->
                    RoutineSet(
                        routineExerciseId = rs.setNumber.toLong(), // temp placeholder
                        setNumber = rs.setNumber,
                        weight = rs.weight,
                        reps = rs.reps,
                        restSeconds = rs.restSeconds,
                        setType = rs.setType
                    )
                }
                routineSetsMap[re.routineExerciseId] = sets
            }

            if (stateVal.routineId != null) {
                val existing = repository.getRoutineWithExercises(stateVal.routineId).first
                if (existing != null) {
                    repository.updateRoutine(
                        existing.copy(
                            name = stateVal.routineName,
                            description = stateVal.routineDescription,
                            groupId = stateVal.groupId,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                    repository.saveRoutineExercises(stateVal.routineId, routineExercises, routineSetsMap)
                }
            } else {
                repository.saveRoutine(
                    stateVal.routineName,
                    stateVal.routineDescription,
                    routineExercises,
                    routineSetsMap,
                    stateVal.groupId
                )
            }

            _state.update { it.copy(isSaving = false) }
        }
    }

    fun saveExerciseNote(exerciseId: Long, noteText: String) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            repository.upsertNote(ExerciseNote(exerciseId = exerciseId, noteText = noteText, updatedAt = now))
            _state.update { state ->
                state.copy(
                    exercises = state.exercises.map { re ->
                        if (re.exerciseId == exerciseId) re.copy(noteText = noteText) else re
                    }
                )
            }
        }
    }
}
