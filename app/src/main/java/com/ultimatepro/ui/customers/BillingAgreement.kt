@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.ultimatepro.ui.customers

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
import com.ultimatepro.ui.common.CRMCard
import com.ultimatepro.ui.common.LoadingView
import com.ultimatepro.ui.common.ShineHairline
import com.ultimatepro.ui.common.formatMoney
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject

// David's 110 (2026-12-15): business billing agreements. The text starts from the company's own
// default (Settings, Billing Agreement) and stays editable per agreement until it is sent.
// Same as web (components/BillingAgreementCard.jsx, pages/settings/BillingAgreementTemplate.jsx).

private val TERMS = listOf(0, 15, 30, 45, 60, 90)
private fun termsLabel(d: Int) = if (d == 0) "Due on receipt" else "Net $d"
private fun num(v: Any?): Double = (v as? Number)?.toDouble() ?: v?.toString()?.toDoubleOrNull() ?: 0.0
private fun str(v: Any?): String = v?.toString()?.takeIf { it != "null" } ?: ""
@Suppress("UNCHECKED_CAST") private fun strList(v: Any?): List<String> = (v as? List<Any?>)?.map { it.toString() } ?: emptyList()
private fun day(ts: Any?): String = try {
    OffsetDateTime.parse(str(ts)).atZoneSameInstant(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MMM d, yyyy"))
} catch (e: Exception) { str(ts).take(10) }

@HiltViewModel
class BillingAgreementViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _data = MutableStateFlow<Map<String, Any?>?>(null)
    val data = _data.asStateFlow()
    private val _meta = MutableStateFlow<Map<String, Any?>?>(null)
    val meta = _meta.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _msg = MutableStateFlow<String?>(null)
    val msg = _msg.asStateFlow()
    private var customerId: String? = null
    private val _canEdit = MutableStateFlow(false)
    val canEdit = _canEdit.asStateFlow()
    init { viewModelScope.launch {
        val perms = repo.getMyPermissions().ifEmpty { repo.getStoredPermissions() }
        _canEdit.value = com.ultimatepro.domain.model.canUi(repo.getCurrentUser()?.role, perms, "customers", "full")
    } }

    fun load(cid: String) = viewModelScope.launch {
        customerId = cid
        (repo.getCustomerAgreements(cid) as? Result.Success)?.let { _data.value = it.data }
        if (_meta.value == null) (repo.getAgreementMeta() as? Result.Success)?.let { _meta.value = it.data }
    }
    fun loadMeta() = viewModelScope.launch { (repo.getAgreementMeta() as? Result.Success)?.let { _meta.value = it.data } }
    private fun reload() { customerId?.let { load(it) } }

    private fun run(okMsg: String?, block: suspend () -> Result<Map<String, Any?>>, then: (Map<String, Any?>) -> Unit = {}) = viewModelScope.launch {
        _busy.value = true
        when (val r = block()) {
            is Result.Success -> { if (okMsg != null) _msg.value = okMsg; then(r.data); reload() }
            is Result.Error -> _msg.value = r.message
        }
        _busy.value = false
    }

    fun create(cid: String, then: (Map<String, Any?>) -> Unit) =
        run(null, { repo.createAgreement(mapOf("customer_id" to cid, "terms_days" to 30, "payment_methods" to listOf("card", "check"))) }, then)
    fun save(id: String, body: Map<String, Any?>, okMsg: String?, then: (Map<String, Any?>) -> Unit = {}) = run(okMsg, { repo.updateAgreement(id, body) }, then)
    fun delete(id: String) = run("Draft deleted", { repo.deleteAgreement(id) })
    fun send(id: String, email: String?, then: (Map<String, Any?>) -> Unit) =
        run(null, { repo.sendAgreement(id, if (email == null) mapOf("send_email" to false) else mapOf("email" to email)) }, then)
    fun void(id: String) = run("Agreement voided", { repo.voidAgreement(id) })
    fun saveTemplate(text: String) = viewModelScope.launch {
        _busy.value = true
        when (val r = repo.putAgreementTemplate(text)) {
            is Result.Success -> { _meta.value = (_meta.value ?: emptyMap()) + ("template" to r.data["template"]); _msg.value = if (text.isBlank()) "Back to the plain default" else "Agreement text saved" }
            is Result.Error -> _msg.value = r.message
        }
        _busy.value = false
    }
    fun say(m: String) { _msg.value = m }
    fun clearMsg() { _msg.value = null }
}

private data class DraftEdit(val id: String, val body: String, val terms: String, val customDays: String, val methods: List<String>, val lateFee: String)

@Composable
fun BillingAgreementCard(customerId: String, customerEmail: String?, vm: BillingAgreementViewModel = hiltViewModel()) {
    val ctx = LocalContext.current
    val data by vm.data.collectAsState()
    val meta by vm.meta.collectAsState()
    val busy by vm.busy.collectAsState()
    val msg by vm.msg.collectAsState()
    val canEdit by vm.canEdit.collectAsState()
    LaunchedEffect(customerId) { vm.load(customerId) }
    LaunchedEffect(msg) { msg?.let { Toast.makeText(ctx, it, Toast.LENGTH_SHORT).show(); vm.clearMsg() } }

    var edit by remember { mutableStateOf<DraftEdit?>(null) }
    var sendFor by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var view by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var confirmVoid by remember { mutableStateOf<Map<String, Any?>?>(null) }

    fun copy(url: String, label: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Agreement Link", url)); vm.say(label)
    }
    fun openEdit(ag: Map<String, Any?>) {
        val d = num(ag["terms_days"]).toInt()
        val custom = d !in TERMS
        edit = DraftEdit(str(ag["id"]), str(ag["body"]), if (custom) "custom" else d.toString(), if (custom) d.toString() else "",
            strList(ag["payment_methods"]), str(ag["late_fee"]))
    }

    val d = data ?: return
    @Suppress("UNCHECKED_CAST")
    val list = ((d["agreements"] as? List<Map<String, Any?>>) ?: emptyList()).filter { it["voided_at"] == null }
    val draft = list.firstOrNull { it["status"] == "draft" }
    val sent = list.firstOrNull { it["status"] == "sent" }
    @Suppress("UNCHECKED_CAST") val active = d["active"] as? Map<String, Any?>
    @Suppress("UNCHECKED_CAST") val bal = (d["balance"] as? Map<String, Any?>) ?: emptyMap()

    CRMCard {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("Billing Agreement", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (canEdit && draft == null && sent == null) AppButton(onClick = { vm.create(customerId) { openEdit(it) } }, label = if (active != null) "New Agreement" else "Set Up", enabled = !busy)
        }
        Spacer(Modifier.height(6.dp))
        if (active != null) {
            Text("Signed by ${str(active["signer_name"])} on ${day(active["signed_at"])}", color = AppColors.Green, fontWeight = FontWeight.SemiBold)
            val labels = strList(active["payment_method_labels"])
            Text(str(active["terms_label"]) + if (labels.isNotEmpty()) " · " + labels.joinToString(", ") else "",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            AppButton(onClick = { view = active }, label = "View")
        } else if (draft == null && sent == null) {
            Text("No agreement. Set one up to bill this customer on terms (for example Net 30).",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        sent?.let { s ->
            Spacer(Modifier.height(8.dp))
            Text("Waiting for signature" + (str(s["sent_to"]).takeIf { it.isNotBlank() }?.let { " · sent to $it" } ?: ""), color = AppColors.Orange, fontWeight = FontWeight.SemiBold)
            Text(str(s["terms_label"]), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton(onClick = { view = s }, label = "View")
                if (canEdit) AppButton(onClick = { sendFor = s }, label = "Resend")
                str(s["sign_url"]).takeIf { it.isNotBlank() }?.let { u -> AppButton(onClick = { copy(u, "Link copied") }, label = "Copy Link") }
            }
        }
        draft?.takeIf { canEdit }?.let { dr ->
            Spacer(Modifier.height(8.dp))
            Text("Draft · ${str(dr["terms_label"])}", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton(onClick = { openEdit(dr) }, label = "Edit", modifier = Modifier.weight(1f))
                AppButton(onClick = { sendFor = dr }, label = "Send", labelColor = AppColors.Blue, modifier = Modifier.weight(1f))
            }
        }
        if (num(bal["open_balance"]) > 0) {
            Spacer(Modifier.height(10.dp)); HorizontalDivider(); Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column { Text("Balance", style = MaterialTheme.typography.labelSmall); Text(formatMoney(num(bal["open_balance"])), fontWeight = FontWeight.SemiBold) }
                Column {
                    Text("Past due", style = MaterialTheme.typography.labelSmall)
                    Text(formatMoney(num(bal["late_balance"])), fontWeight = FontWeight.SemiBold, color = if (num(bal["late_balance"]) > 0) AppColors.Red else Color.Unspecified)
                }
            }
        }
    }

    // ── Edit draft ──
    edit?.let { e ->
        @Suppress("UNCHECKED_CAST")
        val methods = (meta?.get("payment_methods") as? List<Map<String, Any?>>) ?: emptyList()
        var termsOpen by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { edit = null },
            title = { Text("Billing Agreement") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ExposedDropdownMenuBox(expanded = termsOpen, onExpandedChange = { termsOpen = it }) {
                        OutlinedTextField(
                            value = if (e.terms == "custom") "Custom days" else termsLabel(e.terms.toInt()), onValueChange = {}, readOnly = true,
                            label = { Text("Payment terms") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(termsOpen) },
                            modifier = Modifier.menuAnchor().fillMaxWidth())
                        ExposedDropdownMenu(expanded = termsOpen, onDismissRequest = { termsOpen = false }) {
                            TERMS.forEach { t -> DropdownMenuItem(text = { Text(termsLabel(t)) }, onClick = { edit = e.copy(terms = t.toString()); termsOpen = false }) }
                            DropdownMenuItem(text = { Text("Custom days") }, onClick = { edit = e.copy(terms = "custom"); termsOpen = false })
                        }
                    }
                    if (e.terms == "custom") {
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(e.customDays, { edit = e.copy(customDays = it.filter(Char::isDigit).take(3)) }, label = { Text("Days") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Payment methods", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        methods.forEach { m ->
                            val k = str(m["key"]); val on = k in e.methods
                            FilterChip(selected = on, onClick = { edit = e.copy(methods = if (on) e.methods - k else e.methods + k) }, label = { Text(str(m["label"])) })
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(e.lateFee, { edit = e.copy(lateFee = it.take(120)) }, label = { Text("Late fee (optional)") },
                        placeholder = { Text("e.g. 1.5% per month") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(e.body, { edit = e.copy(body = it) }, label = { Text("Agreement text (change anything)") },
                        minLines = 8, maxLines = 16, modifier = Modifier.fillMaxWidth())
                    Text("These fill in when sent: " + strList(meta?.get("placeholders")).joinToString(" "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(10.dp))
                    AppButton(onClick = { vm.delete(e.id); edit = null }, label = "Delete Draft", labelColor = AppColors.Red, enabled = !busy, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    fun body(): Map<String, Any?>? {
                        val days = (if (e.terms == "custom") e.customDays else e.terms).toIntOrNull()
                        if (days == null || days !in 0..365) { vm.say("Terms must be 0 to 365 days"); return null }
                        if (e.body.isBlank()) { vm.say("The agreement needs some text"); return null }
                        return mapOf("body" to e.body, "terms_days" to days, "payment_methods" to e.methods, "late_fee" to e.lateFee)
                    }
                    AppButton(onClick = { body()?.let { vm.save(e.id, it, "Agreement saved"); edit = null } }, label = "Save", enabled = !busy)
                    AppButton(onClick = { body()?.let { b -> vm.save(e.id, b, null) { sendFor = it }; edit = null } }, label = "Save & Send", labelColor = AppColors.Blue, enabled = !busy)
                }
            },
            dismissButton = { TextButton(onClick = { edit = null }) { Text("Cancel") } }
        )
    }

    // ── Send ──
    sendFor?.let { s ->
        var email by remember(s) { mutableStateOf(str(s["sent_to"]).ifBlank { customerEmail ?: "" }) }
        AlertDialog(
            onDismissRequest = { sendFor = null },
            title = { Text("Send for Signature") },
            text = {
                Column {
                    Text("Once sent, the text can't be changed. To change it later, void it and make a new one.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(email, { email = it.trim() }, label = { Text("Email") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppButton(onClick = {
                        vm.send(str(s["id"]), null) { r -> str(r["sign_url"]).takeIf { it.isNotBlank() }?.let { copy(it, "Signing link copied") } }; sendFor = null
                    }, label = "Copy Link", enabled = !busy)
                    AppButton(onClick = {
                        if (email.isBlank()) vm.say("Enter an email address")
                        else { vm.send(str(s["id"]), email) { r -> vm.say("Sent to ${str(r["emailed_to"]).ifBlank { email }}") }; sendFor = null }
                    }, label = "Send Email", labelColor = AppColors.Blue, enabled = !busy)
                }
            },
            dismissButton = { TextButton(onClick = { sendFor = null }) { Text("Cancel") } }
        )
    }

    // ── View sent / signed ──
    view?.let { v ->
        AlertDialog(
            onDismissRequest = { view = null },
            title = { Text("Billing Agreement") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    val labels = strList(v["payment_method_labels"])
                    Text(str(v["terms_label"]) + (if (labels.isNotEmpty()) " · " + labels.joinToString(", ") else "") +
                        (str(v["late_fee"]).takeIf { it.isNotBlank() }?.let { " · Late fee: $it" } ?: ""),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    // David's 112: both tax IDs, frozen when the agreement was sent
                    val taxLine = listOfNotNull(str(v["customer_tax_id"]).takeIf { it.isNotBlank() }?.let { "Customer tax ID: $it" },
                        str(v["company_tax_id"]).takeIf { it.isNotBlank() }?.let { "Our tax ID: $it" }).joinToString(" · ")
                    if (taxLine.isNotBlank()) Text(taxLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (v["status"] == "signed") Text("Signed by ${str(v["signer_name"])} on ${day(v["signed_at"])}", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Text(str(v["preview"]).ifBlank { str(v["body"]) }, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (canEdit) AppButton(onClick = { confirmVoid = v; view = null }, label = "Void", labelColor = AppColors.Red, enabled = !busy)
                    str(v["sign_url"]).takeIf { it.isNotBlank() }?.let { u ->
                        AppButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) }, label = "Open Page")
                    }
                }
            },
            dismissButton = { TextButton(onClick = { view = null }) { Text("Close") } }
        )
    }
    confirmVoid?.let { v ->
        AlertDialog(
            onDismissRequest = { confirmVoid = null },
            title = { Text("Void this agreement?") },
            text = { Text("Its terms and reminders stop.") },
            confirmButton = { AppButton(onClick = { vm.void(str(v["id"])); confirmVoid = null }, label = "Void", labelColor = AppColors.Red) },
            dismissButton = { TextButton(onClick = { confirmVoid = null }) { Text("Cancel") } }
        )
    }
}

/** Settings > Billing Agreement: the company's own default agreement text. */
@Composable
fun BillingAgreementTemplateScreen(onBack: () -> Unit, vm: BillingAgreementViewModel = hiltViewModel()) {
    val ctx = LocalContext.current
    val meta by vm.meta.collectAsState()
    val busy by vm.busy.collectAsState()
    val msg by vm.msg.collectAsState()
    var text by remember { mutableStateOf<String?>(null) }
    var confirmReset by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.loadMeta() }
    LaunchedEffect(meta) { meta?.let { text = str(it["template"]) } }
    LaunchedEffect(msg) { msg?.let { Toast.makeText(ctx, it, Toast.LENGTH_SHORT).show(); vm.clearMsg() } }

    Scaffold(topBar = {
        Column {
            TopAppBar(
                title = { Text("Billing Agreement", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
                actions = { AppButton(onClick = { text?.let { vm.saveTemplate(it) } }, label = "Save", enabled = !busy && text != null, modifier = Modifier.padding(end = 8.dp)) }
            )
            ShineHairline()
        }
    }) { padding ->
        val t = text
        if (t == null) { LoadingView(Modifier.padding(padding).fillMaxSize()); return@Scaffold }
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
            CRMCard {
                Text("The text every new billing agreement starts with. Change any of it or paste your own agreement. Each customer's agreement can still be edited before you send it.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(t, { text = it }, minLines = 14, modifier = Modifier.fillMaxWidth())
                Text("These fill in automatically: " + strList(meta?.get("placeholders")).joinToString(" "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                AppButton(onClick = { confirmReset = true }, label = "Reset to Default", enabled = !busy)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (confirmReset) AlertDialog(
        onDismissRequest = { confirmReset = false },
        title = { Text("Reset the text?") },
        text = { Text("Your text is replaced with the plain default.") },
        confirmButton = { AppButton(onClick = { vm.saveTemplate(""); confirmReset = false }, label = "Reset", labelColor = AppColors.Red) },
        dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } }
    )
}

/** New job: a business account with a past-due balance gets a warning. It never blocks the job. */
@Composable
fun LateBalanceWarning(customerId: String?, vm: BillingAgreementViewModel = hiltViewModel()) {
    val data by vm.data.collectAsState()
    LaunchedEffect(customerId) { if (customerId != null) vm.load(customerId) }
    if (customerId == null) return
    val d = data ?: return
    @Suppress("UNCHECKED_CAST") val bal = (d["balance"] as? Map<String, Any?>) ?: return
    if (d["active"] == null || num(bal["late_balance"]) <= 0) return
    val n = num(bal["late_invoices"]).toInt().coerceAtLeast(1)
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF7E6)), shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()) {
        Text("Past due: ${formatMoney(num(bal["late_balance"]))} on $n invoice${if (n == 1) "" else "s"}. You can still book this job.",
            color = Color(0xFF92400E), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
    }
}
