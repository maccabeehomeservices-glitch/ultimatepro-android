package com.ultimatepro.ui.settings

import com.ultimatepro.util.asInt

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.domain.model.JobyRule
import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.ui.common.AppColors
import com.ultimatepro.ui.common.AppSwitch
import com.ultimatepro.ui.common.QtyStepperRow
import com.ultimatepro.ui.common.ShineHairline
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

// ── QA#22: rule editor. Same triggers, timing, recipients and fields as web AutomationRules.jsx ──

// The events the server actually fires rules on (routes/jobs.js, estimates.js, invoices.js).
val AILOT_TRIGGERS = listOf(
    "job_assigned"      to "Job assigned to a tech",
    "job_en_route"      to "Tech on the way",
    "job_started"       to "Job started",
    "job_completed"     to "Job completed",
    "job_cancelled"     to "Job cancelled",
    "estimate_approved" to "Estimate approved",
    "invoice_sent"      to "Invoice sent",
    "invoice_paid"      to "Invoice paid",
)
// Older labels for rules created before the editor existed.
private val LEGACY_TRIGGER_LABELS = mapOf(
    "job_created" to "Job Created", "job_scheduled" to "Job Scheduled",
    "estimate_sent" to "Estimate Sent", "payment_received" to "Payment Received"
)
private fun triggerLabel(t: String) = AILOT_TRIGGERS.firstOrNull { it.first == t }?.second ?: LEGACY_TRIGGER_LABELS[t] ?: t

const val AILOT_PLACEHOLDERS = "{{customer_name}} {{customer_first_name}} {{job_number}} {{job_title}} {{job_address}} {{job_date}} {{job_time}} {{tech_name}} {{tech_phone}} {{company_name}} {{company_phone}} {{invoice_number}} {{payment_link}} {{review_link}} {{review_site}}"

private fun delayText(min: Int): String = when {
    min <= 0 -> "Immediately"
    min % 1440 == 0 -> "${min / 1440} day${if (min / 1440 == 1) "" else "s"} after"
    min % 60 == 0 -> "${min / 60} hour${if (min / 60 == 1) "" else "s"} after"
    else -> "$min min after"
}

// ── ViewModel ─────────────────────────────────────────────────────────────────

data class AilotState(
    val rules: List<JobyRule> = emptyList(),
    val loading: Boolean = true,
    val saving: Boolean = false,
    val error: String? = null,
    val msg: String? = null
)

@HiltViewModel
class AilotViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {

    private val _state = MutableStateFlow(AilotState())
    val state = _state.asStateFlow()

    init { load() }

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            when (val r = repo.getJobyRules()) {
                is Result.Success -> _state.update { it.copy(rules = parseRules(r.data), loading = false) }
                is Result.Error -> _state.update { it.copy(loading = false, error = r.message) }
            }
        }
    }

    fun clearMsg() { _state.update { it.copy(msg = null) } }

    fun toggleActive(rule: JobyRule) {
        val newActive = !rule.active
        _state.update { s -> s.copy(rules = s.rules.map { if (it.id == rule.id) it.copy(active = newActive) else it }) }
        viewModelScope.launch {
            when (repo.updateJobyRule(rule.id, mapOf("active" to newActive))) {
                is Result.Error -> _state.update { s -> s.copy(rules = s.rules.map { if (it.id == rule.id) it.copy(active = !newActive) else it }) }
                else -> load()   // reload from the server after every change
            }
        }
    }

    /** id == null -> create; else update. Reloads the list from the server afterwards. */
    fun save(id: String?, body: Map<String, Any?>, onDone: () -> Unit) {
        viewModelScope.launch {
            _state.update { it.copy(saving = true) }
            val r = if (id == null) repo.createJobyRule(body) else repo.updateJobyRule(id, body)
            when (r) {
                is Result.Success -> { _state.update { it.copy(saving = false, msg = if (id == null) "Rule created" else "Rule saved") }; load(); onDone() }
                is Result.Error -> _state.update { it.copy(saving = false, msg = r.message) }
            }
        }
    }

    fun delete(id: String, onDone: () -> Unit) {
        viewModelScope.launch {
            when (val r = repo.deleteJobyRule(id)) {
                is Result.Success -> { _state.update { it.copy(msg = "Rule deleted") }; load(); onDone() }
                is Result.Error -> _state.update { it.copy(msg = r.message) }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseRules(raw: List<Map<String, Any>>) = raw.map { m ->
        JobyRule(
            id              = m["id"] as? String ?: "",
            company_id      = m["company_id"] as? String ?: "",
            name            = m["name"] as? String ?: "",
            trigger_event   = m["trigger_event"] as? String ?: "",
            type            = m["type"] as? String ?: "",
            active          = m["active"] as? Boolean ?: true,
            delay_minutes   = m["delay_minutes"].asInt() ?: 0,
            notify_customer = m["notify_customer"] as? Boolean,
            notify_tech     = m["notify_tech"] as? Boolean,
            notify_owner    = m["notify_owner"] as? Boolean,
            dispatch_logic  = m["dispatch_logic"] as? String,
            sms_template    = m["sms_template"] as? String,
            email_subject   = m["email_subject"] as? String,
            email_template  = m["email_template"] as? String,
            created_at      = m["created_at"] as? String ?: ""
        )
    }
}

// ── Screen ────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AilotScreen(
    onBack: () -> Unit,
    vm: AilotViewModel = hiltViewModel()
) {
    val state by vm.state.collectAsState()
    var editing by remember { mutableStateOf<JobyRule?>(null) }
    var creating by remember { mutableStateOf(false) }
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(state.msg) { state.msg?.let { snack.showSnackbar(it); vm.clearMsg() } }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Column {
                            Text("⚡ Ailot", fontWeight = FontWeight.SemiBold)
                            Text("Smart Automation Rules", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Back") } },
                    actions = {
                        IconButton(onClick = { vm.load() }) { Icon(androidx.compose.ui.res.painterResource(com.ultimatepro.R.drawable.up_refresh), "Refresh") }
                    }
                )
                ShineHairline()
            }
        },
        floatingActionButton = { AppButton(onClick = { creating = true }, label = "New Rule", leadingIcon = Icons.Default.Add) }
    ) { padding ->
        when {
            state.loading -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            state.error != null -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(state.error!!, color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(8.dp))
                    AppButton(onClick = { vm.load() }, label = "Retry")
                }
            }
            else -> LazyColumn(
                contentPadding = PaddingValues(top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 96.dp, start = 16.dp, end = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // David's 84: Ailot is the home for automations; Auto dispatch sits above the alert rules.
                item { com.ultimatepro.ui.settings.AutoDispatchCard() }
                item { com.ultimatepro.ui.common.VoiceUsageCard() }
                if (state.rules.isEmpty()) item {
                    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("No automation rules", style = MaterialTheme.typography.titleMedium)
                        Text("Tap New Rule to create one", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                items(state.rules, key = { it.id }) { rule ->
                    RuleCard(rule = rule, onToggle = { vm.toggleActive(rule) }, onOpen = { editing = rule })
                }
            }
        }
    }

    if (creating || editing != null) {
        RuleEditorDialog(
            rule = editing,
            saving = state.saving,
            onSave = { body -> vm.save(editing?.id, body) { creating = false; editing = null } },
            onDelete = editing?.let { r -> { vm.delete(r.id) { editing = null } } },
            onDismiss = { creating = false; editing = null }
        )
    }
}

@Composable
private fun RuleCard(rule: JobyRule, onToggle: () -> Unit, onOpen: () -> Unit) {
    val who = listOfNotNull(
        "customer".takeIf { rule.notify_customer == true },
        "tech".takeIf { rule.notify_tech == true },
        "owner".takeIf { rule.notify_owner == true }
    ).joinToString(", ").ifBlank { "nobody" }
    Surface(modifier = Modifier.fillMaxWidth().clickable { onOpen() }, shape = MaterialTheme.shapes.medium, tonalElevation = 1.dp) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.FlashOn, null,
                tint = if (rule.active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(rule.name.ifBlank { triggerLabel(rule.trigger_event) }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(2.dp))
                Text("When: ${triggerLabel(rule.trigger_event)} · ${delayText(rule.delay_minutes)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Sends to: $who", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            AppSwitch(checked = rule.active, onCheckedChange = { onToggle() })
        }
    }
}

// AlertDialog per the house rule (never ModalBottomSheet for text input).
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RuleEditorDialog(
    rule: JobyRule?,
    saving: Boolean,
    onSave: (Map<String, Any?>) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(rule?.name ?: "") }
    var trigger by remember { mutableStateOf(rule?.trigger_event?.takeIf { it.isNotBlank() } ?: AILOT_TRIGGERS.first().first) }
    var triggerOpen by remember { mutableStateOf(false) }
    val startMin = (rule?.delay_minutes ?: 0).coerceAtLeast(0)
    var delayed by remember { mutableStateOf(startMin > 0) }
    var unit by remember { mutableStateOf(when { startMin > 0 && startMin % 1440 == 0 -> "days"; startMin > 0 && startMin % 60 == 0 -> "hours"; else -> "minutes" }) }
    var amount by remember { mutableStateOf(when (unit) { "days" -> startMin / 1440; "hours" -> startMin / 60; else -> startMin }.coerceAtLeast(1)) }
    var toCustomer by remember { mutableStateOf(rule?.notify_customer ?: true) }
    var toTech by remember { mutableStateOf(rule?.notify_tech ?: false) }
    var toOwner by remember { mutableStateOf(rule?.notify_owner ?: false) }
    var sms by remember { mutableStateOf(rule?.sms_template ?: "") }
    var emailSubject by remember { mutableStateOf(rule?.email_subject ?: "") }
    var emailBody by remember { mutableStateOf(rule?.email_template ?: "") }
    var active by remember { mutableStateOf(rule?.active ?: true) }
    var confirmDelete by remember { mutableStateOf(false) }
    val canSave = name.isNotBlank() && (sms.isNotBlank() || emailBody.isNotBlank()) && (toCustomer || toTech || toOwner) && !saving

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(if (rule == null) "New Rule" else "Edit Rule") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Rule name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                ExposedDropdownMenuBox(expanded = triggerOpen, onExpandedChange = { triggerOpen = it }) {
                    OutlinedTextField(triggerLabel(trigger), {}, readOnly = true, label = { Text("When") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(triggerOpen) },
                        modifier = Modifier.menuAnchor().fillMaxWidth())
                    ExposedDropdownMenu(expanded = triggerOpen, onDismissRequest = { triggerOpen = false }) {
                        AILOT_TRIGGERS.forEach { (k, v) -> DropdownMenuItem(text = { Text(v) }, onClick = { trigger = k; triggerOpen = false }) }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Send after a delay")
                    AppSwitch(checked = delayed, onCheckedChange = { delayed = it })
                }
                if (delayed) {
                    QtyStepperRow(qty = amount, onDecrement = { if (amount > 1) amount-- }, onIncrement = { amount++ }, minQty = 1)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("minutes", "hours", "days").forEach { u -> FilterChip(selected = unit == u, onClick = { unit = u }, label = { Text(u) }) }
                    }
                } else {
                    Text("Sends right away when this happens.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("Send to", fontWeight = FontWeight.SemiBold)
                listOf(Triple("Customer", toCustomer) { v: Boolean -> toCustomer = v },
                       Triple("Assigned tech", toTech) { v: Boolean -> toTech = v },
                       Triple("Owner", toOwner) { v: Boolean -> toOwner = v }).forEach { (label, checked, set) ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(label); AppSwitch(checked = checked, onCheckedChange = set)
                    }
                }
                OutlinedTextField(sms, { sms = it }, label = { Text("Text message") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(emailSubject, { emailSubject = it }, label = { Text("Email subject (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(emailBody, { emailBody = it }, label = { Text("Email message (optional)") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                Text("You can use: $AILOT_PLACEHOLDERS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("{{review_link}} is a button in emails and a plain link in texts. It comes from Settings, Review Platforms. With no link there, that line is left out.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Active"); AppSwitch(checked = active, onCheckedChange = { active = it })
                }
                if (onDelete != null) {
                    AppButton(onClick = { confirmDelete = true }, label = "Delete rule", labelColor = AppColors.Red, leadingIcon = Icons.Default.Delete, fillMaxWidth = true)
                }
            }
        },
        confirmButton = {
            AppButton(enabled = canSave, onClick = {
                val minutes = if (!delayed) 0 else amount * when (unit) { "days" -> 1440; "hours" -> 60; else -> 1 }
                onSave(buildMap {
                    put("name", name.trim()); put("trigger_event", trigger); put("delay_minutes", minutes)
                    put("notify_customer", toCustomer); put("notify_tech", toTech); put("notify_owner", toOwner)
                    put("sms_template", sms.ifBlank { null }); put("email_subject", emailSubject.ifBlank { null })
                    put("email_template", emailBody.ifBlank { null }); put("active", active)
                    if (rule == null) put("type", "alert")   // joby_rules_type_check: auto_dispatch | alert | reminder | cancel_flow
                })
            }, label = if (saving) "Saving…" else "Save")
        },
        dismissButton = { AppButton(onClick = onDismiss, label = "Cancel") }
    )

    if (confirmDelete && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this rule?") },
            text = { Text("This cannot be undone.") },
            confirmButton = { AppButton(onClick = { confirmDelete = false; onDelete() }, label = "Delete", labelColor = AppColors.Red) },
            dismissButton = { AppButton(onClick = { confirmDelete = false }, label = "Cancel") }
        )
    }
}
