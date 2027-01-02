package com.strongest.app

import android.content.Context
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import com.strongest.app.data.repository.SILENT_SOUND
import com.strongest.app.utils.CardioTimer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The cardio set timer, run on virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CardioTimerTest {

    private lateinit var dispatcher: TestDispatcher
    private lateinit var context: Context

    @Before
    fun setUp() {
        dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        CardioTimer.now = { dispatcher.scheduler.currentTime }
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        CardioTimer.cancel()
        CardioTimer.now = SystemClock::elapsedRealtime
        Dispatchers.resetMain()
    }

    @Test
    fun `counts down to the target and keeps counting past it`() = runTest(dispatcher) {
        CardioTimer.start(context, workoutId = 1L, setId = 7L, targetSeconds = 3, soundUri = SILENT_SOUND)
        assertEquals(3, CardioTimer.state.value!!.remainingSeconds)

        advanceTimeBy(2.seconds); runCurrent()
        assertEquals(1, CardioTimer.state.value!!.remainingSeconds)

        advanceTimeBy(3.seconds); runCurrent()
        assertEquals(-2, CardioTimer.state.value!!.remainingSeconds)
        assertEquals(5, CardioTimer.stop())
        assertNull(CardioTimer.state.value)
    }

    @Test
    fun `paused time doesn't count`() = runTest(dispatcher) {
        CardioTimer.start(context, workoutId = 1L, setId = 7L, targetSeconds = 60, soundUri = SILENT_SOUND)
        advanceTimeBy(10.seconds); runCurrent()
        CardioTimer.pause()
        assertTrue(CardioTimer.state.value!!.isPaused)

        advanceTimeBy(30.seconds); runCurrent()
        assertEquals(10, CardioTimer.state.value!!.elapsedSeconds)

        CardioTimer.resume(context)
        advanceTimeBy(5.seconds); runCurrent()
        assertEquals(15, CardioTimer.state.value!!.elapsedSeconds)
        assertEquals(15, CardioTimer.stop())
    }

    @Test
    fun `stopping early logs the time done so far`() = runTest(dispatcher) {
        CardioTimer.start(context, workoutId = 1L, setId = 7L, targetSeconds = 1200, soundUri = SILENT_SOUND)
        advanceTimeBy(500_500.milliseconds); runCurrent()
        assertEquals(500, CardioTimer.stop())
    }

    @Test
    fun `without a target it just counts up`() = runTest(dispatcher) {
        CardioTimer.start(context, workoutId = 1L, setId = 7L, targetSeconds = 0, soundUri = SILENT_SOUND)
        advanceTimeBy(4.seconds); runCurrent()
        assertEquals(4, CardioTimer.state.value!!.elapsedSeconds)
        // A running timer ticks forever, which runTest would wait on at the end.
        CardioTimer.cancel()
    }

    @Test
    fun `cancelFor leaves another workout's set running`() = runTest(dispatcher) {
        CardioTimer.start(context, workoutId = 1L, setId = 7L, targetSeconds = 60, soundUri = SILENT_SOUND)
        CardioTimer.cancelFor(2L)
        assertEquals(7L, CardioTimer.state.value!!.setId)
        CardioTimer.cancelFor(1L)
        assertNull(CardioTimer.state.value)
    }
}
