package com.strongest.app

import androidx.test.core.app.ApplicationProvider
import com.strongest.app.data.model.Equipment
import com.strongest.app.data.model.Exercise
import com.strongest.app.data.model.MuscleGroup
import com.strongest.app.utils.ExerciseTexts
import com.strongest.app.utils.ExerciseTranslations
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExerciseTranslationsTest {

    private fun exercise(id: Long, custom: Boolean = false) = Exercise(
        id = id,
        name = "Single-Leg Romanian Deadlift",
        muscleGroup = MuscleGroup.HAMSTRINGS,
        equipment = Equipment.DUMBBELL,
        description = "English description.",
        instructions = "Step one. Step two.",
        isCustom = custom
    )

    private val nl = ExerciseTranslations.parse(
        """
        {
          "230": { "name": "ignored", "description": "Nederlandse beschrijving.", "instructions": "Stap een. Stap twee." },
          "231": { "description": "Alleen de beschrijving." },
          "notAnId": { "description": "skipped" }
        }
        """
    )

    @Test
    fun `a translated exercise shows its translation and keeps its English name`() {
        val ex = exercise(230)
        assertEquals(
            ExerciseTexts("Nederlandse beschrijving.", "Stap een. Stap twee."),
            ExerciseTranslations.merge(ex, nl)
        )
        assertEquals("Single-Leg Romanian Deadlift", ex.name)
    }

    @Test
    fun `each missing field or exercise falls back to English`() {
        assertEquals(
            ExerciseTexts("Alleen de beschrijving.", "Step one. Step two."),
            ExerciseTranslations.merge(exercise(231), nl)
        )
        assertEquals(
            ExerciseTexts("English description.", "Step one. Step two."),
            ExerciseTranslations.merge(exercise(999), nl)
        )
        assertEquals(setOf(230L, 231L), nl.keys)
    }

    @Test
    fun `custom exercises always show what the user wrote`() {
        assertEquals(
            ExerciseTexts("English description.", "Step one. Step two."),
            ExerciseTranslations.merge(exercise(230, custom = true), nl)
        )
    }

    @Test
    fun `a language without a file falls back to English`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals(
            ExerciseTexts("English description.", "Step one. Step two."),
            ExerciseTranslations.textsFor(context, exercise(230), "it")
        )
    }
}
