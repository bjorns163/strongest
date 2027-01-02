package com.strongest.app.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.strongest.app.utils.daySlotCount
import androidx.compose.ui.unit.dp
import com.strongest.app.R

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp)
    )
}

/**
 * "Last done today / yesterday / N days ago" for a routine, counted in local calendar days, or a
 * "Never done" hint when [lastPerformed] is null.
 */
@Composable
fun lastPerformedLabel(lastPerformed: Long?, now: Long = System.currentTimeMillis()): String {
    if (lastPerformed == null) return stringResource(R.string.routine_never_done)
    val days = (daySlotCount(lastPerformed, now) - 1).coerceAtLeast(0)
    return when (days) {
        0 -> stringResource(R.string.routine_last_done_today)
        1 -> stringResource(R.string.routine_last_done_yesterday)
        else -> pluralStringResource(R.plurals.routine_last_done_days_ago, days, days)
    }
}
