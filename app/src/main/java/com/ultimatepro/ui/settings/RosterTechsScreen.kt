package com.ultimatepro.ui.settings

import com.ultimatepro.ui.common.AppButton
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.domain.model.RosterTech
import com.ultimatepro.ui.common.AppColors
import com.ultimatepro.ui.common.QtyStepperRow
import com.ultimatepro.ui.common.ShineHairline
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

// ── ViewModel ──────────────────────────────────────────────────────────────
// Permissions build (David, 2026-12-13): a roster technician has no login. His dialog sets how jobs
// reach him (text, email, both), Accept/Reject first or auto-accept, his job link extras and map
// color. Same as web (web/src/pages/settings/RosterTechs.jsx).
data class RosterTechForm(
    val name: String, val phone: String, val email: String, val commissionPct: Double, val ccFeePct: Double,
    val notifyMethod: String, val offerMode: String, val linkPerms: Map<String, Boolean>, val mapColor: String,
    val splitTax: String = "company",
    val fixedAddCommission: Boolean = true,
    val feeOverrides: Map<String, Double> = emptyMap(),
)

data class RosterTechsState(
    val canEdit: Boolean = false,
    val techs:   List<RosterTech> = emptyList(),
    val loading: Boolean           = true,
    val error:   String?           = null,
    val saving:  Boolean           = false,
    val methods: List<Map<String, Any?>> = emptyList(),
    val techReminderMinutes: Int? = null   // company-wide reminder time; null = not loaded
)

@HiltViewModel
class RosterTechsViewModel @Inject constructor(
    private val repo: CrmRepository
) : ViewModel() {
    private val _s = MutableStateFlow(RosterTechsState())
    val state = _s.asStateFlow()

    init { load() }

    fun load() {
        viewModelScope.launch {
            _s.update { it.copy(loading = true, error = null) }
            val canEdit = com.ultimatepro.domain.model.canDo(repo.getMyPermissions().ifEmpty { repo.getStoredPermissions() }, "invite_team")
            when (val r = repo.getRosterTechs()) {
                is Result.Success -> _s.update { it.copy(techs = r.data, loading = false, canEdit = canEdit) }
                is Result.Error   -> _s.update { it.copy(error = r.message, loading = false) }
            }
        }
    }

    // David 2026-12-16: card fee per person needs the company's payment methods.
    init { viewModelScope.launch { _s.update { it.copy(methods = repo.getPaymentMethods().filter { m -> m["enabled"] != false }) } } }

    // Read-only line in the editor: the company-wide reminder time, sent by this tech's Send jobs by choice.
    init { viewModelScope.launch { (repo.getTechReminderMinutes() as? Result.Success)?.data?.let { m -> _s.update { it.copy(techReminderMinutes = m) } } } }

    fun save(id: String?, f: RosterTechForm, onDone: () -> Unit) {
        viewModelScope.launch {
            _s.update { it.copy(saving = true) }
            val data = buildMap<String, Any?> {
                put("name",           f.name)
                put("phone",          f.phone.ifBlank { null })
                put("email",          f.email.ifBlank { null })
                put("commission_pct", f.commissionPct)
                put("cc_fee_pct",     f.ccFeePct)
                put("notify_method",  f.notifyMethod)
                put("offer_mode",     f.offerMode)
                put("link_perms",     f.linkPerms)
                put("map_color",      f.mapColor)
                put("split_tax",      f.splitTax)
                put("fixed_add_commission", f.fixedAddCommission)
                put("fee_overrides", f.feeOverrides)   // whole map; the server replaces it
            }
            val r = if (id == null) repo.createRosterTech(data)
                    else           repo.updateRosterTech(id, data)
            _s.update { it.copy(saving = false) }
            if (r is Result.Success) { load(); onDone() }
            else if (r is Result.Error) _s.update { it.copy(error = r.message) }
        }
    }

    fun delete(id: String, onDone: () -> Unit) {
        viewModelScope.launch {
            val r = repo.deleteRosterTech(id)
            if (r is Result.Success) { load(); onDone() }
            else if (r is Result.Error) _s.update { it.copy(error = r.message) }
        }
    }

    fun clearError() = _s.update { it.copy(error = null) }
}

// ── Screen ─────────────────────────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RosterTechsScreen(
    onBack: () -> Unit,
    startAdd: Boolean = false,   // Team screen → Add → Roster technician
    vm: RosterTechsViewModel = hiltViewModel()
) {
    val state by vm.state.collectAsState()
    var showForm      by remember { mutableStateOf(false) }
    var editingTech   by remember { mutableStateOf<RosterTech?>(null) }
    var confirmDelete by remember { mutableStateOf<RosterTech?>(null) }
    var startedAdd    by remember { mutableStateOf(false) }
    LaunchedEffect(state.loading, state.canEdit) {
        if (startAdd && !startedAdd && !state.loading && state.canEdit) { startedAdd = true; editingTech = null; showForm = true }
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("Technicians", fontWeight = FontWeight.Bold) },
                    navigationIcon = {
                        IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) }
                    }
                )
                ShineHairline()
            }
        },
        floatingActionButton = {
            if (state.canEdit) FloatingActionButton(
                onClick = { editingTech = null; showForm = true },
                containerColor = AppColors.Blue
            ) {
                Icon(Icons.Default.Add, null, tint = androidx.compose.ui.graphics.Color.White)
            }
        }
    ) { padding ->
        when {
            state.loading -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            state.techs.isEmpty() -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Engineering, null, modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Text("No technicians yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    Text("Tap + to add a field technician", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            else -> LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(state.techs, key = { it.id }) { tech ->
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(tech.name, fontWeight = FontWeight.SemiBold)
                                if (!tech.phone.isNullOrBlank()) {
                                    Text(tech.phone, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (!tech.email.isNullOrBlank()) {
                                    Text(tech.email, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text("Jobs by " + mapOf("sms" to "text", "email" to "email", "both" to "text and email")[tech.notify_method].orEmpty() +
                                    " · " + (if (tech.offer_mode == "auto_accept") "Auto-accept jobs" else "Jobs need Accept/Reject first"),
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (tech.commission_pct > 0 || tech.cc_fee_pct > 0) {
                                    Text(
                                        buildString {
                                            if (tech.commission_pct > 0) append("${pctStr(tech.commission_pct)}% commission")
                                            if (tech.commission_pct > 0 && tech.cc_fee_pct > 0) append(" · ")
                                            if (tech.cc_fee_pct > 0) append("${pctStr(tech.cc_fee_pct)}% CC fee")
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = AppColors.Blue
                                    )
                                }
                            }
                            if (state.canEdit) Row {
                                IconButton(onClick = { editingTech = tech; showForm = true }) {
                                    Icon(Icons.Default.Edit, "Edit ${tech.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { confirmDelete = tech }) {
                                    Icon(Icons.Default.Delete, null, tint = AppColors.Red)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    state.error?.let { err ->
        AlertDialog(
            onDismissRequest = { vm.clearError() },
            title = { Text("Error") },
            text  = { Text(err) },
            confirmButton = { AppButton(onClick = { vm.clearError() }, label = "OK") }
        )
    }

    if (showForm) {
        TechFormDialog(
            tech    = editingTech,
            methods = state.methods,
            reminderMinutes = state.techReminderMinutes,
            saving  = state.saving,
            onSave  = { f -> vm.save(editingTech?.id, f) { showForm = false } },
            onDismiss = { showForm = false }
        )
    }

    confirmDelete?.let { tech ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title   = { Text("Delete Technician?") },
            text    = { Text("${tech.name} will be removed and unassigned from any open jobs.") },
            confirmButton   = {
                AppButton(onClick = { vm.delete(tech.id) { confirmDelete = null } }, label = "Delete", labelColor = AppColors.Red)
            },
            dismissButton   = { AppButton(onClick = { confirmDelete = null }, label = "Cancel") }
        )
    }
}

// ── Form Dialog ────────────────────────────────────────────────────────────
@Composable
private fun TechFormDialog(
    tech:      RosterTech?,
    methods:   List<Map<String, Any?>>,
    reminderMinutes: Int?,
    saving:    Boolean,
    onSave:    (RosterTechForm) -> Unit,
    onDismiss: () -> Unit
) {
    var name          by remember(tech) { mutableStateOf(tech?.name ?: "") }
    var phone         by remember(tech) { mutableStateOf(tech?.phone ?: "") }
    var email         by remember(tech) { mutableStateOf(tech?.email ?: "") }
    // QA#47: decimals allowed (columns are NUMERIC(5,2); web accepts 37.5). The old whole-number
    // steppers loaded 37.5 as 37 and saved it back as 37.
    var commissionPct by remember(tech) { mutableStateOf(tech?.commission_pct?.let { pctStr(it) } ?: "0") }
    var ccFeePct      by remember(tech) { mutableStateOf(tech?.cc_fee_pct?.let { pctStr(it) } ?: "0") }
    var nameError     by remember { mutableStateOf(false) }
    var notifyMethod  by remember(tech) { mutableStateOf(tech?.notify_method ?: "sms") }
    var offerMode     by remember(tech) { mutableStateOf(tech?.offer_mode ?: "accept_first") }
    var linkPerms     by remember(tech) { mutableStateOf(LINK_EXTRAS.associate { (k, _) -> k to (tech?.link_perms?.get(k) == true) }) }
    // David 2026-12-19: who the customer pays (link_perms.change_tax = false = through the company). Default: his own. Same as web.
    var chargesCompany by remember(tech) { mutableStateOf(tech?.link_perms?.get("change_tax") == false) }
    var mapColor      by remember(tech) { mutableStateOf(tech?.map_color ?: "#2E7D32") }
    var splitTax      by remember(tech) { mutableStateOf(tech?.split_tax ?: "company") }
    var fixedAddComm  by remember(tech) { mutableStateOf(tech?.fixed_add_commission != false) }
    var formError     by remember { mutableStateOf("") }
    var feeOverrides  by remember(tech) { mutableStateOf(tech?.fee_overrides.orEmpty().mapNotNull { (k, v) ->
        ((v as? Number)?.toDouble() ?: v?.toString()?.toDoubleOrNull())?.let { k to pctStr(it) } }.toMap()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (tech == null) "Add Technician" else "Edit Technician") },
        text = {
            @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
            Column(Modifier.semantics { testTagsAsResourceId = true }.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value          = name,
                    onValueChange  = { name = it; nameError = false },
                    label          = { Text("Name *") },
                    isError        = nameError,
                    supportingText = if (nameError) {{ Text("Name is required") }} else null,
                    modifier       = Modifier.fillMaxWidth(),
                    shape          = RoundedCornerShape(10.dp),
                    singleLine     = true
                )
                OutlinedTextField(
                    value         = phone,
                    onValueChange = { phone = it },
                    label         = { Text("Phone") },
                    modifier      = Modifier.fillMaxWidth(),
                    shape         = RoundedCornerShape(10.dp),
                    singleLine    = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone)
                )
                OutlinedTextField(
                    value         = email,
                    onValueChange = { email = it },
                    label         = { Text("Email") },
                    modifier      = Modifier.fillMaxWidth(),
                    shape         = RoundedCornerShape(10.dp),
                    singleLine    = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
                )
                OutlinedTextField(
                    value         = commissionPct,
                    onValueChange = { v -> commissionPct = pctInput(v) },
                    label         = { Text("Commission %") },
                    suffix        = { Text("%") },
                    modifier      = Modifier.fillMaxWidth(),
                    shape         = RoundedCornerShape(10.dp),
                    singleLine    = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                OutlinedTextField(
                    value         = ccFeePct,
                    onValueChange = { v -> ccFeePct = pctInput(v) },
                    label         = { Text("CC Fee %") },
                    suffix        = { Text("%") },
                    modifier      = Modifier.fillMaxWidth(),
                    shape         = RoundedCornerShape(10.dp),
                    singleLine    = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                // David 2026-12-16: card fee per person. Blank = the company fee (shown as the hint).
                if (methods.isNotEmpty()) {
                    Text("Card fee for this tech (blank uses the company fee, or the CC Fee % on cards when the company fee is 0)", style = MaterialTheme.typography.labelMedium)
                    methods.filter { it["fee_allowed"] != false }.forEach { m ->
                        val key = m["key"]?.toString() ?: return@forEach
                        val f = (m["fee_pct"] as? Number)?.toDouble() ?: m["fee_pct"]?.toString()?.toDoubleOrNull() ?: 0.0
                        OutlinedTextField(
                            value         = feeOverrides[key] ?: "",
                            onValueChange = { v -> feeOverrides = feeOverrides + (key to pctInput(v)) },
                            // Blank charges the company fee, or on card methods with no company fee this
                            // tech's old CC Fee % (same order as the server's feesFor).
                            label         = { Text(if (f == 0.0 && (ccFeePct.toDoubleOrNull() ?: 0.0) > 0 && key in CARD_METHOD_KEYS)
                                "${m["label"] ?: key} % (CC Fee ${pctStr(ccFeePct.toDouble())}%)" else "${m["label"] ?: key} % (company ${pctStr(f)}%)") },
                            placeholder   = { Text("Company fee") },
                            suffix        = { Text("%") },
                            modifier      = Modifier.fillMaxWidth(),
                            shape         = RoundedCornerShape(10.dp),
                            singleLine    = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                        )
                    }
                }
                // David's answer 3: a fixed tech $ on a job adds his commission on top unless turned off.
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("With a fixed \$ on a job, add commission on top", Modifier.weight(1f))
                    com.ultimatepro.ui.common.AppSwitch(checked = fixedAddComm, onCheckedChange = { fixedAddComm = it })
                }
                // David's item 97: follow the company's tax-in-split setting or override it for this tech.
                Text("Tax in the split", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("company" to "Company setting", "off" to "Take tax off", "in" to "Keep tax in").forEach { (v, l) ->
                        AppButton(onClick = { splitTax = v }, label = (if (splitTax == v) "✓ " else "") + l,
                            labelColor = if (splitTax == v) AppColors.Blue else androidx.compose.ui.graphics.Color(0xFF1D1C18), modifier = Modifier.weight(1f))
                    }
                }
                Text("Send jobs by", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("sms" to "Text", "email" to "Email", "both" to "Both").forEach { (v, l) ->
                        AppButton(onClick = { notifyMethod = v }, label = (if (notifyMethod == v) "✓ " else "") + l,
                            labelColor = if (notifyMethod == v) AppColors.Blue else androidx.compose.ui.graphics.Color(0xFF1D1C18), modifier = Modifier.weight(1f))
                    }
                }
                reminderMinutes?.let { mins ->
                    val by = mapOf("sms" to "Text", "email" to "Email", "both" to "Text and Email")[notifyMethod] ?: "Text"
                    Text("Reminder before each job: " + (if (mins <= 0) "Off" else "${techReminderLabel(mins)}, by $by"),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("roster-reminder-line"))
                }
                Text("New jobs", style = MaterialTheme.typography.labelMedium)
                listOf("accept_first" to "Jobs need Accept/Reject first", "auto_accept" to "Auto-accept jobs").forEach { (v, l) ->
                    AppButton(onClick = { offerMode = v }, label = (if (offerMode == v) "✓ " else "") + l, fillMaxWidth = true,
                        labelColor = if (offerMode == v) AppColors.Blue else androidx.compose.ui.graphics.Color(0xFF1D1C18))
                }
                Text(if (offerMode == "auto_accept") "Every job goes straight out as the full job text with their private job link."
                     else "They first get a short preview (no customer details) and reply ACCEPT or REJECT. On accept, the full job text and their job link go out right away.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Charges through the company", Modifier.weight(1f), fontWeight = FontWeight.Medium)
                    com.ultimatepro.ui.common.AppSwitch(checked = chargesCompany, onCheckedChange = { chargesCompany = it })
                }
                Text(if (chargesCompany) "Card, ScanPay and checks go to the company. The company's tax rules apply."
                     else "Charges on his own system and pays the company its share on his report. He sets his own tax.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Their job link can also", style = MaterialTheme.typography.labelMedium)
                LINK_EXTRAS.forEach { (k, l) ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(l, Modifier.weight(1f))
                        com.ultimatepro.ui.common.AppSwitch(checked = linkPerms[k] == true, onCheckedChange = { linkPerms = linkPerms + (k to it) })
                    }
                }
                Text("Always on: on the way, arrived, photos, parts, notes, estimates and invoices from the price book, collect payment, send receipt, mark completed. Never shown: job source, other jobs, customer list, reports, team, settings.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Map color", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MAP_COLORS.forEach { c ->
                        Surface(shape = RoundedCornerShape(50), color = androidx.compose.ui.graphics.Color(android.graphics.Color.parseColor(c)),
                            border = androidx.compose.foundation.BorderStroke(if (mapColor.equals(c, true)) 3.dp else 1.dp,
                                if (mapColor.equals(c, true)) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.size(28.dp), onClick = { mapColor = c }) {}
                    }
                }
                if (formError.isNotEmpty()) Text(formError, color = AppColors.Red, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            com.ultimatepro.ui.common.AppButton(   // David's 73
                onClick  = {
                    if (name.isBlank()) { nameError = true; return@AppButton }
                    if (notifyMethod != "email" && phone.isBlank()) { formError = "A phone number is needed to send jobs by text"; return@AppButton }
                    if (notifyMethod != "sms" && email.isBlank()) { formError = "An email is needed to send jobs by email"; return@AppButton }
                    onSave(RosterTechForm(name.trim(), phone.trim(), email.trim(),
                        (commissionPct.toDoubleOrNull() ?: 0.0).coerceIn(0.0, 100.0),
                        (ccFeePct.toDoubleOrNull() ?: 0.0).coerceIn(0.0, 10.0),  // same 0-10 cap the old stepper had
                        notifyMethod, offerMode, linkPerms + ("change_tax" to !chargesCompany), mapColor, splitTax, fixedAddComm,
                        feeOverrides.mapNotNull { (k, v) -> v.trim().toDoubleOrNull()?.let { k to it } }.toMap()))
                },
                enabled  = !saving,
                loading  = saving,
                label    = if (tech == null) "Add" else "Save"
            )
        },
        dismissButton = {
            AppButton(onClick = onDismiss, enabled = !saving, label = "Cancel")
        }
    )
}

private val CARD_METHOD_KEYS = setOf("credit_card", "payment_link", "card", "scanpay", "apple_pay", "google_pay")
private val LINK_EXTRAS = listOf("job_history" to "See job history", "customer_history" to "See customer history", "refunds" to "Refunds")

// QA#47: keep digits and at most ONE decimal point ("37..5" can't be typed).
private fun pctInput(v: String): String {
    val f = v.filter { it.isDigit() || it == '.' }
    val i = f.indexOf('.')
    return if (i < 0) f else f.substring(0, i + 1) + f.substring(i + 1).replace(".", "")
}

// QA#47: 37.5 -> "37.5", 40.0 -> "40"
private fun pctStr(v: Double): String = if (v == Math.floor(v)) v.toLong().toString() else v.toString()
