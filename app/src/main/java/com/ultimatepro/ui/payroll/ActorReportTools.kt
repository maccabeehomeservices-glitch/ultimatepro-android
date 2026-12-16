package com.ultimatepro.ui.payroll

// David's 102 (groups B and D): the statement tools web has on every per-actor report.
//   Send: email or text the statement for the period shown (POST /reports/{actor}/{id}/send).
//   Export: PDF or CSV of the same period, saved to Downloads (GET /reports/{actor}/{id}?format=).
//   Source paid marks: POST /reports/source/{id}/settle { job_ids | from,to, paid }.
// Same as web SendReportModal / ExportReportMenu / SourceReport.

import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.ui.common.AppButton
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ReportToolsViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _msg = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val msg = _msg.asSharedFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()

    fun send(actorType: String, id: String, from: String, to: String, via: String, format: String,
             email: String, phone: String, onDone: () -> Unit) {
        viewModelScope.launch {
            _busy.value = true
            val body = buildMap<String, Any?> {
                put("from", from); put("to", to); put("via", via); put("format", format)
                if (email.isNotBlank()) put("recipient_email", email.trim())
                if (phone.isNotBlank()) put("recipient_phone", phone.trim())
            }
            when (val r = repo.sendActorReport(actorType, id, body)) {
                is Result.Success -> {
                    @Suppress("UNCHECKED_CAST")
                    val to2 = (r.data["sent_to"] as? List<Any?>)?.joinToString(", ") ?: "Sent"
                    _msg.emit(to2); onDone()
                }
                is Result.Error -> _msg.emit(r.message ?: "Could not send")
                else -> {}
            }
            _busy.value = false
        }
    }

    fun export(context: Context, actorType: String, id: String, from: String, to: String, format: String, name: String) {
        viewModelScope.launch {
            _busy.value = true
            when (val r = repo.exportActorReport(actorType, id, mapOf("from" to from, "to" to to, "format" to format))) {
                is Result.Success -> {
                    val safe = name.replace(Regex("[^A-Za-z0-9]+"), "-").trim('-').ifBlank { actorType }
                    val file = "$safe-$from-to-$to.$format"
                    val ok = runCatching { saveToDownloads(context, r.data.bytes(), file, if (format == "pdf") "application/pdf" else "text/csv") }.isSuccess
                    _msg.emit(if (ok) "$file saved to Downloads" else "Could not save the file")
                }
                is Result.Error -> _msg.emit(r.message ?: "Export failed")
                else -> {}
            }
            _busy.value = false
        }
    }

    fun settleSource(id: String, jobIds: List<String>?, from: String, to: String, paid: Boolean, onDone: () -> Unit) {
        viewModelScope.launch {
            _busy.value = true
            val body: Map<String, Any?> = if (!jobIds.isNullOrEmpty()) mapOf("job_ids" to jobIds, "paid" to paid)
                else mapOf("from" to from, "to" to to, "paid" to paid)
            when (val r = repo.settleSource(id, body)) {
                is Result.Success -> {
                    val n = (r.data["updated"] as? Number)?.toInt() ?: 0
                    _msg.emit("$n job${if (n == 1) "" else "s"} marked ${if (paid) "paid" else "not paid"}"); onDone()
                }
                is Result.Error -> _msg.emit(r.message ?: "Could not save")
                else -> {}
            }
            _busy.value = false
        }
    }

    private fun saveToDownloads(context: Context, bytes: ByteArray, filename: String, mime: String) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, filename); put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("no uri")
        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
        values.clear(); values.put(MediaStore.Downloads.IS_PENDING, 0)
        context.contentResolver.update(uri, values, null, null)
    }
}

/** Export (PDF / CSV) and Send buttons for a per-actor statement. canSend gates Send. */
@Composable
fun ActorReportTools(
    actorType: String, id: String, from: String, to: String, actorName: String,
    defaultEmail: String?, defaultPhone: String?, canSend: Boolean,
    onMessage: (String) -> Unit,
    vm: ReportToolsViewModel = hiltViewModel(),
) {
    val ctx = LocalContext.current
    val busy by vm.busy.collectAsState()
    var menu by remember { mutableStateOf(false) }
    var sendOpen by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.msg.collect { onMessage(it) } }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f)) {
            AppButton(onClick = { menu = true }, label = "Export", leadingIcon = Icons.Default.Download,
                enabled = from.isNotBlank() && !busy, fillMaxWidth = true)
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("PDF") }, onClick = { menu = false; vm.export(ctx, actorType, id, from, to, "pdf", actorName) })
                DropdownMenuItem(text = { Text("CSV") }, onClick = { menu = false; vm.export(ctx, actorType, id, from, to, "csv", actorName) })
            }
        }
        if (canSend) Box(Modifier.weight(1f)) {
            AppButton(onClick = { sendOpen = true }, label = "Send", leadingIcon = Icons.Default.Send,
                enabled = from.isNotBlank() && !busy, fillMaxWidth = true)
        }
    }

    if (sendOpen) {
        var via by remember { mutableStateOf(if (defaultEmail.isNullOrBlank() && !defaultPhone.isNullOrBlank()) "sms" else "email") }
        var format by remember { mutableStateOf("pdf") }
        var email by remember { mutableStateOf(defaultEmail.orEmpty()) }
        var phone by remember { mutableStateOf(defaultPhone.orEmpty()) }
        AlertDialog(
            onDismissRequest = { if (!busy) sendOpen = false },
            title = { Text("Send statement") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("$actorName, $from to $to", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("email" to "Email", "sms" to "Text", "both" to "Both").forEach { (k, l) ->
                            FilterChip(selected = via == k, onClick = { via = k }, label = { Text(l) })
                        }
                    }
                    if (via != "sms") {
                        OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Email") },
                            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                            modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("pdf" to "PDF", "csv" to "CSV").forEach { (k, l) ->
                                FilterChip(selected = format == k, onClick = { format = k }, label = { Text(l) })
                            }
                        }
                    }
                    if (via != "email") {
                        OutlinedTextField(value = phone, onValueChange = { phone = it }, label = { Text("Phone") },
                            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                            modifier = Modifier.fillMaxWidth())
                        Text("The text has a link to the statement.", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = {
                AppButton(onClick = { vm.send(actorType, id, from, to, via, format, email, phone) { sendOpen = false } },
                    label = "Send", loading = busy,
                    enabled = (via == "sms" || email.isNotBlank()) && (via == "email" || phone.isNotBlank()))
            },
            dismissButton = { AppButton(onClick = { sendOpen = false }, label = "Cancel", enabled = !busy) },
        )
    }
}
