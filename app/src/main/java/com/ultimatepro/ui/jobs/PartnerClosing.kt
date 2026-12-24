package com.ultimatepro.ui.jobs

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.ui.common.AppColors
import com.ultimatepro.ui.common.formatMoney
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

// David's 87 (2026-12-13): partner closings need both sides. Shown to the sending company and to the
// partner on a shared job. Either side may change the numbers (parts, card fee, who pays the fee, who
// collected, this job's split); the other side approves or rejects. Both read GET /jobs/:id/closing.
// Same card and text as web (web/src/components/PartnerClosingCard.jsx).

@HiltViewModel
class PartnerClosingViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _st = MutableStateFlow<Map<String, Any?>?>(null)
    val st = _st.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _msg = MutableStateFlow<String?>(null)
    val msg = _msg.asStateFlow()

    fun load(jobId: String) = viewModelScope.launch {
        _st.value = (repo.getClosing(jobId) as? Result.Success)?.data
    }
    // toast: a pop-up for results that take the card off the screen (take back, approve take back),
    // so the person still sees what happened. Web shows the same words in its snackbar.
    fun act(jobId: String, action: String, body: Map<String, Any?>, ok: String, toast: android.content.Context? = null, done: () -> Unit) = viewModelScope.launch {
        _busy.value = true
        when (val r = repo.closingAction(jobId, action, body)) {
            is Result.Success -> { _msg.value = ok; toast?.let { android.widget.Toast.makeText(it, ok, android.widget.Toast.LENGTH_LONG).show() }; load(jobId); done() }
            is Result.Error -> _msg.value = r.message
        }
        _busy.value = false
    }
    // David 2026-12-23: the sending company takes the job back (POST /jobs/:id/take-back).
    fun takeBack(jobId: String, toast: android.content.Context, done: () -> Unit) = viewModelScope.launch {
        _busy.value = true
        when (val r = repo.takeBackJob(jobId)) {
            is Result.Success -> {
                val m = if (r.data["waiting_partner"] == true) "Sent to your partner to approve" else "Job taken back"
                _msg.value = m; android.widget.Toast.makeText(toast, m, android.widget.Toast.LENGTH_LONG).show(); load(jobId); done()
            }
            is Result.Error -> _msg.value = r.message
        }
        _busy.value = false
    }
    fun say(m: String) { _msg.value = m }
    fun clearMsg() { _msg.value = null }
}

private fun dnum(v: Any?): Double? = when (v) { is Number -> v.toDouble(); is String -> v.toDoubleOrNull(); else -> null }
private fun fmtN(v: Double?): String = v?.let { if (it == Math.floor(it)) it.toLong().toString() else it.toString() } ?: ""

private val COLLECTED = listOf("" to "Not set", "sender" to "Sending company", "receiver" to "Partner")

@Composable
fun PartnerClosingCard(jobId: String, canAct: Boolean, onChanged: () -> Unit) {
    val vm: PartnerClosingViewModel = hiltViewModel(key = "closing-$jobId")
    val st by vm.st.collectAsState()
    val busy by vm.busy.collectAsState()
    val msg by vm.msg.collectAsState()
    val appCtx = androidx.compose.ui.platform.LocalContext.current.applicationContext
    var editing by remember { mutableStateOf(false) }
    var askTakeBack by remember { mutableStateOf(false) }
    LaunchedEffect(jobId) { vm.load(jobId) }
    val s = st ?: return
    val d = (s["details"] as? Map<*, *>) ?: emptyMap<String, Any?>()
    val p = s["proposal"] as? Map<*, *>
    val split = s["split_pct"] as? Map<*, *>
    val side = s["side"]?.toString()
    val mustAct = s["you_must_act"] == true
    val waitingFor = s["waiting_for"]

    val takeBack = p?.get("take_back") == true
    val approved = d["status"] == "confirmed"
    val waitingText = if (waitingFor != null && takeBack) {
        if (mustAct) "Your partner wants to take this job back. Approve or reject it." else "Waiting for your partner to approve taking the job back."
    } else if (waitingFor != null) {
        if (mustAct) (if (p != null) "Your partner proposed a change. Approve or reject it." else "Your partner closed this job. Approve the closing or change it.")
        else (if (p != null) "Waiting for your partner to approve your change." else "Waiting for the sending company to approve the closing.")
    } else if (d["status"] == "confirmed") "Closing approved by both sides." else null

    var parts by remember(d) { mutableStateOf(fmtN(dnum(d["parts_amount"]))) }
    var fee by remember(d) { mutableStateOf(fmtN(dnum(d["cc_fee_amount"]))) }
    var collected by remember(d) { mutableStateOf(d["payment_collected_by"]?.toString() ?: "") }
    var sPct by remember(split) { mutableStateOf(fmtN(dnum(split?.get("sender")))) }
    var rPct by remember(split) { mutableStateOf(fmtN(dnum(split?.get("receiver")))) }

    Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HorizontalDivider()
        Text("Partner closing", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
        waitingText?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        msg?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = AppColors.Blue); LaunchedEffect(it) { kotlinx.coroutines.delay(3000); vm.clearMsg() } }
        @Composable fun line(l: String, v: String) = Row(Modifier.fillMaxWidth()) {
            Text(l, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall); Text(v, style = MaterialTheme.typography.bodySmall) }
        line("Split", "${fmtN(dnum(split?.get("sender")))}% / ${fmtN(dnum(split?.get("receiver")))}%")
        // David's 102 item 23: same as web, say who bought the parts (paid back to that side).
        dnum(d["parts_amount"])?.let { pa ->
            val ps = dnum(d["parts_sender"]); val pr = dnum(d["parts_receiver"])
            line(if (ps != null || pr != null) "Parts (sending co. " + formatMoney(ps ?: 0.0) + ", partner " + formatMoney(pr ?: 0.0) + ", paid back)" else "Parts", formatMoney(pa)) }
        dnum(d["cc_fee_amount"])?.takeIf { it > 0 }?.let { line("Card fee" + when { (dnum(d["fee_sender"]) ?: 0.0) > 0 -> " (sending co., paid back)"; (dnum(d["fee_receiver"]) ?: 0.0) > 0 -> " (partner, paid back)"; else -> "" }, formatMoney(it)) }
        dnum(d["sender_earns"])?.let { line("Sending company gets", formatMoney(it)) }
        dnum(d["receiver_earns"])?.let { line("Partner gets", formatMoney(it)) }
        if (p != null && !takeBack) {
            Surface(shape = RoundedCornerShape(8.dp), border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                Column(Modifier.fillMaxWidth().padding(8.dp)) {
                    Text("Proposed change (${if (s["proposed_by"]?.toString() == side) "yours" else "partner"})", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelSmall)
                    p.forEach { (k, v) -> Text("${k.toString().replace('_', ' ')}: $v", style = MaterialTheme.typography.labelSmall) }
                }
            }
        }
        if (canAct) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (mustAct) {
                AppButton(onClick = { vm.act(jobId, "approve", emptyMap(), if (takeBack) "Job given back" else if (p != null) "Change approved" else "Closing approved", if (takeBack) appCtx else null, onChanged) },
                    label = if (takeBack) "Approve take back" else if (p != null) "Approve change" else "Approve closing", enabled = !busy, labelColor = AppColors.Green)
                AppButton(onClick = { vm.act(jobId, "reject", emptyMap(), "Rejected", null, onChanged) }, label = "Reject", enabled = !busy, labelColor = AppColors.Red)
            }
            if (!editing && !takeBack) AppButton(onClick = { editing = true }, label = "Change numbers", enabled = !busy)
            if (side == "sender" && !takeBack) AppButton(onClick = { askTakeBack = true }, label = "Take back", enabled = !busy,
                modifier = Modifier.testTag("take-back"))
        }
        if (askTakeBack) AlertDialog(
            onDismissRequest = { askTakeBack = false },
            title = { Text("Take this job back from your partner?") },
            text = { Text((if (approved) "Both sides already approved the closing, so your partner has to agree. When they do, the partner split comes off both accounts and you can give the job to your own tech."
                else "The job comes back to you now and your partner is told. The partner split comes off both accounts.") +
                " Money your partner already collected shows as owed between you.") },
            confirmButton = { AppButton(onClick = { askTakeBack = false; vm.takeBack(jobId, appCtx, onChanged) },
                label = if (approved) "Ask partner" else "Take back", enabled = !busy, modifier = Modifier.testTag("take-back-confirm")) },
            dismissButton = { AppButton(onClick = { askTakeBack = false }, label = "Cancel") },
        )
        if (editing) {
            @Composable fun numField(v: String, label: String, mod: Modifier, on: (String) -> Unit) = OutlinedTextField(v, { on(it.filter { c -> c.isDigit() || c == '.' }) },
                label = { Text(label) }, singleLine = true, modifier = mod, shape = RoundedCornerShape(10.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                numField(parts, "Parts $", Modifier.weight(1f)) { parts = it }
                numField(fee, "Card fee $", Modifier.weight(1f)) { fee = it }
            }
            Text("The card fee comes off first and goes back to the side that collected the money.", style = MaterialTheme.typography.bodySmall)
            Text("Who collected the money", style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                COLLECTED.forEach { (v, l) -> AppButton(onClick = { collected = v }, label = (if (collected == v) "✓ " else "") + l, modifier = Modifier.weight(1f),
                    labelColor = if (collected == v) AppColors.Blue else Color(0xFF1D1C18)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                numField(sPct, "Sending company %", Modifier.weight(1f)) { sPct = it; it.toDoubleOrNull()?.let { n -> rPct = fmtN(100 - n) } }
                numField(rPct, "Partner %", Modifier.weight(1f)) { rPct = it; it.toDoubleOrNull()?.let { n -> sPct = fmtN(100 - n) } }
            }
            Text("The other company has to approve the change. The split change is for this job only.",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AppButton(onClick = { editing = false }, label = "Cancel", modifier = Modifier.weight(1f))
                AppButton(onClick = {
                    val out = mutableMapOf<String, Any?>()
                    parts.toDoubleOrNull()?.let { if (it != (dnum(d["parts_amount"]) ?: 0.0)) out["parts_amount"] = it }
                    fee.toDoubleOrNull()?.let { if (it != (dnum(d["cc_fee_amount"]) ?: 0.0)) out["cc_fee_amount"] = it }
                    if (collected.isNotEmpty() && collected != (d["payment_collected_by"]?.toString() ?: "")) out["payment_collected_by"] = collected
                    val sp = sPct.toDoubleOrNull(); val rp = rPct.toDoubleOrNull()
                    if (sp != null && rp != null && (sp != dnum(split?.get("sender")) || rp != dnum(split?.get("receiver")))) { out["sender_keeps_pct"] = sp; out["receiver_keeps_pct"] = rp }
                    if (out.isEmpty()) vm.say("Nothing changed") else
                        vm.act(jobId, "propose", out, "Change sent to your partner") { editing = false; onChanged() }
                }, label = "Send change", enabled = !busy, modifier = Modifier.weight(1f), labelColor = AppColors.Blue)
            }
        }
    }
}
