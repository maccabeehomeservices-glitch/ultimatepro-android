package com.ultimatepro.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import kotlinx.coroutines.tasks.await
import javax.inject.Inject

// David 2026-12-11 (his 78 / QA#126): everyone (technicians included, owner included) can edit
// their own team details and leave or rejoin the team without being locked out. The login
// (email, password, role, access) is separate and stays. Same as web /account.
data class MyAccountState(
    val loading: Boolean = true, val saving: Boolean = false,
    val first: String = "", val last: String = "", val phone: String = "",
    val email: String = "", val onTeam: Boolean = true, val message: String? = null,
    val protection: Protection? = null,       // only for people in more than one company
)

/** The person's own confirmed cell and what this device may do. The server leaves it out for one-company people. */
data class Protection(val phones: List<String>, val full: Boolean, val canApprove: Boolean, val backupLeft: Int)
data class CodeSent(val hint: String, val testCode: String?)

@HiltViewModel
class MyAccountViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _s = MutableStateFlow(MyAccountState()); val state = _s.asStateFlow()

    fun load() = viewModelScope.launch {
        _s.update { it.copy(loading = true, message = null) }
        loadProtection()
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

    // Only the person changes their own password and email (David 2026-12-24). onDone(error or null, text).
    fun changePassword(current: String, new: String, onDone: (String?, String) -> Unit) = viewModelScope.launch {
        val device = try { com.google.firebase.messaging.FirebaseMessaging.getInstance().token.await() } catch (e: Exception) { null }
        when (val r = repo.changeMyPassword(current, new, device)) {
            is Result.Success -> onDone(null, "Your password was changed. Use it the next time you sign in.")
            is Result.Error -> onDone(r.message, "")
        }
    }
    private fun sent(d: Map<String, Any?>) = CodeSent(d["hint"].toString(), d["test_code"]?.toString())
    /** In several companies the first call texts a code (onCode); the second one, with the code, sends the link. */
    fun changeEmail(email: String, current: String, code: String?, onCode: (CodeSent) -> Unit, onDone: (String?, String) -> Unit) = viewModelScope.launch {
        when (val r = repo.changeMyEmail(email.trim(), current, code)) {
            is Result.Success -> if (r.data["need_code"] == true) onCode(sent(r.data)) else onDone(null, r.data["message"]?.toString() ?: "We sent a link to the new address.")
            is Result.Error -> onDone(r.message, "")
        }
    }

    fun loadProtection() = viewModelScope.launch {
        val d = (repo.protection() as? Result.Success)?.data ?: return@launch
        _s.update { it.copy(protection = if (d["show"] != true) null else Protection((d["phones"] as? List<*>).orEmpty().map { p -> p.toString() },
            d["full"] == true, d["can_approve"] == true, (d["backup_left"] as? Number)?.toInt() ?: 0)) }
    }
    fun phoneCode(phone: String, current: String, onCode: (CodeSent) -> Unit, onError: (String) -> Unit) = viewModelScope.launch {
        when (val r = repo.phoneCode(phone, current)) { is Result.Success -> onCode(sent(r.data)); is Result.Error -> onError(r.message) }
    }
    fun savePhone(code: String, onDone: (String?, String) -> Unit) = viewModelScope.launch {
        when (val r = repo.savePhone(code)) { is Result.Success -> { loadProtection(); onDone(null, "Your cell phone is confirmed.") }; is Result.Error -> onDone(r.message, "") }
    }
    fun backupCodes(current: String, onCodes: (List<String>) -> Unit, onError: (String) -> Unit) = viewModelScope.launch {
        when (val r = repo.backupCodes(current)) { is Result.Success -> { loadProtection(); onCodes((r.data["codes"] as? List<*>).orEmpty().map { it.toString() }) }; is Result.Error -> onError(r.message) }
    }
    fun approve(number: String, onDone: (String?, String) -> Unit) = viewModelScope.launch {
        when (val r = repo.confirmStep("approve", null, "number" to number)) { is Result.Success -> onDone(null, "Approved. The other device opens by itself."); is Result.Error -> onDone(r.message, "") }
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
    var signIn by remember { mutableStateOf<String?>(null) }      // "password" | "email"
    var signInDone by remember { mutableStateOf<String?>(null) }
    var protect by remember { mutableStateOf<String?>(null) }    // "phone" | "codes" | "approve"
    var protectDone by remember { mutableStateOf<String?>(null) }
    val close = { com.ultimatepro.data.session.UnsavedWork.discarded(); onDismiss() }

    AlertDialog(
        onDismissRequest = close,
        title = { Text("My Account") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                OutlinedTextField(first, { first = it }, label = { Text("First name *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(last, { last = it }, label = { Text("Last name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(phone, { phone = it }, label = { Text("Phone") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                HorizontalDivider()
                Text("Sign-in", style = MaterialTheme.typography.labelMedium)
                Text(s.email, style = MaterialTheme.typography.bodyMedium)
                Text("Only you can change your email and password.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                signInDone?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AppColors.Green) }
                AppButton(onClick = { signInDone = null; signIn = "password" }, label = "Change password", modifier = Modifier.fillMaxWidth())
                AppButton(onClick = { signInDone = null; signIn = "email" }, label = "Change email", modifier = Modifier.fillMaxWidth())
                s.protection?.let { p ->
                    HorizontalDivider()
                    Text("Sign-in protection", style = MaterialTheme.typography.labelMedium)
                    Text("Your own cell: " + (p.phones.joinToString().ifBlank { "not confirmed yet" }), style = MaterialTheme.typography.bodyMedium)
                    if (p.full) Text("Backup codes left: ${p.backupLeft}", style = MaterialTheme.typography.bodyMedium)
                    Text("After a password reset we text a code to this phone. No company can see or change it." + if (p.full) "" else " A new number counts only for the companies open on this device.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    protectDone?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AppColors.Green) }
                    AppButton(onClick = { protectDone = null; protect = "phone" }, label = "Change cell phone", wrap = true, modifier = Modifier.fillMaxWidth())
                    if (p.full) AppButton(onClick = { protectDone = null; protect = "codes" }, label = "New backup codes", wrap = true, modifier = Modifier.fillMaxWidth())
                    if (p.canApprove) AppButton(onClick = { protectDone = null; protect = "approve" }, label = "Approve another device", wrap = true, modifier = Modifier.fillMaxWidth())
                }
                HorizontalDivider()
                Text(if (s.onTeam) "You are on the team." else "You are not on the team.", style = MaterialTheme.typography.bodyMedium)
                if (s.onTeam) AppButton(onClick = { confirmLeave = true }, label = "Leave team", labelColor = AppColors.Red, modifier = Modifier.fillMaxWidth())
                else AppButton(onClick = { vm.setOnTeam(true) }, label = "Rejoin team", modifier = Modifier.fillMaxWidth())
                s.message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AppColors.Blue) }
            }
        },
        confirmButton = { AppButton(onClick = { vm.save(first, last, phone) {} }, label = "Save", enabled = first.isNotBlank() && !s.saving, loading = s.saving) },
        dismissButton = { AppButton(onClick = close, label = "Close") },
    )
    signIn?.let { what -> SignInDialog(what, vm, onDismiss = { signIn = null }) { signInDone = it; signIn = null } }
    protect?.let { what -> ProtectDialog(what, vm, onDismiss = { protect = null }) { protectDone = it; protect = null } }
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

@Composable
private fun SignInDialog(what: String, vm: MyAccountViewModel, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var email by remember { mutableStateOf("") }
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val password = what == "password"
    var sent by remember { mutableStateOf<CodeSent?>(null) }      // several companies: a texted code first
    var code by remember { mutableStateOf("") }

    @Composable
    fun secret(value: String, label: String, on: (String) -> Unit) = OutlinedTextField(value, on, label = { Text(label) }, singleLine = true,
        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password), modifier = Modifier.fillMaxWidth())

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (password) "Change password" else "Change email") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                error?.let { Text(it, color = AppColors.Red, style = MaterialTheme.typography.bodySmall) }
                if (!password) OutlinedTextField(email, { email = it }, label = { Text("New email") }, singleLine = true, enabled = sent == null,
                    keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Email), modifier = Modifier.fillMaxWidth())
                secret(current, "Current password") { current = it }
                if (password) { secret(next, "New password") { next = it }; secret(again, "New password again") { again = it } }
                else sent?.let { CodeField(it, code) { v -> code = v } }
                if (!password) Text("We send a link to the new address. Your email changes when you open it.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            AppButton(label = if (password) "Change password" else if (sent != null) "Confirm" else "Send link", loading = busy,
                enabled = !busy && (sent == null || code.isNotBlank()) && current.isNotBlank() && (if (password) next.isNotBlank() else email.isNotBlank()),
                onClick = {
                    val done: (String?, String) -> Unit = { err, text -> busy = false; if (err == null) onDone(text) else error = err }
                    error = null
                    when {
                        password && next.length < 8 -> error = "The new password must be at least 8 characters"
                        password && next != again -> error = "The two new passwords are not the same"
                        password -> { busy = true; vm.changePassword(current, next, done) }
                        else -> { busy = true; vm.changeEmail(email, current, code.takeIf { sent != null }, { busy = false; sent = it }, done) }
                    }
                })
        },
        dismissButton = { AppButton(onClick = onDismiss, label = "Cancel", enabled = !busy) },
    )
}

@Composable
private fun CodeField(sent: CodeSent, code: String, on: (String) -> Unit) {
    Text("We texted a code to ${sent.hint}.", style = MaterialTheme.typography.bodySmall)
    sent.testCode?.let { Text("Test site: no text is sent. The code is $it.", style = MaterialTheme.typography.bodySmall) }
    OutlinedTextField(code, on, label = { Text("Code") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
}

@Composable
private fun ProtectDialog(what: String, vm: MyAccountViewModel, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var current by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }          // the new phone, or the number on the other device
    var code by remember { mutableStateOf("") }
    var sent by remember { mutableStateOf<CodeSent?>(null) }
    var codes by remember { mutableStateOf<List<String>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val finish: (String?, String) -> Unit = { err, text -> busy = false; if (err == null) onDone(text) else error = err }
    val failed: (String) -> Unit = { busy = false; error = it }
    val small = MaterialTheme.typography.bodySmall

    AlertDialog(
        onDismissRequest = { if (!busy && codes == null) onDismiss() },
        title = { Text(when (what) { "phone" -> "Your own cell phone"; "codes" -> "Backup codes"; else -> "Approve another device" }) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                error?.let { Text(it, color = AppColors.Red, style = small) }
                val list = codes
                if (list != null) {
                    Text("Print these or write them down. Each works once. Your old codes no longer work, and we show these only now.", style = small)
                    Text(list.joinToString("\n"), Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, style = MaterialTheme.typography.titleMedium)
                } else {
                    if (what == "approve") Text("Only if you are signing in on another device right now. Type the number that device shows. Never do this because someone asks you to.", style = small)
                    if (what == "approve" || (what == "phone" && sent == null)) OutlinedTextField(value, { value = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        label = { Text(if (what == "phone") "New cell phone" else "Number on the other device") }, keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Phone))
                    sent?.let { CodeField(it, code) { v -> code = v } }
                    if (what == "codes" || (what == "phone" && sent == null)) OutlinedTextField(current, { current = it }, label = { Text("Current password") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password))
                }
            }
        },
        confirmButton = {
            if (codes != null) AppButton(onClick = { onDone("New backup codes saved.") }, label = "I saved them")
            else AppButton(label = when { what == "phone" && sent == null -> "Text me a code"; what == "phone" -> "Confirm"; what == "codes" -> "Show new codes"; else -> "Approve" }, loading = busy,
                enabled = !busy && when { sent != null -> code.isNotBlank(); what == "phone" -> value.isNotBlank() && current.isNotBlank(); what == "codes" -> current.isNotBlank(); else -> value.isNotBlank() },
                onClick = {
                    error = null; busy = true
                    when {
                        sent != null -> vm.savePhone(code, finish)
                        what == "phone" -> vm.phoneCode(value, current, { busy = false; sent = it }, failed)
                        what == "codes" -> vm.backupCodes(current, { busy = false; codes = it }, failed)
                        else -> vm.approve(value, finish)
                    }
                })
        },
        dismissButton = { if (codes == null) AppButton(onClick = onDismiss, label = "Cancel", enabled = !busy) },
    )
}
