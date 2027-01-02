package com.strongest.app

import android.content.Context
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceTimeBy
import com.strongest.app.utils.RestTimer
import com.strongest.app.utils.CardioTimer
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import com.strongest.app.data.db.RoutineWithExercisesAndSets
import com.strongest.app.data.model.Equipment
import com.strongest.app.data.model.Exercise
import com.strongest.app.data.model.ExerciseType
import com.strongest.app.data.model.ExerciseNote
import com.strongest.app.data.model.MuscleGroup
import com.strongest.app.data.model.Routine
import com.strongest.app.data.model.RoutineExercise
import com.strongest.app.data.model.RoutineSet
import com.strongest.app.data.model.SetLog
import com.strongest.app.data.model.SetType
import com.strongest.app.data.model.Workout
import com.strongest.app.data.model.WorkoutExercise
import com.strongest.app.data.repository.AppSettings
import com.strongest.app.data.repository.SettingsRepository
import com.strongest.app.data.repository.WorkoutRepository
import com.strongest.app.data.repository.WorkoutWithDetails
import com.strongest.app.data.repository.WorkoutExerciseWithSets
import com.strongest.app.ui.navigation.WarmUpSetSpec
import com.strongest.app.ui.workout.ActiveWorkoutViewModel
import com.strongest.app.utils.ProgressionConfig
import com.strongest.app.utils.ProgressionSession
import com.strongest.app.utils.ProgressionSet
import com.strongest.app.utils.SuggestionKind
import com.strongest.app.utils.WorkoutNotificationBus
import com.strongest.app.utils.WorkoutNotificationState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyMap
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ActiveWorkoutViewModelTest {

    private lateinit var dispatcher: TestDispatcher
    private lateinit var repository: WorkoutRepository
    private lateinit var settingsRepository: SettingsRepository

    @Before
    fun setUp() {
        dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        repository = mock(WorkoutRepository::class.java)
        settingsRepository = mock(SettingsRepository::class.java)
        `when`(settingsRepository.settingsFlow).thenReturn(
            flowOf(AppSettings(workoutNotificationEnabled = false))
        )
        `when`(repository.observeWorkout(anyLong())).thenReturn(flowOf(Workout()))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun exercise(id: Long, name: String) = Exercise(
        id = id,
        name = name,
        muscleGroup = MuscleGroup.CHEST,
        equipment = Equipment.BARBELL,
        type = ExerciseType.COMPOUND
    )

    /**
     * Regression: deleting a set renumbered only the UI state, so the DB kept the pre-delete
     * numbers (1, 3, 4). Those resurfaced on reload, misaligned the previous-session hints
     * (looked up by setNumber) and carried the gaps into exports.
     */
    @Test
    fun `deleting a set persists the renumbering of the sets after it`() = runTest(dispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = ActiveWorkoutViewModel(repository, settingsRepository, context)
        advanceUntilIdle()

        seedWorkoutWithThreeSets(vm)
        advanceUntilIdle()
        assertEquals(listOf(1, 2, 3), vm.state.value.workoutExercises.single().sets.map { it.setNumber })

        // Drop the middle set.
        vm.deleteSet(workoutExerciseId = 10L, setUiKey = vm.state.value.workoutExercises.single().sets[1].uiKey)
        advanceUntilIdle()

        val sets = vm.state.value.workoutExercises.single().sets
        assertEquals(listOf(1000L, 1002L), sets.map { it.setId })
        assertEquals(listOf(1, 2), sets.map { it.setNumber })

        // The delete call itself is not argument-matched: deleteSet builds its SetLog without a
        // completedAt, so that field defaults to "now" and cannot be predicted. The renumbering
        // below is what this test is guarding anyway.
        // ...and the set that followed it is written back as set 2, not left as set 3.
        verify(repository).updateSet(
            SetLog(
                id = 1002L,
                workoutExerciseId = 10L,
                setNumber = 2,
                weightKg = 100f,
                reps = 4,
                rpe = null,
                setType = SetType.NORMAL,
                restSeconds = 150,
                completedAt = 0L
            )
        )
    }

    /**
     * Regression (Play crash, 1.0.9): a swipe-delete that landed after its set was already gone
     * carried a stale position, and deleteSet crashed with IndexOutOfBoundsException (or, with
     * more sets left, deleted the wrong one). Deleting the same set twice now only deletes it once.
     */
    @Test
    fun `deleting a set that is already gone changes nothing`() = runTest(dispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = ActiveWorkoutViewModel(repository, settingsRepository, context)
        advanceUntilIdle()

        seedWorkoutWithThreeSets(vm)
        advanceUntilIdle()
        val lastKey = vm.state.value.workoutExercises.single().sets.last().uiKey

        // Two swipe-deletes of the last set, the second before the first has finished.
        vm.deleteSet(workoutExerciseId = 10L, setUiKey = lastKey)
        vm.deleteSet(workoutExerciseId = 10L, setUiKey = lastKey)
        advanceUntilIdle()
        // And one after it has.
        vm.deleteSet(workoutExerciseId = 10L, setUiKey = lastKey)
        advanceUntilIdle()

        val sets = vm.state.value.workoutExercises.single().sets
        assertEquals(listOf(1000L, 1001L), sets.map { it.setId })
        assertEquals(listOf(1, 2), sets.map { it.setNumber })
    }

    /** Two different sets deleted in quick succession: both go, neither comes back. */
    @Test
    fun `deleting two sets in quick succession removes both`() = runTest(dispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = ActiveWorkoutViewModel(repository, settingsRepository, context)
        advanceUntilIdle()

        seedWorkoutWithThreeSets(vm)
        advanceUntilIdle()
        val keys = vm.state.value.workoutExercises.single().sets.map { it.uiKey }

        vm.deleteSet(workoutExerciseId = 10L, setUiKey = keys[0])
        vm.deleteSet(workoutExerciseId = 10L, setUiKey = keys[2])
        advanceUntilIdle()

        val sets = vm.state.value.workoutExercises.single().sets
        assertEquals(listOf(1001L), sets.map { it.setId })
        assertEquals(listOf(1), sets.map { it.setNumber })
    }

    /** Stubs one ongoing exercise carrying three sets, so a middle delete has a tail to renumber. */
    private suspend fun seedWorkoutWithThreeSets(vm: ActiveWorkoutViewModel, workoutId: Long = 5L) {
        val workout = Workout(
            id = workoutId,
            routineId = null,
            routineName = null,
            workoutName = "Workout",
            startTime = 1000L,
            endTime = null,
            isOngoing = true
        )
        `when`(repository.getWorkoutById(workoutId)).thenReturn(workout)
        `when`(repository.getWorkoutWithDetails(workoutId)).thenReturn(
            WorkoutWithDetails(
                workout = workout,
                exercises = listOf(
                    WorkoutExerciseWithSets(
                        workoutExercise = WorkoutExercise(
                            id = 10L,
                            workoutId = workoutId,
                            exerciseId = 1L,
                            orderIndex = 0
                        ),
                        sets = listOf(
                            SetLog(1000L, 10L, 1, 80f, 8, null, SetType.NORMAL, 90, 0L),
                            SetLog(1001L, 10L, 2, 90f, 6, null, SetType.NORMAL, 90, 0L),
                            SetLog(1002L, 10L, 3, 100f, 4, null, SetType.NORMAL, 150, 0L)
                        )
                    )
                )
            )
        )
        `when`(repository.getExerciseById(1L)).thenReturn(exercise(1L, "Exercise 1"))
        `when`(repository.getPreviousSessionSets(1L)).thenReturn(emptyList())
        `when`(repository.getProgressionSessions(1L)).thenReturn(emptyList())
        `when`(repository.getNote(1L)).thenReturn(null)

        vm.loadWorkout(workoutId)
    }

    @Test
    fun `adding warm-up sets again replaces the previous ones instead of stacking them`() = runTest(dispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = ActiveWorkoutViewModel(repository, settingsRepository, context)
        advanceUntilIdle()

        seedWorkout(vm, pairs = listOf(1L to 10L))
        advanceUntilIdle()

        `when`(repository.logSet(10L, 1, 40f, 8, null, SetType.WARM_UP, 90, 0L)).thenReturn(500L)
        `when`(repository.logSet(10L, 2, 56f, 5, null, SetType.WARM_UP, 90, 0L)).thenReturn(501L)
        vm.addWarmUpSets(10L, listOf(WarmUpSetSpec(40f, 8), WarmUpSetSpec(56f, 5)))
        advanceUntilIdle()
        assertEquals(listOf(500L, 501L, 1000L), vm.state.value.workoutExercises.single().sets.map { it.setId })

        // The user reopens the calculator and adds a different ramp.
        `when`(repository.logSet(10L, 1, 45f, 8, null, SetType.WARM_UP, 90, 0L)).thenReturn(600L)
        `when`(repository.logSet(10L, 2, 60f, 5, null, SetType.WARM_UP, 90, 0L)).thenReturn(601L)
        vm.addWarmUpSets(10L, listOf(WarmUpSetSpec(45f, 8), WarmUpSetSpec(60f, 5)))
        advanceUntilIdle()

        val sets = vm.state.value.workoutExercises.single().sets
        // Two warm-ups, not four: the first pair was replaced, not prepended to.
        assertEquals(listOf(600L, 601L, 1000L), sets.map { it.setId })
        assertEquals(listOf(1, 2, 3), sets.map { it.setNumber })
        assertEquals(
            listOf(SetType.WARM_UP, SetType.WARM_UP, SetType.NORMAL),
            sets.map { it.setType }
        )
    }

    @Test
    fun `replacing warm-up sets keeps ones the user already completed`() = runTest(dispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = ActiveWorkoutViewModel(repository, settingsRepository, context)
        advanceUntilIdle()

        seedWorkoutWithCompletedWarmUp(vm)
        advanceUntilIdle()
        assertEquals(listOf(900L, 1000L), vm.state.value.workoutExercises.single().sets.map { it.setId })

        `when`(repository.logSet(10L, 2, 45f, 8, null, SetType.WARM_UP, 90, 0L)).thenReturn(600L)
        vm.addWarmUpSets(10L, listOf(WarmUpSetSpec(45f, 8)))
        advanceUntilIdle()

        val sets = vm.state.value.workoutExercises.single().sets
        // The completed warm-up is work that actually happened, so it survives the replace.
        assertEquals(listOf(900L, 600L, 1000L), sets.map { it.setId })
        assertEquals(listOf(1, 2, 3), sets.map { it.setNumber })
        assertTrue(sets.first().isCompleted)
    }

    /** Stubs an exercise whose first set is a warm-up the user has already completed. */
    private suspend fun seedWorkoutWithCompletedWarmUp(vm: ActiveWorkoutViewModel, workoutId: Long = 5L) {
        val workout = Workout(
            id = workoutId,
            routineId = null,
            routineName = null,
            workoutName = "Workout",
            startTime = 1000L,
            endTime = null,
            isOngoing = true
        )
        `when`(repository.getWorkoutById(workoutId)).thenReturn(workout)
        `when`(repository.getWorkoutWithDetails(workoutId)).thenReturn(
            WorkoutWithDetails(
                workout = workout,
                exercises = listOf(
                    WorkoutExerciseWithSets(
                        workoutExercise = WorkoutExercise(
                            id = 10L,
                            workoutId = workoutId,
                            exerciseId = 1L,
                            orderIndex = 0
                        ),
                        sets = listOf(
                            SetLog(900L, 10L, 1, 40f, 8, null, SetType.WARM_UP, 90, 12345L),
                            SetLog(1000L, 10L, 2, 80f, 8, null, SetType.NORMAL, 90, 0L)
                        )
                    )
                )
            )
        )
        `when`(repository.getExerciseById(1L)).thenReturn(exercise(1L, "Exercise 1"))
        `when`(repository.getPreviousSessionSets(1L)).thenReturn(emptyList())
        `when`(repository.getProgressionSessions(1L)).thenReturn(emptyList())
        `when`(repository.getNote(1L)).thenReturn(null)

        vm.loadWorkout(workoutId)
    }

    /** Stubs an ongoing workout (pairs of exerciseId to workoutExerciseId) and loads it into the ViewModel. */
    private suspend fun seedWorkout(
        vm: ActiveWorkoutViewModel,
        workoutId: Long = 5L,
        routineId: Long? = null,
        pairs: List<Pair<Long, Long>>
    ) {
        val workout = Workout(
            id = workoutId,
            routineId = routineId,
            routineName = routineId?.let { "Routine $it" },
            workoutName = "Workout",
            startTime = 1000L,
            endTime = null,
            isOngoing = true
        )
        `when`(repository.getWorkoutById(workoutId)).thenReturn(workout)

        val details = WorkoutWithDetails(
            workout = workout,
            exercises = pairs.mapIndexed { idx, [exerciseId, workoutExerciseId] ->
                WorkoutExerciseWithSets(
                    workoutExercise = WorkoutExercise(
                        id = workoutExerciseId,
                        workoutId = workoutId,
                        exerciseId = exerciseId,
                        orderIndex = idx
                    ),
                    sets = listOf(
                        SetLog(
                            id = workoutExerciseId * 100,
                            workoutExerciseId = workoutExerciseId,
                            setNumber = 1,
                            weightKg = 80f,
                            reps = 8,
                            setType = SetType.NORMAL,
                            restSeconds = 90,
                            completedAt = 0L
                        )
                    )
                )
            }
        )
        `when`(repository.getWorkoutWithDetails(workoutId)).thenReturn(details)

        pairs.forEach { [exerciseId, _] ->
            `when`(repository.getExerciseById(exerciseId))
                .thenReturn(exercise(exerciseId, "Exercise $exerciseId"))
            `when`(repository.getPreviousSessionSets(exerciseId)).thenReturn(emptyList())
            `when`(repository.getProgressionSessions(exerciseId)).thenReturn(emptyList())
            `when`(repository.getNote(exerciseId))
                .thenReturn(ExerciseNote(exerciseId = exerciseId, noteText = "Note for $exerciseId", updatedAt = 1000L))
        }
        `when`(repository.logSet(10L, 1, 0f, 0, null, SetType.NORMAL, 150, 0L)).thenReturn(42L)

        vm.loadWorkout(workoutId)
    }

    @Test
    fun `replacing an exercise loads the new exercise note`() = runTest(dispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = ActiveWorkoutViewModel(repository, settingsRepository, context)
        advanceUntilIdle()

        seedWorkout(vm, pairs = listOf(1L to 10L))
        advanceUntilIdle()
        assertEquals("Exercise 1", vm.state.value.workoutExercises.single().exerciseName)
        assertEquals("Note for 1", vm.state.value.workoutExercises.single().noteText)

        `when`(repository.getExerciseById(2L)).thenReturn(exercise(2L, "Bench Press"))
        `when`(repository.getPreviousSessionSets(2L)).thenReturn(emptyList())
        `when`(repository.getProgressionSessions(2L)).thenReturn(emptyList())
        `when`(repository.getNote(2L))
            .thenReturn(ExerciseNote(exerciseId = 2L, noteText = "Keep elbows tucked", updatedAt = 2000L))

        vm.replaceExercise(10L, 2L)
        advanceUntilIdle()

        val replaced = vm.state.value.workoutExercises.single()
        assertEquals(2L, replaced.exerciseId)
        assertEquals("Bench Press", replaced.exerciseName)
        assertEquals("Keep elbows tucked", replaced.noteText)
    }

    @Test
    fun `replacing an exercise clears the note when the new exercise has none`() = runTest(dispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = ActiveWorkoutViewModel(repository, settingsRepository, context)
        advanceUntilIdle()

        seedWorkout(vm, pairs = listOf(1L to 10L))
        advanceUntilIdle()
        assertEquals("Exercise 1", vm.state.value.workoutExercises.single().exerciseName)
        assertEquals("Note for 1", vm.state.value.workoutExercises.single().noteText)

        `when`(repository.getExerciseById(2L)).thenReturn(exercise(2L, "Bench Press"))
        `when`(repository.getPreviousSessionSets(2L)).thenReturn(emptyList())
        `when`(repository.getProgressionSessions(2L)).thenReturn(emptyList())
        `when`(repository.getNote(2L)).thenReturn(null)

        vm.replaceExercise(10L, 2L)
        advanceUntilIdle()

        val replaced = vm.state.value.workoutExercises.single()
        assertEquals(2L, replaced.exerciseId)
        assertEquals("", replaced.noteText)
    }

    /** A finished workout that was left running: started at 1000, ended seven hours later. */
    private suspend fun seedFinishedWorkout(vm: ActiveWorkoutViewModel): Workout {
        val workout = Workout(id = 5L, workoutName = "Workout", startTime = 1000L, endTime = 1000L + 7 * HOUR, isOngoing = false)
        `when`(repository.getWorkoutById(5L)).thenReturn(workout)
        vm.loadCompletedWorkout(5L)
        return workout
    }

    @Test
    fun `editing a finished workout's end time shortens it`() = runTest(dispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = ActiveWorkoutViewModel(repository, settingsRepository, context)
        advanceUntilIdle()
        val workout = seedFinishedWorkout(vm)
        advanceUntilIdle()

        vm.updateWorkoutEndTime(1000L + HOUR)
        advanceUntilIdle()

        verify(repository).updateWorkout(workout.copy(endTime = 1000L + HOUR))
        assertEquals(1000L + HOUR, vm.state.value.endTime)
        assertEquals(1000L, vm.state.value.startTime)
    }

    @Test
    fun `an end time before the start is moved up to the start`() = runTest(dispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = ActiveWorkoutViewModel(repository, settingsRepository, context)
        advanceUntilIdle()
        val workout = seedFinishedWorkout(vm)
        advanceUntilIdle()

        vm.updateWorkoutEndTime(500L)
        advanceUntilIdle()

        verify(repository).updateWorkout(workout.copy(endTime = 1000L))
        assertEquals(1000L, vm.state.value.endTime)
    }

    /** Loads workout 5 with one cardio exercise (workoutExercise 10): one set, level 5 for 20:00. */
    private suspend fun seedCardioWorkout(vm: ActiveWorkoutViewModel, restSeconds: Int = 0) {
        val workout = Workout(id = 5L, workoutName = "Workout", startTime = 1000L, isOngoing = true)
        `when`(repository.getWorkoutById(5L)).thenReturn(workout)
        `when`(repository.getWorkoutWithDetails(5L)).thenReturn(
            WorkoutWithDetails(
                workout = workout,
                exercises = listOf(
                    WorkoutExerciseWithSets(
                        workoutExercise = WorkoutExercise(id = 10L, workoutId = 5L, exerciseId = 1L, orderIndex = 0),
                        sets = listOf(SetLog(1000L, 10L, 1, 5f, 1200, null, SetType.NORMAL, restSeconds, 0L))
                    )
                )
            )
        )
        `when`(repository.getExerciseById(1L)).thenReturn(
            exercise(1L, "Bike").copy(muscleGroup = MuscleGroup.CARDIO)
        )
        `when`(repository.getPreviousSessionSets(1L)).thenReturn(emptyList())
        `when`(repository.getNote(1L)).thenReturn(null)
        vm.loadWorkout(5L)
    }

    /** Regression (#97): a cardio set showed in the notification as "5 kg × 1200". */
    @Test
    fun `a cardio set reaches the notification as cardio`() = runTest(dispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = ActiveWorkoutViewModel(repository, settingsRepository, context)
        advanceUntilIdle()
        seedCardioWorkout(vm)
        advanceUntilIdle()

        val state = WorkoutNotificationBus.state.value as WorkoutNotificationState.SetReady
        assertTrue(state.isCardio)
        assertEquals(5f, state.weightKg)
        assertEquals(1200, state.reps)
        WorkoutNotificationBus.clear()
    }

    @Test
    fun `a timed cardio set is logged with the time it actually ran`() = runTest(dispatcher) {
        CardioTimer.now = { dispatcher.scheduler.currentTime }
        try {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val vm = ActiveWorkoutViewModel(repository, settingsRepository, context)
            advanceUntilIdle()
            seedCardioWorkout(vm, restSeconds = 0)
            advanceUntilIdle()

            vm.startCardioSet(10L, 0)
            // The timer ticks forever, so step the clock rather than running until idle.
            advanceTimeBy(600.seconds); runCurrent()
            assertEquals(1000L, vm.state.value.cardioTimer?.setId)
            assertTrue(WorkoutNotificationBus.state.value is WorkoutNotificationState.CardioRunning)

            vm.finishCardioSet()
            advanceUntilIdle()

            val set = vm.state.value.workoutExercises.single().sets.single()
            assertTrue(set.isCompleted)
            assertEquals(600, set.reps)
            assertNull(CardioTimer.state.value)
            // No rest is set, so none starts.
            assertNull(RestTimer.state.value)
        } finally {
            CardioTimer.cancel()
            CardioTimer.now = SystemClock::elapsedRealtime
            WorkoutNotificationBus.clear()
        }
    }

    @Test
    fun `new cardio sets get no rest`() = runTest(dispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = ActiveWorkoutViewModel(repository, settingsRepository, context)
        advanceUntilIdle()
        seedCardioWorkout(vm, restSeconds = 0)
        advanceUntilIdle()
        // Rest 0: only stubbed for the rest cardio should get, so anything else fails the test.
        `when`(repository.logSet(10L, 2, 5f, 1200, null, SetType.NORMAL, 0, 0L)).thenReturn(1001L)

        vm.addSet(10L)
        advanceUntilIdle()

        assertEquals(listOf(0, 0), vm.state.value.workoutExercises.single().sets.map { it.restSeconds })
    }

    /**
     * Regression: saving an empty workout as a new routine created the routine but left the
     * workout unlinked, so history kept the generic name and the routine said it was never done.
     */
    @Test
    fun `saving an empty workout as a new routine links the workout to it`() = runTest(dispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = ActiveWorkoutViewModel(repository, settingsRepository, context)
        advanceUntilIdle()
        seedWorkoutWithThreeSets(vm)
        advanceUntilIdle()
        `when`(repository.saveRoutine(anyString(), anyString(), anyList(), anyMap(), eq(null)))
            .thenReturn(42L)

        vm.saveAsNewRoutineAndFinish("  Push Day ")
        advanceUntilIdle()

        verify(repository).linkWorkoutToRoutine(5L, 42L, "Push Day")
        verify(repository).finishWorkout(5L, "Push Day")
    }

    @Test
    fun `saving a routine workout as a new routine keeps it on its own routine`() = runTest(dispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = ActiveWorkoutViewModel(repository, settingsRepository, context)
        advanceUntilIdle()
        seedWorkout(vm, routineId = 7L, pairs = listOf(1L to 10L))
        advanceUntilIdle()
        `when`(repository.saveRoutine(anyString(), anyString(), anyList(), anyMap(), eq(null)))
            .thenReturn(42L)

        vm.saveAsNewRoutineAndFinish("Push Day")
        advanceUntilIdle()

        verify(repository, never()).linkWorkoutToRoutine(anyLong(), anyLong(), anyString())
    }

    @Test
    fun `update routine sets only when the workout still matches the routine order`() = runTest(dispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = ActiveWorkoutViewModel(repository, settingsRepository, context)
        advanceUntilIdle()

        seedWorkout(vm, routineId = 7L, pairs = listOf(1L to 10L, 2L to 11L))
        advanceUntilIdle()

        `when`(repository.getRoutineWithExercisesAndSets(7L)).thenReturn(
            RoutineWithExercisesAndSets(
                routine = Routine(id = 7L, name = "Routine 7"),
                exercises = listOf(
                    RoutineExercise(id = 70L, routineId = 7L, exerciseId = 1L, orderIndex = 0),
                    RoutineExercise(id = 71L, routineId = 7L, exerciseId = 2L, orderIndex = 1)
                ),
                sets = emptyMap()
            )
        )

        vm.updateRoutineSetsOnlyAndFinish()
        advanceUntilIdle()

        verify(repository).updateRoutineSetsOnly(eq(7L), anyList())
        verify(repository, never()).saveRoutineExercises(anyLong(), anyList(), anyMap())
    }

    @Test
    fun `toggling a set warm-up updates state and persists the set type`() = runTest(dispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = ActiveWorkoutViewModel(repository, settingsRepository, context)
        advanceUntilIdle()

        seedWorkout(vm, pairs = listOf(1L to 10L))
        advanceUntilIdle()
        assertEquals(SetType.NORMAL, vm.state.value.workoutExercises.single().sets.single().setType)

        vm.toggleWarmUp(10L, 0)
        advanceUntilIdle()

        assertEquals(SetType.WARM_UP, vm.state.value.workoutExercises.single().sets.single().setType)
        verify(repository).updateSet(
            SetLog(
                id = 1000L,
                workoutExerciseId = 10L,
                setNumber = 1,
                weightKg = 80f,
                reps = 8,
                rpe = null,
                setType = SetType.WARM_UP,
                restSeconds = 90,
                completedAt = 0L
            )
        )
    }

    @Test
    fun `toggling a set warm-up twice restores the normal type`() = runTest(dispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = ActiveWorkoutViewModel(repository, settingsRepository, context)
        advanceUntilIdle()

        seedWorkout(vm, pairs = listOf(1L to 10L))
        advanceUntilIdle()

        vm.toggleWarmUp(10L, 0)
        vm.toggleWarmUp(10L, 0)
        advanceUntilIdle()

        assertEquals(SetType.NORMAL, vm.state.value.workoutExercises.single().sets.single().setType)
    }

    @Test
    fun `starting a workout from a routine propagates warm-up set types`() = runTest(dispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = ActiveWorkoutViewModel(repository, settingsRepository, context)
        advanceUntilIdle()

        `when`(repository.startWorkout(eq(7L), eq("Routine 7"), anyString())).thenReturn(5L)
        `when`(repository.getRoutineWithExercisesAndSets(7L)).thenReturn(
            RoutineWithExercisesAndSets(
                routine = Routine(id = 7L, name = "Routine 7"),
                exercises = listOf(
                    RoutineExercise(id = 70L, routineId = 7L, exerciseId = 1L, orderIndex = 0)
                ),
                sets = mapOf(
                    70L to listOf(
                        RoutineSet(
                            id = 700L,
                            routineExerciseId = 70L,
                            setNumber = 1,
                            weight = 80f,
                            reps = 8,
                            restSeconds = 90,
                            setType = SetType.WARM_UP
                        )
                    )
                )
            )
        )
        `when`(repository.getExerciseById(1L)).thenReturn(exercise(1L, "Exercise 1"))
        `when`(repository.getPreviousSessionSets(1L)).thenReturn(emptyList())
        `when`(repository.getProgressionSessions(1L)).thenReturn(emptyList())
        `when`(repository.addExerciseToWorkout(5L, 1L, 0)).thenReturn(10L)
        `when`(repository.getNote(1L)).thenReturn(null)
        `when`(repository.logSet(10L, 1, 80f, 8, null, SetType.WARM_UP, 150, 0L)).thenReturn(100L)

        vm.startWorkoutFromRoutine(7L)
        advanceUntilIdle()

        verify(repository).logSet(10L, 1, 80f, 8, null, SetType.WARM_UP, 150, 0L)
        assertEquals(SetType.WARM_UP, vm.state.value.workoutExercises.single().sets.single().setType)
    }

    /** A routine with two 60 kg × 10 sets, last done at 60 kg × 12, 12 @ RPE 8 in this routine. */
    private suspend fun stubRoutineWithProgressionHistory() {
        `when`(repository.startWorkout(eq(7L), eq("Routine 7"), anyString())).thenReturn(5L)
        `when`(repository.getRoutineWithExercisesAndSets(7L)).thenReturn(
            RoutineWithExercisesAndSets(
                routine = Routine(id = 7L, name = "Routine 7"),
                exercises = listOf(
                    RoutineExercise(id = 70L, routineId = 7L, exerciseId = 1L, orderIndex = 0)
                ),
                sets = mapOf(
                    70L to listOf(
                        RoutineSet(id = 700L, routineExerciseId = 70L, setNumber = 1, weight = 60f, reps = 10),
                        RoutineSet(id = 701L, routineExerciseId = 70L, setNumber = 2, weight = 60f, reps = 10)
                    )
                )
            )
        )
        `when`(repository.getExerciseById(1L)).thenReturn(exercise(1L, "Exercise 1"))
        `when`(repository.getPreviousSessionSets(1L)).thenReturn(emptyList())
        `when`(repository.getProgressionSessions(1L)).thenReturn(
            listOf(
                ProgressionSession(
                    workoutId = 3L,
                    routineId = 7L,
                    startTime = System.currentTimeMillis() - 2L * 24 * 60 * 60 * 1000,
                    sets = listOf(
                        ProgressionSet(60f, 12, 8f, SetType.NORMAL),
                        ProgressionSet(60f, 12, 8f, SetType.NORMAL)
                    )
                )
            )
        )
        `when`(repository.getExerciseSettings(1L)).thenReturn(null)
        `when`(repository.addExerciseToWorkout(5L, 1L, 0)).thenReturn(10L)
        `when`(repository.getNote(1L)).thenReturn(null)
        `when`(repository.logSet(10L, 1, 60f, 10, null, SetType.NORMAL, 90, 0L)).thenReturn(100L)
        `when`(repository.logSet(10L, 2, 60f, 10, null, SetType.NORMAL, 150, 0L)).thenReturn(101L)
    }

    @Test
    fun `starting a routine fills in the progression suggestion`() = runTest(dispatcher) {
        `when`(settingsRepository.settingsFlow).thenReturn(
            flowOf(AppSettings(workoutNotificationEnabled = false, rpeTrackingEnabled = true))
        )
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = ActiveWorkoutViewModel(repository, settingsRepository, context)
        advanceUntilIdle()
        stubRoutineWithProgressionHistory()

        vm.startWorkoutFromRoutine(7L)
        advanceUntilIdle()

        val exercise = vm.state.value.workoutExercises.single()
        assertEquals(SuggestionKind.INCREASE_WEIGHT, exercise.suggestion?.kind)
        assertEquals(listOf(62.5f, 62.5f), exercise.sets.map { it.weight })
        assertEquals(listOf(8, 8), exercise.sets.map { it.reps })
    }

    @Test
    fun `with autofill off the suggestion is shown but the sets keep the routine numbers`() = runTest(dispatcher) {
        `when`(settingsRepository.settingsFlow).thenReturn(
            flowOf(
                AppSettings(
                    workoutNotificationEnabled = false,
                    rpeTrackingEnabled = true,
                    progression = ProgressionConfig(autoFill = false)
                )
            )
        )
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = ActiveWorkoutViewModel(repository, settingsRepository, context)
        advanceUntilIdle()
        stubRoutineWithProgressionHistory()

        vm.startWorkoutFromRoutine(7L)
        advanceUntilIdle()

        val exercise = vm.state.value.workoutExercises.single()
        assertEquals(SuggestionKind.INCREASE_WEIGHT, exercise.suggestion?.kind)
        assertEquals(listOf(60f, 60f), exercise.sets.map { it.weight })

        // Tapping the suggestion fills it in after all.
        vm.applySuggestion(10L)
        advanceUntilIdle()
        assertEquals(listOf(62.5f, 62.5f), vm.state.value.workoutExercises.single().sets.map { it.weight })
    }

    @Test
    fun `update sets only after a reorder matches exercises by identity`() = runTest(dispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = ActiveWorkoutViewModel(repository, settingsRepository, context)
        advanceUntilIdle()

        // The workout order (2, 1) differs from the routine order (1, 2).
        seedWorkout(vm, routineId = 7L, pairs = listOf(2L to 11L, 1L to 10L))
        advanceUntilIdle()
        vm.updateSet(11L, 0, 50f, 8)
        advanceUntilIdle()

        `when`(repository.getRoutineWithExercisesAndSets(7L)).thenReturn(
            RoutineWithExercisesAndSets(
                routine = Routine(id = 7L, name = "Routine 7"),
                exercises = listOf(
                    RoutineExercise(id = 70L, routineId = 7L, exerciseId = 1L, orderIndex = 0),
                    RoutineExercise(id = 71L, routineId = 7L, exerciseId = 2L, orderIndex = 1)
                ),
                sets = emptyMap()
            )
        )

        vm.updateRoutineSetsOnlyAndFinish()
        advanceUntilIdle()

        verify(repository).updateRoutineSetsOnly(
            7L,
            listOf(
                listOf(RoutineSet(routineExerciseId = 0, setNumber = 1, weight = 80f, reps = 8, restSeconds = 90)),
                listOf(RoutineSet(routineExerciseId = 0, setNumber = 1, weight = 50f, reps = 8, restSeconds = 90))
            )
        )
        verify(repository, never()).saveRoutineExercises(anyLong(), anyList(), anyMap())
    }

    @Test
    fun `update sets only leaves added exercises out and skipped ones untouched`() = runTest(dispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = ActiveWorkoutViewModel(repository, settingsRepository, context)
        advanceUntilIdle()

        // Exercise 2 was skipped and exercise 3 added.
        seedWorkout(vm, routineId = 7L, pairs = listOf(1L to 10L, 3L to 12L))
        advanceUntilIdle()

        `when`(repository.getRoutineWithExercisesAndSets(7L)).thenReturn(
            RoutineWithExercisesAndSets(
                routine = Routine(id = 7L, name = "Routine 7"),
                exercises = listOf(
                    RoutineExercise(id = 70L, routineId = 7L, exerciseId = 1L, orderIndex = 0),
                    RoutineExercise(id = 71L, routineId = 7L, exerciseId = 2L, orderIndex = 1)
                ),
                sets = emptyMap()
            )
        )

        vm.updateRoutineSetsOnlyAndFinish()
        advanceUntilIdle()

        verify(repository).updateRoutineSetsOnly(
            7L,
            listOf(
                listOf(RoutineSet(routineExerciseId = 0, setNumber = 1, weight = 80f, reps = 8, restSeconds = 90)),
                null
            )
        )
        verify(repository, never()).saveRoutineExercises(anyLong(), anyList(), anyMap())
    }

    @Test
    fun `adding warm-up sets prepends them and shifts existing set numbers`() = runTest(dispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = ActiveWorkoutViewModel(repository, settingsRepository, context)
        advanceUntilIdle()

        seedWorkout(vm, pairs = listOf(1L to 10L))
        advanceUntilIdle()
        val seeded = vm.state.value.workoutExercises.single().sets.single()
        assertEquals(SetType.NORMAL, seeded.setType)
        assertEquals(1, seeded.setNumber)

        `when`(repository.logSet(10L, 1, 40f, 8, null, SetType.WARM_UP, 90, 0L)).thenReturn(500L)
        `when`(repository.logSet(10L, 2, 56f, 5, null, SetType.WARM_UP, 90, 0L)).thenReturn(501L)

        vm.addWarmUpSets(
            10L,
            listOf(WarmUpSetSpec(40f, 8), WarmUpSetSpec(56f, 5))
        )
        advanceUntilIdle()

        val sets = vm.state.value.workoutExercises.single().sets
        assertEquals(3, sets.size)
        assertEquals(listOf(1, 2, 3), sets.map { it.setNumber })
        assertEquals(listOf(SetType.WARM_UP, SetType.WARM_UP, SetType.NORMAL), sets.map { it.setType })
        assertEquals(listOf(500L, 501L, 1000L), sets.map { it.setId })
        assertEquals(40f, sets[0].weight)
        assertEquals(8, sets[0].reps)
        assertEquals(56f, sets[1].weight)
        assertEquals(5, sets[1].reps)
        assertEquals(80f, sets[2].weight)
        assertEquals(8, sets[2].reps)

        verify(repository).updateSet(
            SetLog(
                id = 1000L,
                workoutExerciseId = 10L,
                setNumber = 3,
                weightKg = 80f,
                reps = 8,
                rpe = null,
                setType = SetType.NORMAL,
                restSeconds = 90,
                completedAt = 0L
            )
        )
    }

    /**
     * Regression (crash reports): a workout screen kept in a tab's saved back stack outlived its
     * workout (Settings → Import replaces every workout), and adding an exercise then failed the
     * workout_exercises foreign key and crashed the app.
     */
    @Test
    fun `a workout deleted elsewhere closes the screen instead of writing to it`() = runTest(dispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val row = MutableStateFlow<Workout?>(Workout(id = 5L))
        `when`(repository.observeWorkout(5L)).thenReturn(row)
        val vm = ActiveWorkoutViewModel(repository, settingsRepository, context)
        advanceUntilIdle()
        seedWorkout(vm, pairs = listOf(1L to 10L))
        advanceUntilIdle()
        assertEquals(5L, vm.state.value.workoutId)

        row.value = null
        advanceUntilIdle()

        assertTrue(vm.state.value.workoutDeleted)
        assertNull(vm.state.value.workoutId)
        vm.addExercises(listOf(2L))
        advanceUntilIdle()
        verify(repository, never()).addExerciseToWorkout(anyLong(), eq(2L), org.mockito.ArgumentMatchers.anyInt())
    }
}

private const val HOUR = 60 * 60 * 1000L
