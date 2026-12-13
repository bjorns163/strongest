package com.strongest.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.RangeSliderState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.strongest.app.R
import com.strongest.app.ui.progress.ProgressRange
import com.strongest.app.utils.addDays
import com.strongest.app.utils.daySlotCount
import com.strongest.app.utils.localDayStart
import com.strongest.app.utils.rememberLocalizedDateFormat
import java.util.Date
import kotlin.math.roundToInt

/**
 * The date-range chips shared by the Progress and History tabs: the presets, then Custom, which
 * opens [CustomRangeDialog]. With [showAll], an "All" chip comes first and [current] null means it.
 */
@Composable
fun DateRangePicker(
    current: ProgressRange?,
    startDay: Long,
    endDay: Long,
    firstDataDay: Long?,
    onSelect: (ProgressRange?) -> Unit,
    onSelectCustom: (Long, Long) -> Unit,
    modifier: Modifier = Modifier,
    showAll: Boolean = false
) {
    var showCustom by remember { mutableStateOf(false) }
    val dateFormat = rememberLocalizedDateFormat("MMMd")
    // Wraps rather than scrolls, so no chip ends up half off-screen on a narrow phone.
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (showAll) {
            FilterChip(
                selected = current == null,
                onClick = { onSelect(null) },
                label = { Text(stringResource(R.string.range_all)) }
            )
        }
        ProgressRange.entries.forEach { range ->
            val isCustom = range == ProgressRange.CUSTOM
            FilterChip(
                selected = current == range,
                onClick = { if (isCustom) showCustom = true else onSelect(range) },
                label = {
                    when {
                        // Once picked, the custom chip names its own dates...
                        isCustom && current == range -> Text(
                            "${dateFormat.format(Date(startDay))} – ${dateFormat.format(Date(endDay))}"
                        )
                        // ...until then the calendar icon is enough, which keeps the row short.
                        isCustom -> Icon(
                            Icons.Default.DateRange,
                            contentDescription = stringResource(range.labelRes),
                            modifier = Modifier.size(18.dp)
                        )
                        else -> Text(stringResource(range.labelRes))
                    }
                },
                leadingIcon = if (isCustom && current == range) {
                    { Icon(Icons.Default.DateRange, contentDescription = null, modifier = Modifier.size(18.dp)) }
                } else null
            )
        }
    }
    if (showCustom) {
        CustomRangeDialog(
            firstDataDay = firstDataDay,
            initialStart = startDay,
            initialEnd = endDay,
            onApply = { start, end ->
                showCustom = false
                onSelectCustom(start, end)
            },
            onDismiss = { showCustom = false }
        )
    }
}

/**
 * Picks a custom range with a two-thumb slider. The slider only spans days the app has data for:
 * from the first finished workout up to today, one step per day.
 */
@Composable
private fun CustomRangeDialog(
    firstDataDay: Long?,
    initialStart: Long,
    initialEnd: Long,
    onApply: (Long, Long) -> Unit,
    onDismiss: () -> Unit
) {
    val today = localDayStart(System.currentTimeMillis())
    val dateFormat = rememberLocalizedDateFormat("MMMdyyyy")
    val first = firstDataDay?.coerceAtMost(today)
    val lastIndex = first?.let { daySlotCount(it, today) - 1 } ?: 0
    fun dayAt(index: Int): Long = addDays(first!!, index)
    fun indexOf(day: Long): Int =
        if (first == null) 0 else (daySlotCount(first, day.coerceIn(first, today)) - 1).coerceIn(0, lastIndex)

    var selection by remember {
        mutableStateOf(indexOf(initialStart).toFloat()..indexOf(initialEnd).toFloat())
    }
    val startIdx = selection.start.roundToInt()
    val endIdx = selection.endInclusive.roundToInt()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.custom_range)) },
        text = {
            if (first == null) {
                Text(stringResource(R.string.custom_range_no_data))
            } else Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            stringResource(R.string.from),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            dateFormat.format(Date(dayAt(startIdx))),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            stringResource(R.string.to),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            dateFormat.format(Date(dayAt(endIdx))),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
                if (lastIndex > 0) {
                    val rangeState = remember(lastIndex) {
                        RangeSliderState(
                            startValue = selection.start,
                            endValue = selection.endInclusive,
                            trackRange = 0f..lastIndex.toFloat()
                        )
                    }
                    RangeSlider(
                        state = rangeState,
                        // Snap to whole days by hand: `steps` would draw a tick per day, which
                        // turns into a solid dotted bar once there's a year or more of data.
                        onValueChange = {
                            val snapped = it.start.roundToInt().toFloat()..it.endInclusive.roundToInt().toFloat()
                            selection = snapped
                            // Each setter clamps against the other thumb, so move the far side first.
                            if (snapped.start > rangeState.endValue) {
                                rangeState.endValue = snapped.endInclusive
                                rangeState.startValue = snapped.start
                            } else {
                                rangeState.startValue = snapped.start
                                rangeState.endValue = snapped.endInclusive
                            }
                        }
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            dateFormat.format(Date(first)),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            stringResource(R.string.today),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Text(
                        stringResource(R.string.all_workouts_today),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                val days = endIdx - startIdx + 1
                Text(
                    pluralStringResource(R.plurals.day_count, days, days),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onApply(dayAt(startIdx), dayAt(endIdx)) },
                enabled = first != null
            ) { Text(stringResource(R.string.apply)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}
