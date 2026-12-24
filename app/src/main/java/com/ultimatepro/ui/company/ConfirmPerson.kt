package com.ultimatepro.ui.company

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.domain.model.AuthResponse
import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.ui.common.AppColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

// "Confirm it is you" after a password reset (David 2026-12-24): a code texted to the person's own
// phone, or without that phone: a backup code, a device that is still signed in, or a company.
// It never says which companies wait, or how many. Same as web components/ConfirmPerson.jsx.

data class PhoneChoice(val id: String, val hint: String)
data class ConfirmState(
    val phones: List<PhoneChoice>? = null, val step: String = "phone",     // phone | code | backup | number
    val phoneId: String = "", val hint: String = "", val minutes: Int = 10, val testCode: String? = null,
    val number: String? = null, val wait: Int = 0, val busy: Boolean = false, val error: String? = null,
)

@HiltViewModel
class ConfirmPersonViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _s = MutableStateFlow(ConfirmState()); val state = _s.asStateFlow()
    private fun failed(r: Result.Error) = _s.update { it.copy(busy = false, error = r.message, wait = (r.data?.get("retry_in") as? Number)?.toInt() ?: it.wait) }

    fun start(pending: String?) = viewModelScope.launch {
        _s.value = ConfirmState()
        when (val r = repo.confirmStep("state", pending)) {
            is Result.Success -> _s.update { it.copy(phones = (r.data["phones"] as? List<*>).orEmpty().mapNotNull { p -> (p as? Map<*, *>)?.let { m -> PhoneChoice(m["id"].toString(), m["hint"].toString()) } }) }
            is Result.Error -> _s.update { it.copy(phones = emptyList(), error = r.message) }
        }
    }
    fun go(step: String) = _s.update { it.copy(step = step, error = null) }
    fun send(pending: String?, phoneId: String) = viewModelScope.launch {
        _s.update { it.copy(busy = true, error = null, phoneId = phoneId) }
        when (val r = repo.confirmStep("code", pending, "phone_id" to phoneId)) {
            is Result.Success -> _s.update { it.copy(busy = false, step = "code", wait = 60, hint = r.data["hint"].toString(),
                minutes = (r.data["minutes"] as? Number)?.toInt() ?: 10, testCode = r.data["test_code"]?.toString()) }
            is Result.Error -> failed(r)
        }
    }
    fun check(pending: String?, value: String, onOpened: (AuthResponse) -> Unit) = viewModelScope.launch {
        _s.update { it.copy(busy = true, error = null) }
        when (val r = repo.confirmPerson(pending, if (_s.value.step == "backup") "backup_code" else "code", value.trim())) {
            is Result.Success -> onOpened(r.data)
            is Result.Error -> failed(r)
        }
    }
    fun ask(pending: String?) = viewModelScope.launch {
        _s.update { it.copy(busy = true, error = null) }
        when (val r = repo.confirmStep("ask", pending)) {
            is Result.Success -> _s.update { it.copy(busy = false, step = "number", number = r.data["number"].toString()) }
            is Result.Error -> failed(r)
        }
    }
    suspend fun opened(pending: String?): AuthResponse? = repo.confirmedSession(pending)
    fun tick() = _s.update { it.copy(wait = (it.wait - 1).coerceAtLeast(0)) }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun ConfirmPerson(pending: String?, onOpened: (AuthResponse) -> Unit, vm: ConfirmPersonViewModel = hiltViewModel()) {
    val s by vm.state.collectAsState()
    var value by remember(s.step) { mutableStateOf("") }
    val done by rememberUpdatedState(onOpened)
    LaunchedEffect(pending) { vm.start(pending) }
    LaunchedEffect(s.wait) { if (s.wait > 0) { delay(1000); vm.tick() } }
    // Somebody types the number on another device or in the office: this screen opens by itself.
    LaunchedEffect(s.step, s.number) { while (s.step == "number") { delay(4000); vm.opened(pending)?.let { done(it); return@LaunchedEffect } } }
    val small = MaterialTheme.typography.bodySmall
    val wide = Modifier.fillMaxWidth()

    Column(Modifier.fillMaxWidth().semantics { testTagsAsResourceId = true }.testTag("confirm-person"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        s.error?.let { Text(it, color = AppColors.Red, style = small) }
        when (s.step) {
            "phone" -> {
                Text(if (s.phones == null) "Loading..." else if (s.phones!!.isEmpty()) "Your password was reset. Confirm it is you to go on."
                    else "Your password was reset. To protect you, enter a code we text to your own phone.", style = small)
                s.phones.orEmpty().forEach { p -> AppButton(wrap = true, onClick = { vm.send(pending, p.id) }, label = "Text a code to ${p.hint}", enabled = !s.busy, modifier = wide) }
                if (s.phones != null) {
                    HorizontalDivider()
                    Text("No access to that phone?", style = small, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    AppButton(wrap = true, onClick = { vm.go("backup") }, label = "Use a backup code", enabled = !s.busy, modifier = wide)
                    AppButton(wrap = true, onClick = { vm.ask(pending) }, label = "Ask another device or my company", enabled = !s.busy, modifier = wide)
                }
            }
            "code", "backup" -> {
                val code = s.step == "code"
                if (code) Text("We texted a code to ${s.hint}. It works for ${s.minutes} minutes.", style = small)
                if (code) s.testCode?.let { Text("Test site: no text is sent. The code is $it.", style = small) }
                OutlinedTextField(value, { value = it }, label = { Text(if (code) "Code" else "Backup code") }, singleLine = true, modifier = wide,
                    keyboardOptions = KeyboardOptions(keyboardType = if (code) KeyboardType.Number else KeyboardType.Ascii))
                AppButton(wrap = true, onClick = { vm.check(pending, value) { done(it) } }, label = "Confirm", enabled = value.isNotBlank() && !s.busy, loading = s.busy, modifier = wide)
                if (code) AppButton(wrap = true, onClick = { vm.send(pending, s.phoneId) }, label = if (s.wait > 0) "Send a new code in ${s.wait} s" else "Send a new code", enabled = s.wait == 0 && !s.busy, modifier = wide)
            }
            "number" -> {
                Text(s.number.orEmpty(), wide.testTag("ask-number"), fontSize = 34.sp, letterSpacing = 6.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Text("A device where you are still signed in: open My Account there, choose Approve another device, and type this number.", style = small)
                Text("Or call someone who manages the team in your company. They open your name on the Team page, choose Confirm it is them, and type this number. That opens their company only.", style = small)
                Text("Give this number only to someone you called yourself. It works for 15 minutes, and this page opens by itself.", style = small, color = MaterialTheme.colorScheme.onSurfaceVariant)
                AppButton(wrap = true, onClick = { vm.ask(pending) }, label = "Show a new number", enabled = !s.busy, modifier = wide)
            }
        }
        if (s.step != "phone") AppButton(wrap = true, onClick = { vm.go("phone") }, label = "Back", enabled = !s.busy, modifier = wide)
    }
}

/** The same step from inside the app (company picker, "Open another company"). */
@Composable
fun ConfirmPersonDialog(onOpened: (AuthResponse) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},                                   // a tap outside must not lose the code
        title = { Text("Confirm it is you") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { ConfirmPerson(null, onOpened) } },
        confirmButton = { AppButton(wrap = true, onClick = onDismiss, label = "Close") },
    )
}
