package com.strongest.app.ui.progress

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.strongest.app.R
import com.strongest.app.data.db.CardioSummary
import com.strongest.app.data.db.MuscleVolume
import com.strongest.app.data.db.PersonalRecord
import com.strongest.app.data.db.VolumeByDate
import com.strongest.app.data.db.WorkoutsPerDay
import com.strongest.app.data.model.Equipment
import com.strongest.app.data.model.MuscleGroup
import com.strongest.app.data.repository.SettingsRepository
import com.strongest.app.data.repository.WeightUnit
import com.strongest.app.data.repository.WorkoutRepository
import com.strongest.app.utils.WorkoutPrInfo
import com.strongest.app.utils.addDays
import com.strongest.app.utils.computeAllWorkoutPrs
import com.strongest.app.utils.localDayStart
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.ceil
import javax.inject.Inject

/** A preset counts back [days] from today; [CUSTOM] uses the days the user picked. */
enum class ProgressRange(val days: Int?, @StringRes val labelRes: Int) {
    DAYS_7(7, R.string.range_7d),
    DAYS_30(30, R.string.range_30d),
    DAYS_182(182, R.string.range_6m),
    DAYS_365(365, R.string.range_1y),
    CUSTOM(null, R.string.range_custom)
}

enum class ProgressMetric(@StringRes val labelRes: Int) {
    SETS(R.string.progress_metric_sets),
    WEIGHT(R.string.progress_metric_weight),
    WORKOUTS(R.string.progress_metric_workouts),
    PRS(R.string.progress_metric_prs)
}

/** How many PRs were set on one local calendar day. */
data class PrsPerDay(val dayStart: Long, val count: Int)

/** One recovering primary muscle: hours left until recovered and how far along it is (0..1). */
data class MuscleRecovery(
    val muscleGroup: MuscleGroup,
    val hoursRemaining: Int,
    val fractionRecovered: Float
)

/** One primary muscle past its recovery window; [lastTrained] is null when it was never trained. */
data class MuscleReady(
    val muscleGroup: MuscleGroup,
    val lastTrained: Long?
)

data class ProgressUiState(
    val isLoading: Boolean = false,
    val range: ProgressRange = ProgressRange.DAYS_30,
    /** First and last local day (midnight) the charts cover, both inclusive. */
    val startDay: Long = 0L,
    val endDay: Long = 0L,
    /** Local day of the first finished workout — the earliest a custom range can start. */
    val firstDataDay: Long? = null,
    val metric: ProgressMetric = ProgressMetric.SETS,
    val personalRecords: List<PersonalRecord> = emptyList(),
    val volumeByDay: List<VolumeByDate> = emptyList(),
    val workoutsPerDay: List<WorkoutsPerDay> = emptyList(),
    val prsPerDay: List<PrsPerDay> = emptyList(),
    val muscleVolume: List<MuscleVolume> = emptyList(),
    /** Cardio is kept out of every sets/volume/muscle chart and summarised here instead. */
    val cardio: List<CardioSummary> = emptyList(),
    val recoveringMuscles: List<MuscleRecovery> = emptyList(),
    /** Longest rested first, never-trained muscles last. */
    val readyMuscles: List<MuscleReady> = emptyList(),
    /** The muscle the whole tab is focused on: highlighted in every chart, and the PR filter. */
    val selectedMuscle: MuscleGroup? = null,
    val prEquipmentFilter: Equipment? = null
)

@HiltViewModel
class ProgressViewModel @Inject constructor(
    private val repository: WorkoutRepository,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private val _state = MutableStateFlow(ProgressUiState())
    val state: StateFlow<ProgressUiState> = _state.asStateFlow()

    val weightUnit: StateFlow<WeightUnit> = settingsRepository.settingsFlow
        .map { it.weightUnit }
        .stateIn(viewModelScope, SharingStarted.Lazily, WeightUnit.KG)

    /** Which body to draw on the heatmap; unset profiles get the male figure. */
    val bodyFigure: StateFlow<BodyFigure> = settingsRepository.settingsFlow
        .map { it.userSex.toBodyFigure() }
        .stateIn(viewModelScope, SharingStarted.Lazily, BodyFigure.MALE)

    init {
        loadAll()
    }

    fun setRange(range: ProgressRange) {
        val days = range.days ?: return // CUSTOM goes through setCustomRange
        if (range == _state.value.range) return
        val today = localDayStart(System.currentTimeMillis())
        val start = addDays(today, -(days - 1))
        _state.update { it.copy(range = range, startDay = start, endDay = today) }
        loadRanged()
    }

    /** Show [startDay]..[endDay] (local midnights, both inclusive). */
    fun setCustomRange(startDay: Long, endDay: Long) {
        val start = localDayStart(minOf(startDay, endDay))
        val end = localDayStart(maxOf(startDay, endDay))
        _state.update { it.copy(range = ProgressRange.CUSTOM, startDay = start, endDay = end) }
        loadRanged()
    }

    fun setMetric(metric: ProgressMetric) {
        if (metric == _state.value.metric) return
        _state.update { it.copy(metric = metric) }
    }

    /** Focus the tab on a muscle; selecting the current one clears the focus. */
    fun selectMuscle(group: MuscleGroup?) {
        _state.update { it.copy(selectedMuscle = if (it.selectedMuscle == group) null else group) }
    }

    fun setPrEquipmentFilter(equipment: Equipment?) {
        _state.update { it.copy(prEquipmentFilter = equipment) }
    }

    fun refresh() {
        loadAll()
    }

    private fun loadAll() {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true) }
            val firstDataDay = repository.getFirstWorkoutStart()?.let { localDayStart(it) }
            _state.update { st ->
                // A preset always ends today, so re-anchor it in case the date rolled over.
                val days = st.range.days
                if (days == null) st.copy(firstDataDay = firstDataDay)
                else {
                    val today = localDayStart(System.currentTimeMillis())
                    st.copy(
                        firstDataDay = firstDataDay,
                        startDay = addDays(today, -(days - 1)),
                        endDay = today
                    )
                }
            }
            val prs = repository.getAllPersonalRecords()
            _state.update { it.copy(personalRecords = prs) }
            loadRecovery()
            loadRanged()
        }
    }

    /** Recovery is independent of the selected range — it's based on when each muscle was last trained. */
    private suspend fun loadRecovery() {
        val recoveryByMuscle = settingsRepository.settingsFlow.first().recoveryHoursByMuscle
        val lastTrainedByMuscle = repository.getMuscleLastTrained().mapNotNull { row ->
            runCatching { MuscleGroup.valueOf(row.muscleGroup) }.getOrNull()?.let { it to row.lastTrained }
        }.toMap()
        val now = System.currentTimeMillis()
        val recovering = mutableListOf<MuscleRecovery>()
        val ready = mutableListOf<MuscleReady>()
        // Only muscle groups that have a configured recovery window are tracked.
        for ((mg, hours) in recoveryByMuscle) {
            val lastTrained = lastTrainedByMuscle[mg]
            val windowMs = hours * 3600_000L
            val elapsed = lastTrained?.let { now - it }
            // A start time in the future (clock changed) says nothing either way; leave it out.
            if (elapsed != null && elapsed < 0) continue
            if (elapsed != null && elapsed < windowMs) {
                recovering += MuscleRecovery(
                    muscleGroup = mg,
                    hoursRemaining = ceil((windowMs - elapsed) / 3600_000.0).toInt(),
                    fractionRecovered = (elapsed.toFloat() / windowMs).coerceIn(0f, 1f)
                )
            } else {
                ready += MuscleReady(mg, lastTrained)
            }
        }
        _state.update {
            it.copy(
                recoveringMuscles = recovering.sortedByDescending { r -> r.hoursRemaining }, // least recovered first
                // Longest rested first, so the top of the list is what's most due; nulls sort last.
                readyMuscles = ready.sortedWith(compareBy(nullsLast()) { r -> r.lastTrained })
            )
        }
    }

    private fun loadRanged() {
        viewModelScope.launch {
            // Align the query to the same calendar-day boundaries the chart uses. The end is the
            // start of the day after endDay.
            val startDate = _state.value.startDay
            val endDate = addDays(_state.value.endDay, 1)
            val volume = repository.getVolumeByDate(startDate, endDate)
            val muscle = repository.getMuscleVolume(startDate, endDate)
            val perDay = repository.getWorkoutsPerDay(startDate, endDate)
            val cardio = repository.getCardioSummary(startDate, endDate)
            val prs = prsInRange(startDate, endDate)
            // Aggregate volume/sets per local calendar day so the chart can sit on a continuous
            // day axis (multiple workouts on one day collapse into a single point).
            val volumeByDay = volume
                .groupBy { localDayStart(it.date) }
                .map { (day, rows) ->
                    VolumeByDate(
                        date = day,
                        totalVolumeKg = rows.sumOf { it.totalVolumeKg.toDouble() }.toFloat(),
                        totalSets = rows.sumOf { it.totalSets }
                    )
                }
                .sortedBy { it.date }
            _state.update {
                it.copy(
                    isLoading = false,
                    volumeByDay = volumeByDay,
                    muscleVolume = withPrCounts(muscle, prs),
                    workoutsPerDay = perDay,
                    prsPerDay = prs
                        .groupBy { localDayStart(it.first) }
                        .map { (day, dayPrs) -> PrsPerDay(day, dayPrs.size) }
                        .sortedBy { it.dayStart },
                    cardio = cardio
                )
            }
        }
    }

    /**
     * Every PR set in [startDate, endDate), paired with its workout's start time. PRs are judged
     * against the whole history, so all rows are loaded and the range applied afterwards. Cardio
     * stays out, like everywhere else on this tab.
     */
    private suspend fun prsInRange(startDate: Long, endDate: Long): List<Pair<Long, WorkoutPrInfo>> {
        val rows = repository.getAllCompletedHistoryRows().first()
        val startByWorkout = rows.associate { it.workoutId to it.workoutStartTime }
        return computeAllWorkoutPrs(rows).flatMap { (workoutId, prs) ->
            val start = startByWorkout[workoutId] ?: return@flatMap emptyList()
            if (start < startDate || start >= endDate) return@flatMap emptyList()
            prs.filter { it.muscleGroup != MuscleGroup.CARDIO.name }.map { start to it }
        }
    }

    /** Adds each muscle's PR count; a workout's volume PR has no muscle and isn't counted here. */
    private fun withPrCounts(
        muscle: List<MuscleVolume>,
        prs: List<Pair<Long, WorkoutPrInfo>>
    ): List<MuscleVolume> {
        val counts = prs.mapNotNull { it.second.muscleGroup }.groupingBy { it }.eachCount()
        val withCounts = muscle.map { it.copy(prCount = counts[it.muscleGroup] ?: 0) }
        val missing = counts.filterKeys { name -> muscle.none { it.muscleGroup == name } }
            .map { (name, count) -> MuscleVolume(name, 0f, 0f, 0, prCount = count) }
        return withCounts + missing
    }
}
