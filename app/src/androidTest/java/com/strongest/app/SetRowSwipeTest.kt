package com.strongest.app

import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.strongest.app.data.repository.WeightUnit
import com.strongest.app.ui.routines.RoutineSetUi
import com.strongest.app.ui.routines.SwipeableRoutineSetRow
import com.strongest.app.ui.workout.SetUi
import com.strongest.app.ui.workout.SwipeableSetRow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Regression (1.0.11): after the set-table fields moved to the state-based BasicTextField, a swipe
 * that started on the weight, reps or rest cell was taken by the field and the set wasn't deleted;
 * only a swipe from the RPE cell or the labels still worked.
 */
@RunWith(AndroidJUnit4::class)
class SetRowSwipeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val set = SetUi(setNumber = 1, weight = 60f, reps = 8, restSeconds = 90)

    private fun showWorkoutRow(deleted: MutableList<Long>) = composeRule.setContent {
        SwipeableSetRow(
            set = set,
            weightUnit = WeightUnit.KG,
            index = 0,
            onUpdateSet = { _, _, _ -> },
            onUpdateRest = {},
            onToggleWarmUp = {},
            onLogSet = {},
            onDeleteSet = { deleted += it }
        )
    }

    @Test
    fun workoutRow_swipeStartingOnWeightFieldDeletesSet() {
        val deleted = mutableListOf<Long>()
        showWorkoutRow(deleted)

        composeRule.onNodeWithText("60").performTouchInput { swipeLeft(startX = centerX, endX = centerX - 300f) }

        composeRule.runOnIdle { assertEquals(listOf(set.uiKey), deleted) }
    }

    @Test
    fun workoutRow_swipeStartingOnRepsFieldDeletesSet() {
        val deleted = mutableListOf<Long>()
        showWorkoutRow(deleted)

        composeRule.onNodeWithText("8").performTouchInput { swipeLeft(startX = centerX, endX = centerX - 300f) }

        composeRule.runOnIdle { assertEquals(listOf(set.uiKey), deleted) }
    }

    @Test
    fun workoutRow_tapOnFieldStillFocusesItAndDeletesNothing() {
        val deleted = mutableListOf<Long>()
        showWorkoutRow(deleted)

        composeRule.onNodeWithText("60").performClick()

        composeRule.onNodeWithText("60").assertIsFocused()
        composeRule.runOnIdle { assertEquals(emptyList<Long>(), deleted) }
    }

    @Test
    fun routineRow_swipeStartingOnWeightFieldDeletesSet() {
        val routineSet = RoutineSetUi(setNumber = 1, weight = 40f, reps = 10)
        val deleted = mutableListOf<Long>()
        composeRule.setContent {
            SwipeableRoutineSetRow(
                set = routineSet,
                weightUnit = WeightUnit.KG,
                index = 0,
                onUpdateSet = { _, _, _ -> },
                onUpdateRest = {},
                onToggleWarmUp = {},
                onDeleteSet = { deleted += it }
            )
        }

        composeRule.onNodeWithText("40").performTouchInput { swipeLeft(startX = centerX, endX = centerX - 300f) }

        composeRule.runOnIdle { assertEquals(listOf(routineSet.uiKey), deleted) }
    }
}
