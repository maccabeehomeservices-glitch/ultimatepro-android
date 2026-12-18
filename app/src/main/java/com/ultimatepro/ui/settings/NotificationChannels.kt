package com.ultimatepro.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.ui.common.NotificationPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

// QA#147: each person picks, per kind of alert, how it reaches them: Push, Email, Text.
// Same server settings as web Settings > Notifications (GET/PUT /settings/notifications `channels`).
data class NotifType(val key: String, val label: String, val group: String)
data class NotifChannelsState(
    val loading: Boolean = true,
    val types: List<NotifType> = emptyList(),
    val channels: Map<String, Map<String, Boolean>> = emptyMap(),
    val hasPhone: Boolean = false,
    val saving: String? = null,
    val message: String? = null,
    // Company-wide tech reminder (null = hidden: no team_settings full, or the server does not have it yet)
    val techReminderMinutes: Int? = null,
    val techReminderSaving: Boolean = false,
)

val TECH_REMINDER_CHOICES = listOf(0 to "Off", 15 to "15 min", 30 to "30 min", 60 to "1 hour", 120 to "2 hours")

val NOTIF_CHANNELS = listOf("push" to "Push", "email" to "Email", "text" to "Text")
private val GROUP_ORDER = listOf("Messages", "Jobs", "Partners", "Money")

@HiltViewModel
class NotifChannelsViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _s = MutableStateFlow(NotifChannelsState())
    val state = _s.asStateFlow()

    private fun apply(m: Map<String, Any?>) {
        @Suppress("UNCHECKED_CAST")
        val types = (m["types"] as? List<Map<String, Any?>>).orEmpty().map {
            NotifType(it["key"]?.toString() ?: "", it["label"]?.toString() ?: "", it["group"]?.toString() ?: "")
        }
        @Suppress("UNCHECKED_CAST")
        val ch = (m["channels"] as? Map<String, Map<String, Any?>>).orEmpty().mapValues { (_, v) ->
            v.mapValues { (_, b) -> b == true }
        }
        _s.update { it.copy(loading = false, types = types, channels = ch, hasPhone = m["has_phone"] == true) }
    }

    fun load() = viewModelScope.launch {
        when (val r = repo.getNotificationPrefs()) {
            is Result.Success -> apply(r.data)
            is Result.Error -> _s.update { it.copy(loading = false, message = r.message) }
        }
        loadTechReminder()
    }

    /** Only people with full Team settings see the company-wide card. Any error (404 before deploy) hides it quietly. */
    private suspend fun loadTechReminder() {
        if (!com.ultimatepro.domain.model.canUi(repo.getStoredRole(), repo.getStoredPermissions(), "team_settings", "full")) {
            _s.update { it.copy(techReminderMinutes = null) }; return
        }
        val mins = (repo.getTechReminderMinutes() as? Result.Success)?.data
        _s.update { it.copy(techReminderMinutes = mins) }
    }

    fun setTechReminder(minutes: Int) = viewModelScope.launch {
        val before = _s.value.techReminderMinutes
        _s.update { it.copy(techReminderSaving = true, techReminderMinutes = minutes) }
        when (val r = repo.setTechReminderMinutes(minutes)) {
            is Result.Success -> {
                _s.update { it.copy(techReminderSaving = false, message = "Saved") }
                loadTechReminder()
            }
            is Result.Error -> _s.update { it.copy(techReminderSaving = false, techReminderMinutes = before, message = r.message) }
        }
    }

    /** Saves one choice. The phone's own push filter is re-synced after, so the old switches match. */
    fun set(type: String, channel: String, on: Boolean, prefs: NotificationPreferences?) = viewModelScope.launch {
        val before = _s.value.channels
        _s.update { s -> s.copy(saving = "$type.$channel",
            channels = s.channels + (type to ((s.channels[type] ?: emptyMap()) + (channel to on)))) }
        when (val r = repo.setNotificationChannel(type, channel, on)) {
            is Result.Success -> {
                apply(r.data)
                _s.update { it.copy(saving = null, message = "Saved") }
                if (channel == "push" && prefs != null) syncLocal(prefs, r.data)
            }
            is Result.Error -> _s.update { it.copy(saving = null, channels = before, message = r.message) }
        }
    }

    private suspend fun syncLocal(prefs: NotificationPreferences, m: Map<String, Any?>) {
        prefs.setNewJobs(m["new_jobs"] != false); prefs.setStatusUpdates(m["job_status"] != false)
        prefs.setPartnerJobs(m["partner_jobs"] != false); prefs.setNewBookings(m["new_bookings"] != false)
        prefs.setEstimateSigned(m["estimate_signed"] != false)
    }

    fun clearMessage() = _s.update { it.copy(message = null) }
}

@Composable
fun NotificationChannelsDialog(
    prefs: NotificationPreferences?,
    onDismiss: () -> Unit,
    vm: NotifChannelsViewModel = hiltViewModel(),
) {
    val s by vm.state.collectAsState()
    LaunchedEffect(Unit) { vm.load() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Notifications") },
        text = {
            // Dialogs are their own window, so test tags need this here for Maestro to see them.
            @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
            Column(Modifier.semantics { testTagsAsResourceId = true }.verticalScroll(rememberScrollState())) {
                if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                s.techReminderMinutes?.let { mins ->
                    TechReminderCard(mins, s.techReminderSaving) { vm.setTechReminder(it) }
                    Spacer(Modifier.height(12.dp))
                }
                Text("Choose how each alert reaches you. These are your own choices; other people set theirs.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!s.loading && !s.hasPhone) {
                    Spacer(Modifier.height(4.dp))
                    Text("Text alerts need a mobile number on your profile.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                // Fixed space so "Saved" never shifts the grid under a finger.
                Box(Modifier.fillMaxWidth().heightIn(min = 24.dp), contentAlignment = Alignment.CenterStart) {
                    s.message?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall,
                            color = if (it == "Saved") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    }
                }
                GROUP_ORDER.forEach { group ->
                    val rows = s.types.filter { it.group == group }
                    if (rows.isEmpty()) return@forEach
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(group, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        NOTIF_CHANNELS.forEach { (_, label) ->
                            Text(label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(48.dp))
                        }
                    }
                    HorizontalDivider()
                    rows.forEach { t ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(t.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            NOTIF_CHANNELS.forEach { (ch, label) ->
                                val on = s.channels[t.key]?.get(ch) == true
                                val blocked = ch == "text" && !s.hasPhone && !on
                                Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) {
                                    Checkbox(
                                        checked = on,
                                        enabled = !blocked && s.saving != "${t.key}.$ch",
                                        onCheckedChange = { v -> vm.set(t.key, ch, v, prefs) },
                                        modifier = Modifier.semantics { contentDescription = "${t.label}: $label" },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TechReminderCard(minutes: Int, saving: Boolean, onPick: (Int) -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth().testTag("tech-reminder-card")) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Remind the tech before each job", fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TECH_REMINDER_CHOICES.forEach { (value, label) ->
                    FilterChip(
                        selected = minutes == value,
                        enabled  = !saving,
                        onClick  = { if (value != minutes) onPick(value) },
                        label    = { Text(label) },
                    )
                }
            }
            Text("One time for the whole company. Techs with the app get it the way they get new jobs (Push, Email, Text below). Roster techs get it by their Send jobs by setting.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** "30 min" / "1 hour" etc. for a saved tech reminder time; "Off" for 0. */
fun techReminderLabel(minutes: Int): String =
    TECH_REMINDER_CHOICES.firstOrNull { it.first == minutes }?.second ?: if (minutes <= 0) "Off" else "$minutes min"
