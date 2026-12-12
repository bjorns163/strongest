package com.strongest.app

import com.strongest.app.data.model.Workout
import com.strongest.app.data.repository.WorkoutRepository
import com.strongest.app.ui.history.HistoryViewModel
import com.strongest.app.ui.progress.ProgressRange
import com.strongest.app.utils.addDays
import com.strongest.app.utils.localDayStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryRangeFilterTest {

    private lateinit var dispatcher: TestDispatcher
    private lateinit var repository: WorkoutRepository

    private val today = localDayStart(System.currentTimeMillis())
    private fun workout(id: Long, daysAgo: Int, ongoing: Boolean = false) = Workout(
        id = id,
        workoutName = "W$id",
        startTime = addDays(today, -daysAgo) + 10 * 3600_000L,
        isOngoing = ongoing
    )

    @Before
    fun setUp() {
        dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        repository = mock(WorkoutRepository::class.java)
        `when`(repository.getAllCompletedHistoryRows()).thenReturn(flowOf(emptyList()))
        `when`(repository.getAllWorkouts()).thenReturn(
            flowOf(
                listOf(
                    workout(1, daysAgo = 0, ongoing = true),
                    workout(2, daysAgo = 2),
                    workout(3, daysAgo = 20),
                    workout(4, daysAgo = 100)
                )
            )
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // The StateFlows are shared lazily, so each test keeps them collected in backgroundScope.
    // runCurrent rather than advanceUntilIdle: the latter stops once only background work is left.
    @Test
    fun `history shows every finished workout until a range is picked`() = runTest(dispatcher) {
        val vm = HistoryViewModel(repository)
        backgroundScope.launch { vm.filteredWorkouts.collect {} }
        backgroundScope.launch { vm.firstDataDay.collect {} }
        runCurrent()

        assertEquals(listOf(2L, 3L, 4L), vm.filteredWorkouts.value.map { it.id })
        assertEquals(addDays(today, -100), vm.firstDataDay.value)

        vm.setRange(ProgressRange.DAYS_7)
        runCurrent()
        assertEquals(listOf(2L), vm.filteredWorkouts.value.map { it.id })

        vm.setRange(ProgressRange.DAYS_30)
        runCurrent()
        assertEquals(listOf(2L, 3L), vm.filteredWorkouts.value.map { it.id })

        vm.setRange(null)
        runCurrent()
        assertEquals(listOf(2L, 3L, 4L), vm.filteredWorkouts.value.map { it.id })
    }

    @Test
    fun `a custom range includes both of its end days`() = runTest(dispatcher) {
        val vm = HistoryViewModel(repository)
        backgroundScope.launch { vm.filteredWorkouts.collect {} }
        runCurrent()

        // Passed the wrong way round on purpose: the range is normalised.
        vm.setCustomRange(addDays(today, -2), addDays(today, -20))
        runCurrent()

        assertEquals(ProgressRange.CUSTOM, vm.range.value)
        assertEquals(listOf(2L, 3L), vm.filteredWorkouts.value.map { it.id })
    }

    @Test
    fun `select all picks only the workouts in range, and changing range clears it`() = runTest(dispatcher) {
        val vm = HistoryViewModel(repository)
        backgroundScope.launch { vm.filteredWorkouts.collect {} }
        runCurrent()

        vm.setRange(ProgressRange.DAYS_30)
        runCurrent()
        vm.enterSelectionMode()
        vm.selectAll()
        assertEquals(setOf(2L, 3L), vm.selectedIds.value)

        vm.setRange(null)
        assertEquals(emptySet<Long>(), vm.selectedIds.value)
    }
}
