package com.classic.whatsapp.ui.conversation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

private fun dateOf(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()

internal fun sameDay(a: Long, b: Long) = dateOf(a) == dateOf(b)

/**
 * Today / Yesterday / weekday for the last week, then "3 November", and "3 November 2025" once it is more than a year ago.
 */
internal fun dayLabel(ms: Long, now: LocalDate = LocalDate.now()): String {
    val d = dateOf(ms)
    val days = ChronoUnit.DAYS.between(d, now)
    return when {
        days <= 0 -> "Today"
        days == 1L -> "Yesterday"
        days < 7 -> d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
        d.isBefore(now.minusYears(1)) -> d.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.getDefault()))
        else -> d.format(DateTimeFormatter.ofPattern("d MMMM", Locale.getDefault()))
    }
}

@Composable
internal fun DayDivider(label: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
            Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
        }
    }
}
