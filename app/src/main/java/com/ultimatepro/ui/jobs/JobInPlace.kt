@file:OptIn(ExperimentalMaterial3Api::class)

package com.ultimatepro.ui.jobs

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.ultimatepro.domain.model.Job
import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.ui.common.AutoSaveField
import com.ultimatepro.ui.common.MondayDatePicker
import com.ultimatepro.ui.common.SaveToasts
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// David's 81a/e (2026-12-13): job details and customer contact edited in place on the job screen.
// Each field saves when you leave it (top toast; the server logs it in job History). On a completed
// job, money, technician and job type stay locked until it is reopened. Same as web JobDetail.jsx.

private val WALL = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")
private val SHOW = DateTimeFormatter.ofPattern("EEE MMM d, h:mm a")

private fun zoneOf(job: Job): ZoneId = runCatching { ZoneId.of(job.effective_timezone ?: job.job_timezone ?: "America/New_York") }.getOrDefault(ZoneId.of("America/New_York"))
private fun localOf(iso: String?, z: ZoneId): LocalDateTime? = runCatching { Instant.parse(iso!!).atZone(z).toLocalDateTime() }.getOrNull()
    ?: runCatching { java.time.OffsetDateTime.parse(iso!!).atZoneSameInstant(z).toLocalDateTime() }.getOrNull()

fun jobDurationMinutes(job: Job): Long? {
    val z = zoneOf(job)
    val s = localOf(job.scheduled_start, z) ?: return null
    val e = localOf(job.scheduled_end, z) ?: return null
    return java.time.Duration.between(s, e).toMinutes().takeIf { it > 0 }
}

/** Customer contact in place (customers: full). PUT /customers/:id with job_id logs it on this job. */
@Composable
fun CustomerInPlaceFields(job: Job, save: suspend (Map<String, Any?>) -> Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AutoSaveField("First name", job.cust_first.orEmpty(), { v -> save(mapOf("first_name" to v)) }, Modifier.weight(1f))
            AutoSaveField("Last name", job.cust_last.orEmpty(), { v -> save(mapOf("last_name" to v)) }, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AutoSaveField("Phone", job.cust_phone.orEmpty(), { v -> save(mapOf("phone" to v)) }, Modifier.weight(1f), keyboardType = KeyboardType.Phone)
            AutoSaveField("Phone 2", job.cust_phone2.orEmpty(), { v -> save(mapOf("phone2" to v)) }, Modifier.weight(1f), keyboardType = KeyboardType.Phone)
        }
        AutoSaveField("Email", job.cust_email.orEmpty(), { v -> save(mapOf("email" to v)) }, Modifier.fillMaxWidth(), keyboardType = KeyboardType.Email)
    }
}

/** "Job details" card: address, city, zip, schedule, duration, tags; completed-job line; money saved by. */
@Composable
fun JobDetailsInPlaceCard(job: Job, save: suspend (Map<String, Any?>) -> Boolean) {
    val z = zoneOf(job)
    val start = localOf(job.scheduled_start, z)
    val mins = jobDurationMinutes(job)
    val scope = rememberCoroutineScope()
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    var pickedDate by remember { mutableStateOf<java.time.LocalDate?>(null) }
    val dateState = rememberDatePickerState(initialSelectedDateMillis = (start?.toLocalDate() ?: java.time.LocalDate.now()).atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli())
    val timeState = rememberTimePickerState(initialHour = start?.hour ?: 8, initialMinute = start?.minute ?: 0, is24Hour = false)

    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Job details", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (job.status == "completed") Text("This job is completed. Notes and contact details can still change; money, technician and job type are locked until the job is reopened.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            AutoSaveField("Address", job.address.orEmpty(), { v -> save(mapOf("address" to v)) }, Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AutoSaveField("City", job.city.orEmpty(), { v -> save(mapOf("city" to v)) }, Modifier.weight(1f))
                AutoSaveField("Zip", job.zip.orEmpty(), { v -> save(mapOf("zip" to v)) }, Modifier.weight(1f), keyboardType = KeyboardType.Number)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Scheduled", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(start?.format(SHOW) ?: "not set", style = MaterialTheme.typography.bodyMedium)
                }
                AppButton(onClick = { pickDate = true }, label = "Change")
            }
            AutoSaveField("Duration (minutes)", mins?.toString() ?: "", { v ->
                val s = start ?: run { SaveToasts.show(false, "Duration"); return@AutoSaveField false }
                val n = v.toLongOrNull() ?: 0
                save(mapOf("scheduled_local" to s.format(WALL), "scheduled_end_local" to if (n > 0) s.plusMinutes(n).format(WALL) else null))
            }, Modifier.fillMaxWidth(), toastLabel = "Duration", keyboardType = KeyboardType.Number, display = { if (it.isBlank()) "none" else "$it min" })
            AutoSaveField("Tags (comma separated)", job.tags.joinToString(", "), { v ->
                save(mapOf("tags" to v.split(",").map { it.trim() }.filter { it.isNotEmpty() }))
            }, Modifier.fillMaxWidth(), toastLabel = "Tags")
            job.money_saved?.at?.let { at ->
                val t = localOf(at, z)?.format(DateTimeFormatter.ofPattern("MMM d, h:mm a")) ?: at
                Text("Money saved by ${job.money_saved.by ?: "someone"} at $t", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    if (pickDate) DatePickerDialog(
        onDismissRequest = { pickDate = false },
        confirmButton = { AppButton(onClick = {
            dateState.selectedDateMillis?.let { pickedDate = Instant.ofEpochMilli(it).atZone(ZoneId.of("UTC")).toLocalDate() }
            pickDate = false; pickTime = true
        }, label = "OK") },
        dismissButton = { AppButton(onClick = { pickDate = false }, label = "Cancel") },
    ) { MondayDatePicker(state = dateState) }

    if (pickTime) Dialog(onDismissRequest = { pickTime = false }) {
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 6.dp) {
            Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Select Time", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(16.dp))
                TimePicker(state = timeState)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    AppButton(onClick = { pickTime = false }, label = "Cancel")
                    Spacer(Modifier.width(8.dp))
                    AppButton(onClick = {
                        pickTime = false
                        val d = pickedDate ?: start?.toLocalDate() ?: java.time.LocalDate.now()
                        val s = d.atTime(timeState.hour, timeState.minute)
                        val end = mins?.let { s.plusMinutes(it).format(WALL) }
                        scope.launch {
                            val ok = save(mapOf("scheduled_local" to s.format(WALL), "scheduled_end_local" to end))
                            SaveToasts.show(ok, "Scheduled", if (ok) s.format(SHOW) else null)
                        }
                    }, label = "OK")
                }
            }
        }
    }
}
