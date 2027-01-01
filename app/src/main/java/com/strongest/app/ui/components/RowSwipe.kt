package com.strongest.app.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import kotlin.math.abs
import kotlin.math.sign

/**
 * A horizontal drag anywhere on a row, including over the text fields inside it.
 *
 * `Modifier.draggable` only sees a drag its children haven't taken, and the set table's text fields
 * take horizontal drags for themselves (scrolling their text, moving the caret), so a swipe that
 * started on the weight, reps or rest cell did nothing. This watches on the initial pass, ahead of
 * the children, and claims the gesture once it moves past touch slop sideways. Taps and vertical
 * drags are left alone, so fields still focus and the list still scrolls.
 *
 * [onDrag] gets each horizontal delta in pixels; [onDragStopped] runs when the finger lifts.
 */
@Composable
fun Modifier.horizontalRowSwipe(
    enabled: Boolean = true,
    onDrag: (Float) -> Unit,
    onDragStopped: () -> Unit
): Modifier {
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDragStopped by rememberUpdatedState(onDragStopped)
    if (!enabled) return this
    return this.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val slop = viewConfiguration.touchSlop
            var dx = 0f
            var dy = 0f

            // Until past slop: a tap or a vertical drag belongs to someone else.
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial)
                    .changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                if (!change.pressed || change.isConsumed) return@awaitEachGesture
                val delta = change.positionChange()
                dx += delta.x
                dy += delta.y
                if (abs(dy) > slop && abs(dy) >= abs(dx)) return@awaitEachGesture
                if (abs(dx) > slop) {
                    change.consume()
                    currentOnDrag(dx - sign(dx) * slop)
                    break
                }
            }

            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial)
                    .changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) {
                    change.consume()
                    break
                }
                currentOnDrag(change.positionChange().x)
                change.consume()
            }
            // Not in a finally: if the row is being detached there is nothing left to settle, and
            // a delete from there would act on a row that is already going away.
            currentOnDragStopped()
        }
    }
}
