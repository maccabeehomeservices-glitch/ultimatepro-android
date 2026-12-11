package com.ultimatepro.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.ui.common.AppColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

// David 2026-12-11 (his 78 / QA#126): everyone (technicians included, owner included) can edit
// their own team details and leave or rejoin the team without being locked out. The login
// (email, password, role, access) is separate and stays. Same as web /account.
data class MyAccountState(
    val loading: Boolean = true, val saving: Boolean = false,
    val first: String = "", val last: String = "", val phone: String = "",
    val email: String = "", val onTeam: Boolean = true, val message: String? = null,
)

@HiltViewModel
class MyAccountViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _s = MutableStateFlow(MyAccountState()); val state = _s.asStateFlow()

    fun load() = viewModelScope.launch {
        _s.update { it.copy(loading = true, message = null) }
        when (val r = repo.getMe()) {
            is Result.Success -> {
                @Suppress("UNCHECKED_CAST")
                val u = (r.data["user"] as? Map<String, Any?>) ?: emptyMap()
                _s.update { it.copy(loading = false,
                    first = u["first_name"]?.toString() ?: "", last = u["last_name"]?.toString() ?: "",
                    phone = u["phone"]?.toString() ?: "", email = u["email"]?.toString() ?: "",
                    onTeam = u["on_team"] != false) }
            }
            is Result.Error -> _s.update { it.copy(loading = false, message = r.message) }
        }
    }

    fun save(first: String, last: String, phone: String, onDone: () -> Unit) = viewModelScope.launch {
        _s.update { it.copy(saving = true) }
        when (val r = repo.updateMyDetails(first.trim(), last.trim(), phone.trim())) {
            is Result.Success -> { _s.update { it.copy(saving = false, message = "Your details were saved") }; load(); onDone() }
            is Result.Error -> _s.update { it.copy(saving = false, message = r.message) }
        }
    }

    fun setOnTeam(onTeam: Boolean) = viewModelScope.launch {
        when (val r = repo.setOnTeam(onTeam)) {
            is Result.Success -> { _s.update { it.copy(onTeam = onTeam, message = if (onTeam) "You are back on the team" else "You left the team. Your login still works.") } }
            is Result.Error -> _s.update { it.copy(message = r.message) }
        }
    }
}

/** QA#118: keeps the phone's notification switches in step with the server (shared with web).
 *  The local DataStore copy stays, because the push service filters with it. */
@HiltViewModel
class NotifPrefsSyncViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    fun pull(prefs: com.ultimatepro.ui.common.NotificationPreferences) = viewModelScope.launch {
        val r = repo.getNotificationPrefs()
        if (r is Result.Success && r.data["stored"] == false) {
            // First sync: the server has nothing yet, so keep the phone's switches and push them up.
            repo.setNotificationPref("new_jobs", prefs.newJobs.first())
            repo.setNotificationPref("job_status", prefs.statusUpdates.first())
            repo.setNotificationPref("partner_jobs", prefs.partnerJobs.first())
            repo.setNotificationPref("new_bookings", prefs.newBookings.first())
            repo.setNotificationPref("estimate_signed", prefs.estimateSigned.first())
        } else if (r is Result.Success) {
            val m = r.data
            prefs.setNewJobs(m["new_jobs"] != false); prefs.setStatusUpdates(m["job_status"] != false)
            prefs.setPartnerJobs(m["partner_jobs"] != false); prefs.setNewBookings(m["new_bookings"] != false)
            prefs.setEstimateSigned(m["estimate_signed"] != false)
        }
    }
    fun push(key: String, on: Boolean) = viewModelScope.launch { repo.setNotificationPref(key, on) }
}

@Composable
fun MyAccountDialog(onDismiss: () -> Unit, vm: MyAccountViewModel = hiltViewModel()) {
    val s by vm.state.collectAsState()
    LaunchedEffect(Unit) { vm.load() }
    var first by remember(s.first) { mutableStateOf(s.first) }
    var last by remember(s.last) { mutableStateOf(s.last) }
    var phone by remember(s.phone) { mutableStateOf(s.phone) }
    var confirmLeave by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("My Account") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                OutlinedTextField(first, { first = it }, label = { Text("First name *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(last, { last = it }, label = { Text("Last name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(phone, { phone = it }, label = { Text("Phone") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Sign-in email: ${s.email}. Your email, password and access are managed separately.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                HorizontalDivider()
                Text(if (s.onTeam) "You are on the team." else "You are not on the team.", style = MaterialTheme.typography.bodyMedium)
                if (s.onTeam) AppButton(onClick = { confirmLeave = true }, label = "Leave team", labelColor = AppColors.Red, modifier = Modifier.fillMaxWidth())
                else AppButton(onClick = { vm.setOnTeam(true) }, label = "Rejoin team", modifier = Modifier.fillMaxWidth())
                s.message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AppColors.Blue) }
            }
        },
        confirmButton = { AppButton(onClick = { vm.save(first, last, phone) {} }, label = "Save", enabled = first.isNotBlank() && !s.saving, loading = s.saving) },
        dismissButton = { AppButton(onClick = onDismiss, label = "Close") },
    )
    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("Leave the team?") },
            text = { Text("You will no longer show as a team member or technician, and jobs can't be assigned to you. Your login, email, password and access stay the same. You can rejoin at any time.") },
            confirmButton = { AppButton(onClick = { confirmLeave = false; vm.setOnTeam(false) }, label = "Leave team", labelColor = AppColors.Red) },
            dismissButton = { AppButton(onClick = { confirmLeave = false }, label = "Cancel") },
        )
    }
}
