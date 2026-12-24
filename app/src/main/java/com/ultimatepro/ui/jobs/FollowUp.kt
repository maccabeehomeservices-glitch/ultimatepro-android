@file:OptIn(ExperimentalMaterial3Api::class)

package com.ultimatepro.ui.jobs

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ultimatepro.domain.model.Job
import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.ui.common.MondayDatePicker
import com.ultimatepro.ui.common.QuarterTimeDialog
import com.ultimatepro.ui.common.SaveToasts
import com.ultimatepro.ui.common.quarterLabel
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val SHOW = DateTimeFormatter.ofPattern("EEE MMM d, h:mm a")

/**
 * David 2026-12-24: the job's follow-up date and time, under Scheduled on Job Details. A button while
 * there is none; then shown like Scheduled, with Change and Remove. The technician gets a reminder, the
 * customer never does. It does not change the job's status. Same as web components/FollowUpLine.jsx.
 */
@Composable
fun FollowUpLine(job: Job, z: ZoneId, save: suspend (Map<String, Any?>) -> Boolean) {
    val at = localOf(job.follow_up_at, z)
    val open = job.status !in listOf("completed", "cancelled", "deleted")
    val scope = rememberCoroutineScope()
    var card by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    if (at != null) {
        val words: @Composable () -> Unit = {
            Text("Follow-up", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(at.format(SHOW), style = MaterialTheme.typography.bodyMedium)
        }
        val buttons: @Composable () -> Unit = {
            if (open) AppButton(onClick = { card = true }, label = "Change")
            AppButton(onClick = {
                busy = true
                scope.launch { val ok = save(mapOf("follow_up_local" to "")); busy = false; SaveToasts.show(ok, "Follow-up", if (ok) "removed" else null) }
            }, label = "Remove", enabled = !busy)
        }
        // Large text on a narrow screen: the buttons go under the date instead of squeezing it.
        if (LocalDensity.current.fontScale > 1.1f && LocalConfiguration.current.screenWidthDp < 500) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            words()
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { buttons() }
        } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.weight(1f)) { words() }
            buttons()
        }
    } else if (open) AppButton(onClick = { card = true }, label = "Follow-up", modifier = Modifier.fillMaxWidth())

    if (card) FollowUpDialog(at, z, onDismiss = { card = false }, save = save)
}

@Composable
private fun FollowUpDialog(at: LocalDateTime?, z: ZoneId, onDismiss: () -> Unit, save: suspend (Map<String, Any?>) -> Boolean) {
    val scope = rememberCoroutineScope()
    var d by remember { mutableStateOf(at?.toLocalDate()) }
    var t by remember { mutableStateOf(at?.format(DateTimeFormatter.ofPattern("HH:mm")).orEmpty()) }
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    val dateState = rememberDatePickerState(initialSelectedDateMillis = (d ?: LocalDate.now(z)).atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli())

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Follow-up", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PickRow("Date", d?.format(DateTimeFormatter.ofPattern("EEE MMM d, yyyy")) ?: "Tap to select date") { pickDate = true }
                PickRow("Time", if (t.isBlank()) "Tap to select time" else quarterLabel(t)) { pickTime = true }
                Text("We remind the technician, not the customer.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                err?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { AppButton(enabled = !busy, loading = busy, onClick = {
            val day = d
            when {
                day == null || t.isBlank() -> err = "Pick a date and a time."
                !day.atTime(LocalTime.parse(t)).isAfter(LocalDateTime.now(z)) -> err = "Pick a time that has not passed."
                else -> {
                    busy = true; err = null
                    scope.launch {
                        val ok = save(mapOf("follow_up_local" to "${day}T$t"))
                        busy = false
                        SaveToasts.show(ok, "Follow-up", if (ok) day.atTime(LocalTime.parse(t)).format(SHOW) else null)
                        if (ok) onDismiss() else err = "Could not save the follow-up."
                    }
                }
            }
        }, label = "Save") },
        dismissButton = { AppButton(onClick = onDismiss, label = "Cancel", enabled = !busy) },
    )
    if (pickDate) DatePickerDialog(
        onDismissRequest = { pickDate = false },
        confirmButton = { AppButton(onClick = {
            dateState.selectedDateMillis?.let { d = Instant.ofEpochMilli(it).atZone(ZoneId.of("UTC")).toLocalDate() }
            err = null; pickDate = false
        }, label = "OK") },
        dismissButton = { AppButton(onClick = { pickDate = false }, label = "Cancel") },
    ) { MondayDatePicker(state = dateState) }
    if (pickTime) QuarterTimeDialog("Follow-up time", t, onDismiss = { pickTime = false }, onPick = { v -> t = v; err = null; pickTime = false })
}
