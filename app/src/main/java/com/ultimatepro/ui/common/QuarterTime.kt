package com.ultimatepro.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

// David 2026-12-22: every schedule time (New Job, Edit, Job Details) is picked in 15-minute steps
// (00, 15, 30, 45), never any minute. Same list as web components/ui/TimeField.jsx. A saved time that
// is not on a quarter hour (older jobs) still shows as its own choice, so opening a job never changes it.

/** "HH:mm" values for 12:00 AM .. 11:45 PM. */
val QUARTER_TIMES: List<String> = (0 until 96).map { "%02d:%02d".format(it / 4, (it % 4) * 15) }

fun quarterLabel(hhmm: String): String = runCatching {
    val (h, m) = hhmm.split(":").map { it.toInt() }
    "${if (h % 12 == 0) 12 else h % 12}:${"%02d".format(m)} ${if (h < 12) "AM" else "PM"}"
}.getOrDefault(hhmm)

fun quarterMinutes(hhmm: String?): Int? = runCatching {
    val (h, m) = hhmm!!.split(":").map { it.toInt() }; h * 60 + m
}.getOrNull()

/**
 * Pick a time from the 15-minute list. [selected] "HH:mm" or blank. [noneLabel] adds a first row that
 * picks "" (e.g. "No end time"). Scrolls to the selected time, else to [scrollTo] (default 8:00 AM).
 */
@Composable
fun QuarterTimeDialog(
    title: String,
    selected: String,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
    noneLabel: String? = null,
    scrollTo: String = "08:00",
) {
    val list = remember(selected) {
        val base = if (selected.isNotBlank() && selected !in QUARTER_TIMES) (QUARTER_TIMES + selected).sorted() else QUARTER_TIMES
        if (noneLabel != null) listOf("") + base else base
    }
    val target = list.indexOf(selected.ifBlank { scrollTo }).coerceAtLeast(0)
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (target - 2).coerceAtLeast(0))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.SemiBold) },
        text = {
            LazyColumn(state = state, modifier = Modifier.heightIn(max = 360.dp).testTag("quarter_times")) {
                items(list) { t ->
                    val on = t == selected
                    Text(
                        if (t.isBlank()) noneLabel.orEmpty() else quarterLabel(t),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            .then(if (on) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)) else Modifier)
                            .clickable { onPick(t) }.padding(horizontal = 12.dp, vertical = 12.dp),
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { AppButton(onClick = onDismiss, label = "Cancel") },
    )
}
