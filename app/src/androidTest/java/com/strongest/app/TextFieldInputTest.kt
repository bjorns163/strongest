package com.strongest.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.strongest.app.ui.components.DurationTextField
import com.strongest.app.ui.components.NumberTextField
import com.strongest.app.ui.workout.SelectableTextField
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The set-table text fields: what typing reports, and what syncing from the model must not. */
@RunWith(AndroidJUnit4::class)
class TextFieldInputTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var focusManager: FocusManager

    private fun clearFocus() = composeRule.runOnIdle { focusManager.clearFocus() }

    @Test
    fun integerField_dropsNonDigits() {
        val reported = mutableListOf<Float>()
        composeRule.setContent {
            NumberTextField(0f, { reported += it }, Modifier.testTag("f"), isInteger = true)
        }

        composeRule.onNodeWithTag("f").performTextInput("1a2")

        composeRule.onNodeWithTag("f").assertTextEquals("12")
        assertEquals(12f, reported.last())
    }

    @Test
    fun decimalField_acceptsComma() {
        val reported = mutableListOf<Float>()
        composeRule.setContent {
            NumberTextField(0f, { reported += it }, Modifier.testTag("f"))
        }

        composeRule.onNodeWithTag("f").performTextInput("72,5")

        assertEquals(72.5f, reported.last())
    }

    @Test
    fun numberField_programmaticUpdateIsShownButNotReported() {
        val reported = mutableListOf<Float>()
        var value by mutableFloatStateOf(0f)
        composeRule.setContent {
            NumberTextField(value, { reported += it }, Modifier.testTag("f"), isInteger = true)
        }

        composeRule.runOnIdle { value = 8f }

        composeRule.onNodeWithTag("f").assertTextEquals("8")
        assertEquals(emptyList<Float>(), reported)
    }

    @Test
    fun numberField_unparsableTextSnapsBackOnBlur() {
        val reported = mutableListOf<Float>()
        composeRule.setContent {
            focusManager = LocalFocusManager.current
            NumberTextField(60f, { reported += it }, Modifier.testTag("f"))
        }

        composeRule.onNodeWithTag("f").performClick()
        composeRule.onNodeWithTag("f").performTextInput("abc")
        clearFocus()

        composeRule.onNodeWithTag("f").assertTextEquals("60")
        assertEquals(emptyList<Float>(), reported)
    }

    @Test
    fun numberField_tapSelectsAllSoTypingReplaces() {
        val reported = mutableListOf<Float>()
        composeRule.setContent {
            NumberTextField(80f, { reported += it }, Modifier.testTag("f"), isInteger = true)
        }

        composeRule.onNodeWithTag("f").performClick()
        composeRule.onNodeWithTag("f").performTextInput("9")

        composeRule.onNodeWithTag("f").assertTextEquals("9")
        assertEquals(9f, reported.last())
    }

    @Test
    fun durationField_fillsDigitsFromTheRight() {
        var seconds by mutableIntStateOf(0)
        composeRule.setContent {
            DurationTextField(seconds, { seconds = it }, Modifier.testTag("d"))
        }

        composeRule.onNodeWithTag("d").performClick()
        composeRule.onNodeWithTag("d").performTextInput("130")

        composeRule.onNodeWithTag("d").assertTextEquals("01:30")
        composeRule.runOnIdle { assertEquals(90, seconds) }
    }

    @Test
    fun durationField_focusSelectsOldValueSoTypingReplaces() {
        var seconds by mutableIntStateOf(150)
        composeRule.setContent {
            DurationTextField(seconds, { seconds = it }, Modifier.testTag("d"))
        }

        composeRule.onNodeWithTag("d").performClick()
        composeRule.onNodeWithTag("d").performTextInput("45")

        composeRule.runOnIdle { assertEquals(45, seconds) }
    }

    @Test
    fun selectableField_reportsTypingButNotSync() {
        val reported = mutableListOf<String>()
        var name by mutableStateOf("Push")
        composeRule.setContent {
            SelectableTextField(name, { reported += it }, modifier = Modifier.testTag("n"))
        }

        composeRule.runOnIdle { name = "Pull" }
        composeRule.onNodeWithTag("n").assertTextEquals("Pull")
        assertEquals(emptyList<String>(), reported)

        composeRule.onNodeWithTag("n").performTextInput(" day")
        assertEquals("Pull day", reported.last())
    }
}
