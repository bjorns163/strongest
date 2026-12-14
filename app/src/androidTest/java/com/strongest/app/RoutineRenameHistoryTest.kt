package com.strongest.app

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.strongest.app.data.db.StrongestDatabase
import com.strongest.app.data.model.Routine
import com.strongest.app.data.model.Workout
import com.strongest.app.data.repository.SettingsRepository
import com.strongest.app.data.repository.WorkoutRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Renaming a routine renames its finished workouts in history; typed names and ongoing workouts stay (#96). */
@RunWith(AndroidJUnit4::class)
class RoutineRenameHistoryTest {

    private lateinit var db: StrongestDatabase
    private lateinit var repository: WorkoutRepository

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            StrongestDatabase::class.java
        ).allowMainThreadQueries().build()
        repository = WorkoutRepository(
            db.exerciseDao(),
            db.routineDao(),
            db.workoutDao(),
            SettingsRepository(ApplicationProvider.getApplicationContext()),
            ApplicationProvider.getApplicationContext()
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun finished(id: Long, routineId: Long, routineName: String, workoutName: String) = Workout(
        id = id, routineId = routineId, routineName = routineName, workoutName = workoutName,
        startTime = id, endTime = id + 1, isOngoing = false
    )

    @Test
    fun renameReachesFinishedWorkouts() = runBlocking {
        val workoutDao = db.workoutDao()
        db.routineDao().insertRoutine(Routine(id = 1, name = "Push"))
        workoutDao.insertWorkout(finished(10, 1, "Push", "Morning Push"))
        workoutDao.insertWorkout(finished(11, 1, "Push", "Deload week"))
        workoutDao.insertWorkout(
            Workout(id = 12, routineId = 1, routineName = "Push", workoutName = "Evening Push", isOngoing = true)
        )

        repository.updateRoutine(Routine(id = 1, name = "Chest"))

        assertEquals("Morning Chest", workoutDao.getWorkoutById(10)!!.workoutName)
        assertEquals("Chest", workoutDao.getWorkoutById(10)!!.routineName)
        assertEquals("Deload week", workoutDao.getWorkoutById(11)!!.workoutName)
        assertEquals("Chest", workoutDao.getWorkoutById(11)!!.routineName)
        // The ongoing workout follows once it is finished.
        assertEquals("Evening Push", workoutDao.getWorkoutById(12)!!.workoutName)
        repository.finishWorkout(12)
        assertEquals("Evening Chest", workoutDao.getWorkoutById(12)!!.workoutName)
    }

    @Test
    fun syncRepairsRenamesFromBefore() = runBlocking {
        val workoutDao = db.workoutDao()
        // Renamed before this fix: the routine already has its new name, history still the old one.
        db.routineDao().insertRoutine(Routine(id = 1, name = "Chest"))
        workoutDao.insertWorkout(finished(10, 1, "Push", "Afternoon Push"))

        repository.syncRoutineNamesIntoHistory()

        assertEquals("Afternoon Chest", workoutDao.getWorkoutById(10)!!.workoutName)
    }
}
