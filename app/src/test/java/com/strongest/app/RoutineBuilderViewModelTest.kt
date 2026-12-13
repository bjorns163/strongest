package com.strongest.app

import com.strongest.app.data.model.Equipment
import com.strongest.app.data.model.Exercise
import com.strongest.app.data.model.ExerciseType
import com.strongest.app.data.model.MuscleGroup
import com.strongest.app.data.model.RoutineSet
import com.strongest.app.data.model.SetType
import com.strongest.app.data.repository.AppSettings
import com.strongest.app.data.repository.SettingsRepository
import com.strongest.app.data.repository.WorkoutRepository
import com.strongest.app.ui.navigation.WarmUpSetSpec
import com.strongest.app.ui.routines.RoutineBuilderViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.anyMap
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.isNull
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoutineBuilderViewModelTest {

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
        `when`(repository.getAllExercises()).thenReturn(flowOf(listOf(exercise(1L, "Exercise 1"))))
        `when`(repository.getAllRoutineGroups()).thenReturn(flowOf(emptyList()))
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

    @Test
    fun `toggling warm-up updates the set type in state`() = runTest(dispatcher) {
        `when`(repository.getPreviousSessionSets(1L)).thenReturn(emptyList())
        `when`(repository.getNote(1L)).thenReturn(null)
        val vm = RoutineBuilderViewModel(repository, settingsRepository)
        advanceUntilIdle()

        vm.addExercise(1L)
        advanceUntilIdle()
        val routineExerciseId = vm.state.value.exercises.single().routineExerciseId
        assertEquals(SetType.NORMAL, vm.state.value.exercises.single().sets.first().setType)

        vm.toggleWarmUp(routineExerciseId, 0)
        assertEquals(SetType.WARM_UP, vm.state.value.exercises.single().sets.first().setType)

        vm.toggleWarmUp(routineExerciseId, 0)
        assertEquals(SetType.NORMAL, vm.state.value.exercises.single().sets.first().setType)
    }

    @Test
    fun `saving a routine persists the warm-up set type`() = runTest(dispatcher) {
        `when`(repository.getPreviousSessionSets(1L)).thenReturn(emptyList())
        `when`(repository.getNote(1L)).thenReturn(null)
        val vm = RoutineBuilderViewModel(repository, settingsRepository)
        advanceUntilIdle()

        vm.updateName("Leg Day")
        vm.addExercise(1L)
        advanceUntilIdle()
        vm.toggleWarmUp(vm.state.value.exercises.single().routineExerciseId, 0)

        vm.saveRoutine()
        advanceUntilIdle()

        @Suppress("UNCHECKED_CAST")
        var savedRoutineSets: Map<Long, List<RoutineSet>>? = null
        `when`(repository.saveRoutine(anyString(), anyString(), anyList(), anyMap(), isNull()))
            .thenAnswer { invocation ->
                savedRoutineSets = invocation.getArgument(3) as Map<Long, List<RoutineSet>>
                7L
            }

        vm.saveRoutine()
        advanceUntilIdle()

        assertTrue(
            "Saved routine sets should include the warm-up set type",
            savedRoutineSets!!.values.flatten().any { it.setType == SetType.WARM_UP }
        )
    }

    @Test
    fun `adding warm-up sets prepends them before existing sets`() = runTest(dispatcher) {
        `when`(repository.getPreviousSessionSets(1L)).thenReturn(emptyList())
        `when`(repository.getNote(1L)).thenReturn(null)
        val vm = RoutineBuilderViewModel(repository, settingsRepository)
        advanceUntilIdle()

        vm.addExercise(1L)
        advanceUntilIdle()
        val routineExerciseId = vm.state.value.exercises.single().routineExerciseId
        assertEquals(listOf(1, 2, 3), vm.state.value.exercises.single().sets.map { it.setNumber })

        vm.addWarmUpSets(
            routineExerciseId,
            listOf(WarmUpSetSpec(40f, 8), WarmUpSetSpec(56f, 5))
        )

        val sets = vm.state.value.exercises.single().sets
        assertEquals(5, sets.size)
        assertEquals(listOf(1, 2, 3, 4, 5), sets.map { it.setNumber })
        assertEquals(
            listOf(SetType.WARM_UP, SetType.WARM_UP, SetType.NORMAL, SetType.NORMAL, SetType.NORMAL),
            sets.map { it.setType }
        )
        assertEquals(40f, sets[0].weight)
        assertEquals(8, sets[0].reps)
        assertEquals(56f, sets[1].weight)
        assertEquals(5, sets[1].reps)
    }

    @Test
    fun `editing a warm-up set does not fill down to sets below`() = runTest(dispatcher) {
        `when`(repository.getPreviousSessionSets(1L)).thenReturn(emptyList())
        `when`(repository.getNote(1L)).thenReturn(null)
        val vm = RoutineBuilderViewModel(repository, settingsRepository)
        advanceUntilIdle()

        vm.addExercise(1L)
        advanceUntilIdle()
        val routineExerciseId = vm.state.value.exercises.single().routineExerciseId
        vm.updateSet(routineExerciseId, 0, 100f, 5)
        vm.toggleWarmUp(routineExerciseId, 0)

        vm.updateSet(routineExerciseId, 0, 40f, 10)

        val sets = vm.state.value.exercises.single().sets
        assertEquals(40f, sets[0].weight)
        assertEquals(10, sets[0].reps)
        assertEquals(listOf(100f, 100f), sets.drop(1).map { it.weight })
        assertEquals(listOf(5, 5), sets.drop(1).map { it.reps })
    }

    @Test
    fun `editing a working set fills down to sets below`() = runTest(dispatcher) {
        `when`(repository.getPreviousSessionSets(1L)).thenReturn(emptyList())
        `when`(repository.getNote(1L)).thenReturn(null)
        val vm = RoutineBuilderViewModel(repository, settingsRepository)
        advanceUntilIdle()

        vm.addExercise(1L)
        advanceUntilIdle()
        val routineExerciseId = vm.state.value.exercises.single().routineExerciseId

        vm.updateSet(routineExerciseId, 0, 100f, 5)

        val sets = vm.state.value.exercises.single().sets
        assertEquals(listOf(100f, 100f, 100f), sets.map { it.weight })
        assertEquals(listOf(5, 5, 5), sets.map { it.reps })
    }

    /** Regression: a swipe-delete with a stale position crashed, like the workout screen's did. */
    @Test
    fun `deleting a set that is already gone changes nothing`() = runTest(dispatcher) {
        `when`(repository.getPreviousSessionSets(1L)).thenReturn(emptyList())
        `when`(repository.getNote(1L)).thenReturn(null)
        val vm = RoutineBuilderViewModel(repository, settingsRepository)
        advanceUntilIdle()

        vm.addExercise(1L)
        advanceUntilIdle()
        val routineExerciseId = vm.state.value.exercises.single().routineExerciseId
        val keys = vm.state.value.exercises.single().sets.map { it.uiKey }

        vm.deleteSet(routineExerciseId, keys.last())
        vm.deleteSet(routineExerciseId, keys.last())

        val sets = vm.state.value.exercises.single().sets
        assertEquals(keys.dropLast(1), sets.map { it.uiKey })
        assertEquals(listOf(1, 2), sets.map { it.setNumber })
    }

    /**
     * Regression: the editor loaded the exercise list once when it opened, so an exercise created
     * from the picker afterwards was silently dropped when added (or used as a replacement).
     */
    @Test
    fun `an exercise created after the editor opened can be added`() = runTest(dispatcher) {
        val vm = RoutineBuilderViewModel(repository, settingsRepository)
        advanceUntilIdle()

        `when`(repository.getExerciseById(99L)).thenReturn(exercise(99L, "Created On The Go"))
        `when`(repository.getPreviousSessionSets(99L)).thenReturn(emptyList())
        `when`(repository.getNote(99L)).thenReturn(null)
        vm.addExercises(listOf(99L))
        advanceUntilIdle()

        assertEquals("Created On The Go", vm.state.value.exercises.single().exerciseName)
    }

    @Test
    fun `an exercise created after the editor opened can replace one`() = runTest(dispatcher) {
        `when`(repository.getPreviousSessionSets(1L)).thenReturn(emptyList())
        `when`(repository.getNote(1L)).thenReturn(null)
        val vm = RoutineBuilderViewModel(repository, settingsRepository)
        advanceUntilIdle()
        vm.addExercise(1L)
        advanceUntilIdle()
        val routineExerciseId = vm.state.value.exercises.single().routineExerciseId

        `when`(repository.getExerciseById(99L)).thenReturn(exercise(99L, "Created On The Go"))
        `when`(repository.getPreviousSessionSets(99L)).thenReturn(emptyList())
        `when`(repository.getNote(99L)).thenReturn(null)
        vm.replaceExercise(routineExerciseId, 99L)
        advanceUntilIdle()

        val replaced = vm.state.value.exercises.single()
        assertEquals(99L, replaced.exerciseId)
        assertEquals("Created On The Go", replaced.exerciseName)
    }
}
