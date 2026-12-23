package com.ultimatepro.ui.customers

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.domain.model.SmsConsent
import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.ui.common.AppColors
import com.ultimatepro.ui.common.CRMCard
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

// Texting consent record on the customer screen (David 2026-12-18, texting plan). Who agreed, how, when
// and by whom; STOP / START texts are recorded by themselves. Hidden unless the server switch is on.
// Web mirrors this (components/SmsConsentCard.jsx).

@HiltViewModel
class SmsConsentViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _data = MutableStateFlow<SmsConsent?>(null)
    val data = _data.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _msg = MutableStateFlow<String?>(null)
    val msg = _msg.asStateFlow()

    fun load(customerId: String) {
        viewModelScope.launch {
            _data.value = (repo.getSmsConsent(customerId) as? Result.Success)?.data
        }
    }

    fun record(customerId: String, status: String, method: String, note: String, done: () -> Unit) {
        viewModelScope.launch {
            _busy.value = true
            when (val r = repo.recordSmsConsent(customerId, status, method, note.ifBlank { null })) {
                is Result.Success -> { _msg.value = "Recorded"; done() }
                is Result.Error -> _msg.value = r.message
            }
            _busy.value = false
            load(customerId)
        }
    }

    fun clearMsg() { _msg.value = null }
}

private fun shortDate(iso: String?): String = iso?.take(10) ?: ""

@Composable
fun SmsConsentRow(customerId: String, vm: SmsConsentViewModel = hiltViewModel()) {
    val ctx = LocalContext.current
    val data by vm.data.collectAsState()
    val busy by vm.busy.collectAsState()
    val msg by vm.msg.collectAsState()
    LaunchedEffect(customerId) { vm.load(customerId) }
    LaunchedEffect(msg) { msg?.let { Toast.makeText(ctx, it, Toast.LENGTH_SHORT).show(); vm.clearMsg() } }
    val d = data ?: return
    if (!d.available) return

    var formStatus by remember { mutableStateOf<String?>(null) }   // "granted" | "revoked" while the dialog is open
    var method by remember { mutableStateOf("verbal") }
    var note by remember { mutableStateOf("") }

    CRMCard(Modifier.fillMaxWidth().testTag("sms_consent")) {
        Text("TEXTING CONSENT", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        if (d.current.isEmpty()) Text("Not recorded yet", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        d.current.forEach { c ->
            Column(Modifier.padding(bottom = 4.dp)) {
                Row {
                    Text(if (c.status == "granted") "Agreed to texts" else "Opted out", fontWeight = FontWeight.SemiBold,
                        color = if (c.status == "granted") AppColors.Green else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    Text(" · ${c.phone}", style = MaterialTheme.typography.bodyMedium)
                }
                val parts = listOfNotNull(c.method_text ?: c.method, c.recorded_by?.let { "by $it" }, shortDate(c.created_at).ifBlank { null }, c.note)
                Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { method = "verbal"; note = ""; formStatus = "granted" }, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("sms_consent_record")) { Text("Record consent") }
            OutlinedButton(onClick = { method = "verbal"; note = ""; formStatus = "revoked" }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Record opt-out") }
        }
    }

    formStatus?.let { st ->
        AlertDialog(
            onDismissRequest = { formStatus = null },
            title = { Text(if (st == "revoked") "Record opt-out" else "Record texting consent") },
            text = {
                Column {
                    Text("How", style = MaterialTheme.typography.labelMedium)
                    d.methods.forEach { m ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { method = m.value }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = method == m.value, onClick = { method = m.value })
                            Text(m.label)
                        }
                    }
                    OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Note (optional)") },
                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), singleLine = true)
                }
            },
            confirmButton = { AppButton(onClick = { vm.record(customerId, st, method, note) { formStatus = null } }, label = "Save", enabled = !busy, loading = busy) },
            dismissButton = { TextButton(onClick = { formStatus = null }) { Text("Cancel") } },
        )
    }
}
