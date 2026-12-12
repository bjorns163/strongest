package com.strongest.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.selectAll
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.strongest.app.utils.formatDecimal
import com.strongest.app.utils.parseDecimalInput

/** What a number field shows for [value]: empty for zero, so the "0" placeholder shows instead. */
internal fun numberFieldText(value: Float, isInteger: Boolean): String = when {
    value == 0f -> ""
    isInteger -> value.toInt().toString()
    else -> formatDecimal(value)
}

/**
 * The weight / reps cell of a set table, shared by the workout screen and the routine editor.
 *
 * Tapping it selects what is there, so the first digit typed replaces the old number. Whole-number
 * fields keep only digits and a minus sign; decimal fields accept either separator, and text that
 * doesn't parse is left on screen but never reported. Leaving the field snaps the text back to
 * [value], so what is on screen always matches what will be logged.
 */
@Composable
fun NumberTextField(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    isInteger: Boolean = false
) {
    val focusRequester = remember { FocusRequester() }
    var isFocused by remember { mutableStateOf(false) }
    val state = rememberTextFieldState(numberFieldText(value, isInteger))
    val currentOnValueChange by rememberUpdatedState(onValueChange)

    // Programmatic updates (a suggestion filled in, a set copied) while the user isn't typing.
    LaunchedEffect(value) {
        if (!isFocused) state.setTextAndPlaceCursorAtEnd(numberFieldText(value, isInteger))
    }

    // Runs for the user's edits only, never for setTextAndPlaceCursorAtEnd above, so syncing from
    // [value] can't echo back into onValueChange.
    val inputTransformation = remember(isInteger) {
        InputTransformation {
            var text = asCharSequence().toString()
            if (isInteger) {
                val filtered = text.filter { it.isDigit() || it == '-' }
                if (filtered != text) {
                    replace(0, length, filtered)
                    text = filtered
                }
            }
            val parsed = when {
                text.isEmpty() -> 0f
                isInteger -> text.toIntOrNull()?.toFloat()
                else -> parseDecimalInput(text)
            }
            parsed?.let { currentOnValueChange(it) }
        }
    }

    BasicTextField(
        state = state,
        modifier = modifier
            .focusRequester(focusRequester)
            .reopenKeyboardOnTap { isFocused }
            .onFocusChanged {
                val lostFocus = isFocused && !it.isFocused
                isFocused = it.isFocused
                if (lostFocus) state.setTextAndPlaceCursorAtEnd(numberFieldText(value, isInteger))
            },
        inputTransformation = inputTransformation,
        textStyle = MaterialTheme.typography.bodyMedium.copy(
            textAlign = TextAlign.Center,
            color = if (isFocused || state.text.isNotEmpty()) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
            }
        ),
        keyboardOptions = KeyboardOptions(keyboardType = if (isInteger) KeyboardType.Number else KeyboardType.Decimal),
        lineLimits = TextFieldLineLimits.SingleLine,
        decorator = TextFieldDecorator { innerTextField ->
            Box(
                modifier = Modifier
                    .padding(horizontal = 2.dp, vertical = 4.dp)
                    // Takes the first tap ahead of the field's own cursor placement, so the
                    // select-all below isn't undone by the caret landing where the finger was.
                    .clickable {
                        if (!isFocused) {
                            focusRequester.requestFocus()
                            state.edit { selectAll() }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                if (state.text.isEmpty() && !isFocused) {
                    Text(
                        text = "0",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                innerTextField()
            }
        }
    )
}
