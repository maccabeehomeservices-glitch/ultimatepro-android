package com.ultimatepro.ui.jobs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.ui.common.AppColors
import com.ultimatepro.ui.common.CRMCard
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

// David's 102 (2026-12-16): messages to the job's outside source. Each source picks per event
// Automatic / Manual / Off (Settings > Job Sources). This card is the Manual side: after a closing
// "Send closing to source", after a cancel "Send cancel to source" (with the reason). The text comes
// ready from GET /jobs/:id/source-notice and can be edited, then sent by text or email, or copied.
// Shown only with "See source rates". Same card and words as web (components/SourceNoticeCard.jsx).

@HiltViewModel
class SourceNoticeViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _st = MutableStateFlow<Map<String, Any?>?>(null)
    val st = _st.asStateFlow()
    private val _text = MutableStateFlow("")
    val text = _text.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _msg = MutableStateFlow<String?>(null)
    val msg = _msg.asStateFlow()

    fun load(jobId: String) = viewModelScope.launch {
        _st.value = (repo.getSourceNotice(jobId) as? Result.Success)?.data
    }
    fun loadText(jobId: String, event: String) = viewModelScope.launch {
        _text.value = ""
        when (val r = repo.getSourceNotice(jobId, event)) {
            is Result.Success -> _text.value = r.data["text"]?.toString() ?: ""
            is Result.Error -> _msg.value = r.message
        }
    }
    fun setText(t: String) { _text.value = t }
    fun send(jobId: String, event: String, via: List<String>, done: () -> Unit) = viewModelScope.launch {
        _busy.value = true
        when (val r = repo.sendSourceNotice(jobId, event, _text.value, via)) {
            is Result.Success -> { _msg.value = "Sent to ${_st.value?.get("source_name") ?: "source"}"; load(jobId); done() }
            is Result.Error -> _msg.value = r.message
        }
        _busy.value = false
    }
    fun say(m: String) { _msg.value = m }
    fun clearMsg() { _msg.value = null }
}

val SOURCE_EVENT_LABEL = mapOf("scheduled" to "schedule", "en_route" to "on the way", "arrived" to "arrived", "completed" to "closing", "cancelled" to "cancel")
private val MODE_LABEL = mapOf("auto" to "Automatic", "manual" to "Manual", "off" to "Off")

fun sourceEventFor(status: String?): String? = when (status) {
    "completed", "holding" -> "completed"
    "cancelled" -> "cancelled"
    "en_route" -> "en_route"
    "in_progress" -> "arrived"
    "scheduled" -> "scheduled"
    else -> null
}

private fun fmtWhen(iso: String?): String = try {
    val i = java.time.Instant.parse(iso)
    java.time.format.DateTimeFormatter.ofPattern("MMM d, h:mm a").withZone(java.time.ZoneId.systemDefault()).format(i)
} catch (_: Exception) { "" }

@Composable
fun SourceNoticeCard(jobId: String, status: String?) {
    val vm: SourceNoticeViewModel = hiltViewModel(key = "source-notice-$jobId")
    val st by vm.st.collectAsState()
    val text by vm.text.collectAsState()
    val busy by vm.busy.collectAsState()
    val msg by vm.msg.collectAsState()
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(jobId, status) { vm.load(jobId) }
    val event = sourceEventFor(status) ?: return
    val s = st ?: return
    val sourceName = s["source_name"]?.toString() ?: "source"
    val phone = s["phone"]?.toString()
    val email = s["email"]?.toString()
    val mode = (s["modes"] as? Map<*, *>)?.get(event)?.toString() ?: "manual"
    val lastSent = (s["sent"] as? List<*>)?.mapNotNull { it as? Map<*, *> }?.firstOrNull { it["event"] == event }
    val label = SOURCE_EVENT_LABEL[event] ?: event
    val ctx = LocalContext.current

    CRMCard {
        Text("Source: $sourceName", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
        val sentText = lastSent?.let { n ->
            val via = n["via"]?.toString()?.replace("sms", "text")?.replace(",", " and ")
            " · sent ${fmtWhen(n["sent_at"]?.toString())}${if (!via.isNullOrBlank()) " by $via" else ""}"
        } ?: " · not sent"
        Text("${label.replaceFirstChar { it.uppercase() }} message: ${MODE_LABEL[mode] ?: mode}$sentText",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        msg?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = AppColors.Blue); LaunchedEffect(it) { kotlinx.coroutines.delay(3000); vm.clearMsg() } }
        if (mode != "off") {
            Spacer(Modifier.height(6.dp))
            AppButton(onClick = { vm.loadText(jobId, event); open = true },
                label = if (lastSent != null) "Send $label to source again" else "Send $label to source",
                modifier = Modifier.fillMaxWidth())
        }
    }

    if (open) {
        var sms by remember { mutableStateOf(phone != null) }
        var mail by remember { mutableStateOf(phone == null && email != null) }
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("Send $label to $sourceName", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = text, onValueChange = { vm.setText(it) }, label = { Text("Message") },
                        minLines = 6, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp))
                    if (event == "cancelled" && s["cancel_reason"] == null)
                        Text("No cancel reason was saved on the job. Add one above if you want.", style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = sms, onCheckedChange = { sms = it }, enabled = phone != null)
                        Text("Text ${phone ?: "(no phone)"}", style = MaterialTheme.typography.bodySmall)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = mail, onCheckedChange = { mail = it }, enabled = email != null)
                        Text("Email ${email ?: "(no email)"}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                AppButton(onClick = {
                    val via = listOfNotNull(if (sms) "sms" else null, if (mail) "email" else null)
                    if (via.isEmpty()) vm.say("Pick text or email") else vm.send(jobId, event, via) { open = false }
                }, label = if (busy) "Sending..." else "Send", enabled = !busy && text.isNotBlank())
            },
            dismissButton = {
                AppButton(onClick = {
                    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Message", text))
                    vm.say("Copied")
                }, label = "Copy")
            }
        )
    }
}
