// David 2026-12-23: the close date field (Complete Job, Manual close, Change close date).
// A tap opens a DatePickerDialog, weeks start Monday, no future dates. Value is "YYYY-MM-DD".
// Web twin: web/src/components/CloseDateField.jsx.
package com.ultimatepro.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val SHOW_CLOSE = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy")

fun todayIso(): String = LocalDate.now().toString()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CloseDateField(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val date = runCatching { LocalDate.parse(value.take(10)) }.getOrDefault(LocalDate.now())
    OutlinedCard(onClick = { open = true }, modifier = modifier.fillMaxWidth().testTag("close-date")) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text("Close date", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(date.format(SHOW_CLOSE), style = MaterialTheme.typography.bodyMedium)
        }
    }
    if (open) {
        val todayMs = LocalDate.now().atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli()
        val state = rememberDatePickerState(
            initialSelectedDateMillis = date.atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli(),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= todayMs
                override fun isSelectableYear(year: Int) = year <= LocalDate.now().year
            },
        )
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = { AppButton(onClick = {
                state.selectedDateMillis?.let { onChange(Instant.ofEpochMilli(it).atZone(ZoneId.of("UTC")).toLocalDate().toString()) }
                open = false
            }, label = "OK", modifier = Modifier.testTag("close-date-ok")) },
            dismissButton = { AppButton(onClick = { open = false }, label = "Cancel") },
        ) { MondayDatePicker(state = state) }
    }
}
