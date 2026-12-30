package com.classic.whatsapp.ui.contactinfo

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.classic.whatsapp.messaging.BusinessProfileInfo
import java.time.DayOfWeek
import java.time.ZoneId
import java.time.ZonedDateTime

private val DAYS = listOf("mon" to "Monday", "tue" to "Tuesday", "wed" to "Wednesday", "thu" to "Thursday", "fri" to "Friday", "sat" to "Saturday", "sun" to "Sunday")

private class HourRange(val day: String, val mode: String, val open: Int?, val close: Int?)

private fun parse(entries: List<String>): List<HourRange> = entries.mapNotNull {
    val p = it.split('|')
    if (p.size < 4) null else HourRange(p[0], p[1], p[2].toIntOrNull(), p[3].toIntOrNull())
}

private fun fmt(min: Int) = "%02d:%02d".format((min / 60) % 24, min % 60)

private fun dayText(ranges: List<HourRange>): String {
    if (ranges.isEmpty()) return "Closed"
    return ranges.joinToString(", ") { r ->
        when {
            r.mode == "open_24h" -> "Open 24 hours"
            r.mode == "appointment_only" -> "By appointment"
            r.open != null && r.close != null -> "${fmt(r.open)} - ${fmt(r.close)}"
            else -> "Closed"
        }
    }
}

/** Open now? null when the schedule cannot tell (no hours, or appointment only). */
private fun openNow(ranges: List<HourRange>, now: ZonedDateTime): Boolean? {
    val today = now.dayOfWeek.name.take(3).lowercase()
    val todays = ranges.filter { it.day == today }
    if (todays.any { it.mode == "open_24h" }) return true
    val minute = now.hour * 60 + now.minute
    val timed = todays.filter { it.mode == "specific_hours" && it.open != null && it.close != null }
    if (timed.isEmpty()) return if (ranges.isEmpty()) null else false
    return timed.any { r -> if (r.open!! <= r.close!!) minute in r.open until r.close else minute >= r.open || minute < r.close }
}

@Composable
private fun Line(icon: ImageVector, label: String, value: String, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 16.dp, top = 2.dp).size(20.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** Business profile card: description, category, contact details and opening hours with today highlighted. */
@Composable
fun BusinessSection(b: BusinessProfileInfo, copy: (String, String) -> Unit) {
    val ranges = remember(b.hours) { parse(b.hours) }
    val zone = remember(b.timezone) { runCatching { ZoneId.of(b.timezone) }.getOrDefault(ZoneId.systemDefault()) }
    val now = remember(zone) { ZonedDateTime.now(zone) }
    val open = remember(ranges, now) { openNow(ranges, now) }
    val today = now.dayOfWeek.name.take(3).lowercase()

    ElevatedCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Business account", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (open != null) {
                    AssistChip(
                        onClick = {},
                        label = { Text(if (open) "Open now" else "Closed now") },
                        colors = AssistChipDefaults.assistChipColors(labelColor = if (open) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error),
                    )
                }
            }
            if (b.description.isNotBlank()) {
                Text(b.description, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp, bottom = 4.dp))
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            if (b.categories.isNotEmpty()) Line(Icons.Default.Star, "Category", b.categories.joinToString(", "))
            if (b.address.isNotBlank()) Line(Icons.Default.LocationOn, "Address", b.address) { copy("Address", b.address) }
            if (b.email.isNotBlank()) Line(Icons.Default.Email, "Email", b.email) { copy("Email", b.email) }
            b.websites.filter { it.isNotBlank() }.forEach { w -> Line(Icons.Default.Share, "Website", w) { copy("Link", w) } }
            if (ranges.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.DateRange, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 16.dp).size(20.dp))
                    Text(
                        if (b.timezone.isNotBlank()) "Opening hours (${b.timezone})" else "Opening hours",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                DAYS.forEach { (code, name) ->
                    val isToday = code == today
                    Row(Modifier.fillMaxWidth().padding(start = 36.dp, top = 4.dp)) {
                        Text(
                            name,
                            modifier = Modifier.weight(1f),
                            fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                            color = if (isToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            dayText(ranges.filter { it.day == code }),
                            fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                            color = if (isToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}
