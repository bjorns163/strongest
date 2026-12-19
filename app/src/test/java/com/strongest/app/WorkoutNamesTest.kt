package com.strongest.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.strongest.app.utils.renamedWorkoutName
import com.strongest.app.utils.routineWorkoutNameFormats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Renaming a routine renames the workouts in history that were named after it (#96). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class WorkoutNamesTest {

    private val formats = routineWorkoutNameFormats(ApplicationProvider.getApplicationContext<Context>())

    @Test
    fun `formats cover every language`() {
        assertTrue("Morning %1\$s" in formats)
        assertTrue("Middag: %1\$s" in formats)
        assertTrue("%1\$s de l'après-midi" in formats)
        assertEquals(18, formats.size)
    }

    @Test
    fun `generated names follow the routine`() {
        assertEquals("Evening Legs", renamedWorkoutName("Evening Push", "Push", "Legs", formats))
        assertEquals("Ochtend: Legs", renamedWorkoutName("Ochtend: Push", "Push", "Legs", formats))
        assertEquals("Legs", renamedWorkoutName("Push", "Push", "Legs", formats))
    }

    @Test
    fun `names the user typed stay`() {
        assertEquals("Deload week", renamedWorkoutName("Deload week", "Push", "Legs", formats))
        assertEquals("Morning Pull", renamedWorkoutName("Morning Pull", "Push", "Legs", formats))
        assertEquals(null, renamedWorkoutName(null, "Push", "Legs", formats))
    }
}
