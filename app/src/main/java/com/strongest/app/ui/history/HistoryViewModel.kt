package com.strongest.app.ui.history

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.strongest.app.R
import com.strongest.app.data.db.HistorySetRow
import com.strongest.app.data.model.Workout
import com.strongest.app.data.repository.WeightUnit
import com.strongest.app.data.repository.WorkoutRepository
import com.strongest.app.ui.components.labelRes
import com.strongest.app.ui.progress.ProgressRange
import com.strongest.app.utils.addDays
import com.strongest.app.utils.localDayStart
import com.strongest.app.utils.Cell
import com.strongest.app.utils.WorkoutPrInfo
import com.strongest.app.utils.XlsxWriter
import com.strongest.app.utils.computeAllWorkoutPrs
import com.strongest.app.utils.countsTowardVolume
import com.strongest.app.utils.excludingWarmUps
import com.strongest.app.utils.kgToDisplay
import com.strongest.app.utils.weightUnitLabel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

data class HistoryExerciseSummary(
    val exerciseId: Long,
    val exerciseName: String,
    val setCount: Int,
    val bestWeightKg: Float,
    val bestReps: Int,
    val muscleGroup: String = ""
)

data class WorkoutSummary(
    val workoutId: Long,
    val totalVolumeKg: Float,
    val exercises: List<HistoryExerciseSummary>,
    val prs: List<WorkoutPrInfo>
)

/** Source-routine details shown on a history card, when the workout came from a routine. */
data class RoutineInfo(val description: String, val groupName: String?)

@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val repository: WorkoutRepository
) : ViewModel() {

    val workouts: StateFlow<List<Workout>> = repository.getAllWorkouts()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val summaries: StateFlow<Map<Long, WorkoutSummary>> =
        repository.getAllCompletedHistoryRows()
            .combine(workouts) { rows, _ -> buildSummaries(rows) }
            .stateIn(viewModelScope, SharingStarted.Lazily, emptyMap())

    /** workoutId -> source routine's description + group name (only for routine-derived workouts). */
    val routineInfo: StateFlow<Map<Long, RoutineInfo>> =
        workouts
            .map { list -> buildRoutineInfo(list) }
            .stateIn(viewModelScope, SharingStarted.Lazily, emptyMap())

    private suspend fun buildRoutineInfo(workouts: List<Workout>): Map<Long, RoutineInfo> {
        val byWorkout = mutableMapOf<Long, RoutineInfo>()
        val byRoutine = mutableMapOf<Long, RoutineInfo?>()
        for (w in workouts) {
            val routineId = w.routineId ?: continue
            val info = byRoutine.getOrPut(routineId) {
                val routine = repository.getRoutineById(routineId) ?: return@getOrPut null
                val groupName = routine.groupId?.let { repository.getRoutineGroupById(it)?.name }
                RoutineInfo(description = routine.description, groupName = groupName)
            }
            if (info != null) byWorkout[w.id] = info
        }
        return byWorkout
    }

    /** null = all workouts; a preset counts back from today; CUSTOM uses the picked days. */
    private val _range = MutableStateFlow<ProgressRange?>(null)
    val range: StateFlow<ProgressRange?> = _range.asStateFlow()

    /** The custom range, first and last local day (midnight), both inclusive. */
    private val _customDays = MutableStateFlow(0L to 0L)

    /** Finished workouts in the selected range, newest first like [workouts]. */
    val filteredWorkouts: StateFlow<List<Workout>> =
        combine(workouts, _range, _customDays) { list, range, custom ->
            val completed = list.filter { !it.isOngoing }
            val (start, end) = rangeDays(range, custom) ?: return@combine completed
            val endExclusive = addDays(end, 1)
            completed.filter { it.startTime >= start && it.startTime < endExclusive }
        }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    /** First and last day the picker shows as selected; also the custom dialog's starting point. */
    val rangeDays: StateFlow<Pair<Long, Long>> =
        combine(_range, _customDays) { range, custom ->
            rangeDays(range, custom) ?: (0L to localDayStart(System.currentTimeMillis()))
        }.stateIn(viewModelScope, SharingStarted.Lazily, 0L to 0L)

    /** Local day of the first finished workout: the earliest a custom range can start. */
    val firstDataDay: StateFlow<Long?> = workouts
        .map { list -> list.filter { !it.isOngoing }.minOfOrNull { it.startTime }?.let { localDayStart(it) } }
        .stateIn(viewModelScope, SharingStarted.Lazily, null)

    private fun rangeDays(range: ProgressRange?, custom: Pair<Long, Long>): Pair<Long, Long>? {
        if (range == null) return null
        val days = range.days ?: return custom
        // Re-anchored on each call, so a preset still ends today after midnight passes.
        val today = localDayStart(System.currentTimeMillis())
        return addDays(today, -(days - 1)) to today
    }

    fun setRange(range: ProgressRange?) {
        if (range == ProgressRange.CUSTOM) return // goes through setCustomRange
        _range.value = range
        // A selection made under the old range may include workouts this one hides.
        _selectedIds.value = emptySet()
    }

    /** Show [startDay]..[endDay] (local midnights, both inclusive). */
    fun setCustomRange(startDay: Long, endDay: Long) {
        _customDays.value = localDayStart(minOf(startDay, endDay)) to localDayStart(maxOf(startDay, endDay))
        _range.value = ProgressRange.CUSTOM
        _selectedIds.value = emptySet()
    }

    private val _selectionMode = MutableStateFlow(false)
    val selectionMode: StateFlow<Boolean> = _selectionMode.asStateFlow()

    private val _selectedIds = MutableStateFlow<Set<Long>>(emptySet())
    val selectedIds: StateFlow<Set<Long>> = _selectedIds.asStateFlow()

    fun deleteWorkout(workoutId: Long) {
        viewModelScope.launch {
            val workout = repository.getWorkoutById(workoutId)
            if (workout != null) {
                repository.deleteWorkout(workout)
            }
        }
    }

    fun enterSelectionMode() {
        _selectionMode.value = true
        _selectedIds.value = emptySet()
    }

    fun exitSelectionMode() {
        _selectionMode.value = false
        _selectedIds.value = emptySet()
    }

    fun toggleSelection(workoutId: Long) {
        _selectedIds.update { current ->
            if (workoutId in current) current - workoutId else current + workoutId
        }
    }

    fun selectAll() {
        // Only what the range shows: selecting workouts the list hides would be a surprise.
        val ids = filteredWorkouts.value.map { it.id }.toSet()
        _selectedIds.value = ids
    }

    fun clearSelection() {
        _selectedIds.value = emptySet()
    }

    fun shareSelectedWorkouts(context: Context, weightUnit: WeightUnit) {
        viewModelScope.launch {
            val ids = _selectedIds.value
            if (ids.isEmpty()) return@launch

            val uri = withContext(Dispatchers.IO) {
                buildExportFile(context, ids, weightUnit)
            } ?: return@launch
            startShareIntent(context, uri)
            exitSelectionMode()
        }
    }

    private suspend fun buildExportFile(
        context: Context,
        ids: Set<Long>,
        weightUnit: WeightUnit
    ): android.net.Uri? {
        val header = listOf(
                R.string.xlsx_date, R.string.xlsx_workout_name, R.string.xlsx_routine, R.string.xlsx_routine_group,
                R.string.xlsx_duration_min,
                R.string.xlsx_exercise, R.string.muscle_group, R.string.equipment,
                R.string.xlsx_set_number
            ).map { context.getString(it) } +
                context.getString(R.string.weight_with_unit, weightUnitLabel(weightUnit)) +
                listOf(R.string.reps, R.string.col_rpe, R.string.xlsx_set_type, R.string.xlsx_completed_at)
                    .map { context.getString(it) }

            val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
            val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

            val rows = mutableListOf<List<Cell>>()
            val groupNames = buildRoutineInfo(workouts.value.filter { it.id in ids })
            val sortedIds = workouts.value.filter { it.id in ids && !it.isOngoing }
                .sortedByDescending { it.startTime }
                .map { it.id }

            for (workoutId in sortedIds) {
                val details = repository.getWorkoutWithDetails(workoutId) ?: continue
                val workout = details.workout
                val groupName = groupNames[workoutId]?.groupName ?: ""
                val durationMin = if (workout.endTime != null) {
                    ((workout.endTime - workout.startTime) / 60000).toDouble()
                } else 0.0

                if (details.exercises.isEmpty()) {
                    rows.add(listOf(
                        Cell.Str(dateFormat.format(Date(workout.startTime))),
                        Cell.Str(workout.workoutName ?: workout.routineName ?: ""),
                        Cell.Str(workout.routineName ?: ""),
                        Cell.Str(groupName),
                        Cell.Num(durationMin),
                        Cell.Str(""), Cell.Str(""), Cell.Str(""),
                        Cell.Str(""), Cell.Str(""), Cell.Str(""),
                        Cell.Str(""), Cell.Str(""), Cell.Str("")
                    ))
                    continue
                }

                for (ex in details.exercises) {
                    val exercise = repository.getExerciseById(ex.workoutExercise.exerciseId)
                    val exName = exercise?.name ?: context.getString(R.string.unknown_exercise)
                    val muscle = exercise?.muscleGroup?.let { context.getString(it.labelRes) } ?: ""
                    val equipment = exercise?.equipment?.let { context.getString(it.labelRes) } ?: ""

                    if (ex.sets.isEmpty()) {
                        rows.add(listOf(
                            Cell.Str(dateFormat.format(Date(workout.startTime))),
                            Cell.Str(workout.workoutName ?: workout.routineName ?: ""),
                            Cell.Str(workout.routineName ?: ""),
                            Cell.Str(groupName),
                            Cell.Num(durationMin),
                            Cell.Str(exName),
                            Cell.Str(muscle),
                            Cell.Str(equipment),
                            Cell.Str(""), Cell.Str(""), Cell.Str(""),
                            Cell.Str(""), Cell.Str(""), Cell.Str("")
                        ))
                        continue
                    }

                    for (set in ex.sets) {
                        val displayWeight = kgToDisplay(set.weightKg, weightUnit)
                        rows.add(listOf(
                            Cell.Str(dateFormat.format(Date(workout.startTime))),
                            Cell.Str(workout.workoutName ?: workout.routineName ?: ""),
                            Cell.Str(workout.routineName ?: ""),
                            Cell.Str(groupName),
                            Cell.Num(durationMin),
                            Cell.Str(exName),
                            Cell.Str(muscle),
                            Cell.Str(equipment),
                            Cell.Num(set.setNumber.toDouble()),
                            // Float→Double would export 60.3 as 60.29999923706055.
                            Cell.Num(Math.round(displayWeight * 100.0) / 100.0),
                            Cell.Num(set.reps.toDouble()),
                            if (set.rpe != null) Cell.Num(set.rpe.toDouble()) else Cell.Str(""),
                            Cell.Str(context.getString(set.setType.labelRes)),
                            Cell.Str(if (set.completedAt > 0) timeFormat.format(Date(set.completedAt)) else "")
                        ))
                    }
                }
            }

        val exportsDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val filename = "strongest_history_${System.currentTimeMillis()}.xlsx"
        val file = File(exportsDir, filename)
        file.outputStream().use { out ->
            XlsxWriter.write(out, context.getString(R.string.xlsx_sheet_name), header, rows)
        }

        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
    }

    private fun startShareIntent(context: Context, uri: android.net.Uri) {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.share_history_subject))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, context.getString(R.string.share_history)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}

private fun buildSummaries(rows: List<HistorySetRow>): Map<Long, WorkoutSummary> {
    if (rows.isEmpty()) return emptyMap()

    // Warm-ups are excluded from the card's volume and set count so History agrees with the
    // Progress tab, which filters them in SQL. The workout detail view still lists them.
    val workingRows = rows.excludingWarmUps()
    val byWorkout = workingRows.groupBy { it.workoutId }
    val prsByWorkout = computeAllWorkoutPrs(workingRows)
    val result = mutableMapOf<Long, WorkoutSummary>()

    for ((workoutId, wrows) in byWorkout) {
        var volume = 0f
        val bestPerEx = mutableMapOf<Long, HistoryExerciseSummary>()
        for ((exId, exRows) in wrows.groupBy { it.exerciseId }) {
            val name = exRows.first().exerciseName
            val setCount = exRows.count { it.setId != null }
            // Skip exercises with no completed sets (e.g. all sets discarded on finish).
            if (setCount == 0) continue
            var bestW = 0f
            var bestReps = 0
            for (r in exRows) {
                val w = r.weightKg ?: continue
                val reps = r.reps ?: 0
                if (r.countsTowardVolume()) volume += w * reps
                if (w > bestW || (w == bestW && reps > bestReps)) {
                    bestW = w
                    bestReps = reps
                }
            }
            bestPerEx[exId] = HistoryExerciseSummary(
                exerciseId = exId,
                exerciseName = name,
                setCount = setCount,
                bestWeightKg = bestW,
                bestReps = bestReps,
                muscleGroup = exRows.first().muscleGroup
            )
        }

        result[workoutId] = WorkoutSummary(
            workoutId = workoutId,
            totalVolumeKg = volume,
            exercises = bestPerEx.values.sortedBy { it.exerciseName },
            prs = prsByWorkout[workoutId].orEmpty()
        )
    }
    return result
}
