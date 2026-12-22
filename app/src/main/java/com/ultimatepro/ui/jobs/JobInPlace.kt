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
    val end = localOf(job.scheduled_end, z)?.takeIf { job.scheduled_end != job.scheduled_start }
    var changing by remember { mutableStateOf(false) }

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
                    Text(start?.let { s -> s.format(SHOW) + (end?.let { " – " + it.format(DateTimeFormatter.ofPattern("h:mm a")) } ?: "") } ?: "not set",
                        style = MaterialTheme.typography.bodyMedium)
                }
                AppButton(onClick = { changing = true }, label = "Change")
            }
            AutoSaveField("Tags (comma separated)", job.tags.joinToString(", "), { v ->
                save(mapOf("tags" to v.split(",").map { it.trim() }.filter { it.isNotEmpty() }))
            }, Modifier.fillMaxWidth(), toastLabel = "Tags")
            job.money_saved?.at?.let { at ->
                val t = localOf(at, z)?.format(DateTimeFormatter.ofPattern("MMM d, h:mm a")) ?: at
                Text("Money saved by ${job.money_saved.by ?: "someone"} at $t", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    if (changing) ScheduleChangeDialog(
        date = start?.toLocalDate(), start = start?.toLocalTime()?.format(HM).orEmpty(), end = end?.toLocalTime()?.format(HM).orEmpty(),
        onDismiss = { changing = false }, save = save,
    )
}

private val HM = DateTimeFormatter.ofPattern("HH:mm")

/**
 * David 2026-12-22: the quick schedule change (no Edit screen) picks the date, the start time AND the
 * arrival-window end, in 15-minute steps, exactly like New Job / Edit. Same as web
 * components/ScheduleChangeModal.jsx. "No end time" clears the old end (sent as "", Gson drops nulls).
 */
@Composable
private fun ScheduleChangeDialog(date: java.time.LocalDate?, start: String, end: String, onDismiss: () -> Unit, save: suspend (Map<String, Any?>) -> Boolean) {
    val scope = rememberCoroutineScope()
    var d by remember { mutableStateOf(date ?: java.time.LocalDate.now()) }
    var s by remember { mutableStateOf(start) }
    var e by remember { mutableStateOf(end) }
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var pickDate by remember { mutableStateOf(false) }
    var pickStart by remember { mutableStateOf(false) }
    var pickEnd by remember { mutableStateOf(false) }
    val dateState = rememberDatePickerState(initialSelectedDateMillis = d.atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli())

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Change schedule", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PickRow("Date", d.format(DateTimeFormatter.ofPattern("EEE MMM d, yyyy"))) { pickDate = true }
                PickRow("Time", if (s.isBlank()) "Tap to select time" else com.ultimatepro.ui.common.quarterLabel(s)) { pickStart = true }
                PickRow("Arrival window end", when { s.isBlank() -> "Set a time first"; e.isBlank() -> "No end time"; else -> com.ultimatepro.ui.common.quarterLabel(e) }, enabled = s.isNotBlank()) { pickEnd = true }
                Text("Gives the customer an arrival window (e.g. 2:00 PM – 4:00 PM) instead of an exact time.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                err?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { AppButton(onClick = {
            val sm = com.ultimatepro.ui.common.quarterMinutes(s); val em = com.ultimatepro.ui.common.quarterMinutes(e)
            when {
                s.isBlank() -> err = "Pick a start time."
                em != null && sm != null && em <= sm -> err = "The arrival window end must be after the start time."
                else -> {
                    busy = true; err = null
                    val startWall = "${d}T$s"
                    val endWall = if (e.isBlank()) "" else "${d}T$e"
                    scope.launch {
                        val ok = save(mapOf("scheduled_local" to startWall, "scheduled_end_local" to endWall))
                        busy = false
                        val shown = d.atTime(java.time.LocalTime.parse(s)).format(SHOW) + if (e.isBlank()) "" else " – " + com.ultimatepro.ui.common.quarterLabel(e)
                        SaveToasts.show(ok, "Scheduled", if (ok) shown else null)
                        if (ok) onDismiss()
                    }
                }
            }
        }, label = "Save") },
        dismissButton = { AppButton(onClick = onDismiss, label = "Cancel") },
    )

    if (pickDate) DatePickerDialog(
        onDismissRequest = { pickDate = false },
        confirmButton = { AppButton(onClick = {
            dateState.selectedDateMillis?.let { d = Instant.ofEpochMilli(it).atZone(ZoneId.of("UTC")).toLocalDate() }
            pickDate = false
        }, label = "OK") },
        dismissButton = { AppButton(onClick = { pickDate = false }, label = "Cancel") },
    ) { MondayDatePicker(state = dateState) }
    if (pickStart) com.ultimatepro.ui.common.QuarterTimeDialog("Select Time", s, onDismiss = { pickStart = false }, onPick = { t -> s = t; pickStart = false })
    if (pickEnd) com.ultimatepro.ui.common.QuarterTimeDialog("Arrival Window End", e, onDismiss = { pickEnd = false }, onPick = { t -> e = t; pickEnd = false },
        noneLabel = "No end time",
        scrollTo = com.ultimatepro.ui.common.QUARTER_TIMES.firstOrNull { (com.ultimatepro.ui.common.quarterMinutes(it) ?: 0) >= (com.ultimatepro.ui.common.quarterMinutes(s) ?: 480) + 120 } ?: "10:00")
}

@Composable
private fun PickRow(label: String, value: String, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedCard(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
