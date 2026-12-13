package com.ultimatepro.ui.payroll

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.*
import com.ultimatepro.domain.model.User
import com.ultimatepro.ui.common.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject
import androidx.compose.foundation.text.KeyboardOptions

// David's 94 (2026-12-13): the simulator runs the SAME split as payroll and reports: parts
// (company / tech), the payment method's card fee, team or roster tech, job source, override rates,
// hours. Same inputs, same POST /payroll/simulate body and result rows as web (ProfitSimulator.jsx).
data class SimulatorState(
    val loading: Boolean = false,
    val techs: List<User> = emptyList(),
    val roster: List<com.ultimatepro.domain.model.RosterTech> = emptyList(),
    val sources: List<com.ultimatepro.domain.model.JobSource> = emptyList(),
    val payMethods: List<Pair<String, String>> = listOf("cash" to "Cash", "check" to "Check", "credit_card" to "Card", "other" to "Other"),
    // Inputs
    val jobTotal:        String = "",
    val partsCompany:    String = "",
    val partsTech:       String = "",
    val payMethod:       String = "cash",
    val hours:           String = "",
    val selectedTechId:  String = "",        // user id, or "roster:<id>"
    val sourceId:        String = "",
    val jobSource:       String = "",
    val ovSource:        String = "",
    val ovTech:          String = "",
    // Result
    val result: Map<String, Any>? = null,
    val error: String? = null
)

@HiltViewModel
class SimulatorViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _s = MutableStateFlow(SimulatorState())
    val state: StateFlow<SimulatorState> = _s.asStateFlow()

    init {
        viewModelScope.launch {
            val r = repo.getTechnicians()
            _s.update { it.copy(techs = (r as? Result.Success)?.data ?: emptyList()) }
            val ro = repo.getRosterTechs()
            _s.update { it.copy(roster = (ro as? Result.Success)?.data ?: emptyList()) }
            val so = repo.getSourceContacts()
            _s.update { it.copy(sources = (so as? Result.Success)?.data ?: emptyList()) }
            val pm = repo.getPaymentMethods().filter { m -> m["enabled"] == true && m["key"] != "payment_link" }
                .map { m -> m["key"].toString() to (m["label"]?.toString() ?: m["key"].toString()) }
            if (pm.isNotEmpty()) _s.update { it.copy(payMethods = pm, payMethod = if (pm.any { p -> p.first == it.payMethod }) it.payMethod else pm.first().first) }
        }
    }

    fun update(block: SimulatorState.() -> SimulatorState) { _s.update(block) }

    fun simulate() {
        viewModelScope.launch {
            val s = _s.value
            _s.update { it.copy(loading = true, result = null) }
            val roster = s.selectedTechId.startsWith("roster:")
            val body: MutableMap<String, Any?> = mutableMapOf(
                "job_total"      to s.jobTotal.toDoubleOrNull(),
                "parts_company"  to (s.partsCompany.toDoubleOrNull() ?: 0.0),
                "parts_tech"     to (s.partsTech.toDoubleOrNull() ?: 0.0),
                "payment_method" to s.payMethod,
                "hours"          to s.hours.toDoubleOrNull(),
                "tech_id"        to if (!roster) s.selectedTechId.ifBlank { null } else null,
                "roster_tech_id" to if (roster) s.selectedTechId.removePrefix("roster:") else null,
                "job_source_id"  to s.sourceId.ifBlank { null },
                "job_source"     to if (s.sourceId.isBlank()) s.jobSource.trim().ifBlank { null } else null,
            )
            val os = s.ovSource.toDoubleOrNull(); val ot = s.ovTech.toDoubleOrNull()
            if (os != null && ot != null) { body["override_source_pct"] = os; body["override_tech_pct"] = ot }
            when (val r = repo.simulateProfit(body)) {
                is Result.Success -> {
                    @Suppress("UNCHECKED_CAST")
                    val breakdown = r.data["breakdown"] as? Map<String, Any>
                    _s.update { it.copy(loading = false, result = breakdown) }
                }
                is Result.Error -> _s.update { it.copy(loading = false, error = r.message) }
            }
        }
    }

    fun clearError() { _s.update { it.copy(error = null) } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfitSimulatorScreen(
    onBack: () -> Unit,
    vm: SimulatorViewModel = hiltViewModel()
) {
    val state by vm.state.collectAsState()
    val snack = remember { SnackbarHostState() }

    LaunchedEffect(state.error) {
        if (state.error != null) { snack.showSnackbar(state.error!!); vm.clearError() }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            Column {
            TopAppBar(
                title = {
                    Column {
                        Text("Profit Simulator", fontWeight = FontWeight.Bold)
                        Text("Preview the split before a job is completed",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } }
            )
            ShineHairline()
            }
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {

            // ── Job amount ───────────────────────────────────────────────
            OutlinedTextField(
                value = state.jobTotal,
                onValueChange = { vm.update { copy(jobTotal = it) } },
                label = { Text("Job Total ($)") },
                leadingIcon = { Icon(Icons.Default.AttachMoney, null) },
                placeholder = { Text("e.g. 1000") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
            )

            // ── Parts (David's 94) ───────────────────────────────────────
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(state.partsCompany, { vm.update { copy(partsCompany = it) } }, label = { Text("Company parts ($)") },
                    singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(state.partsTech, { vm.update { copy(partsTech = it) } }, label = { Text("Tech parts ($)") },
                    singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            }
            Text("Both come off before the split; the tech gets his parts back.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            SectionLabel("PAID BY")
            state.payMethods.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { (k, l) -> AppButton(onClick = { vm.update { copy(payMethod = k) } }, label = (if (state.payMethod == k) "✓ " else "") + l,
                        modifier = Modifier.weight(1f), labelColor = if (state.payMethod == k) AppColors.Blue else Color(0xFF1D1C18)) }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            OutlinedTextField(state.hours, { vm.update { copy(hours = it) } }, label = { Text("Hours (hourly pay)") }, placeholder = { Text("0") },
                singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))

            // ── Technician: team or roster ────────────────────────────────
            if (state.techs.isNotEmpty() || state.roster.isNotEmpty()) {
                SectionLabel("TECHNICIAN (optional)")
                var expanded by remember { mutableStateOf(false) }
                val selName = state.techs.find { it.id == state.selectedTechId }?.fullName
                    ?: state.roster.find { "roster:" + it.id == state.selectedTechId }?.name ?: "No technician"
                ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                    OutlinedTextField(selName, {}, readOnly = true, label = { Text("Technician") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                        modifier = Modifier.fillMaxWidth().menuAnchor(), shape = RoundedCornerShape(12.dp))
                    ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        DropdownMenuItem(text = { Text("No technician") }, onClick = { vm.update { copy(selectedTechId = "") }; expanded = false })
                        state.techs.forEach { tech ->
                            DropdownMenuItem(text = { Text("${tech.fullName} (" + (if (tech.hourly_rate > 0) "Hourly @ ${formatMoney(tech.hourly_rate)}/hr" else "Commission ${tech.commission_pct.toInt()}%") + ")") },
                                onClick = { vm.update { copy(selectedTechId = tech.id) }; expanded = false })
                        }
                        state.roster.forEach { t ->
                            DropdownMenuItem(text = { Text("${t.name} (roster, ${t.commission_pct.toInt()}%)") },
                                onClick = { vm.update { copy(selectedTechId = "roster:" + t.id) }; expanded = false })
                        }
                    }
                }
            }

            // ── Job source: pick a source contact, else free text ─────────
            if (state.sources.isNotEmpty()) {
                var srcOpen by remember { mutableStateOf(false) }
                val srcName = state.sources.find { it.id == state.sourceId }?.let { "${it.name} (${fmtSimPct(it.profitAllocationPct)}%)" } ?: "None"
                ExposedDropdownMenuBox(expanded = srcOpen, onExpandedChange = { srcOpen = it }) {
                    OutlinedTextField(srcName, {}, readOnly = true, label = { Text("Job Source (optional)") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(srcOpen) },
                        modifier = Modifier.fillMaxWidth().menuAnchor(), shape = RoundedCornerShape(12.dp))
                    ExposedDropdownMenu(expanded = srcOpen, onDismissRequest = { srcOpen = false }) {
                        DropdownMenuItem(text = { Text("None") }, onClick = { vm.update { copy(sourceId = "") }; srcOpen = false })
                        state.sources.forEach { so ->
                            DropdownMenuItem(text = { Text("${so.name} (${fmtSimPct(so.profitAllocationPct)}%)") }, onClick = { vm.update { copy(sourceId = so.id) }; srcOpen = false })
                        }
                    }
                }
            } else {
                OutlinedTextField(state.jobSource, { vm.update { copy(jobSource = it) } }, label = { Text("Job Source (optional)") },
                    placeholder = { Text("e.g. google, yelp, referral") }, leadingIcon = { Icon(Icons.Default.Source, null) },
                    singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(state.ovSource, { vm.update { copy(ovSource = it) } }, label = { Text("Override source %") },
                    singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(state.ovTech, { vm.update { copy(ovTech = it) } }, label = { Text("Override tech %") },
                    singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            }

            // ── Calculate button ─────────────────────────────────────────
            AppButton(
                onClick     = { vm.simulate() },
                label       = "Calculate Split",
                modifier    = Modifier.fillMaxWidth().height(52.dp),
                enabled     = state.jobTotal.toDoubleOrNull() != null && !state.loading,
                loading     = state.loading,
                leadingIcon = Icons.Default.Calculate
            )

            // ── Results ──────────────────────────────────────────────────
            AnimatedVisibility(visible = state.result != null) {
                state.result?.let { r ->
                    SimulatorResultCard(r)
                }
            }

            Spacer(Modifier.height(80.dp))
        }
    }
}

@Composable
private fun SimulatorResultCard(r: Map<String, Any>) {
    val scenario = r["scenario"]?.toString() ?: "unknown"

    val scenarioLabel = when (scenario) {
        "company_supplied"  -> "Company Supplies Materials"
        "tech_reimbursed"   -> "Tech Gets Reimbursed"
        "tech_keeps_markup" -> "Tech Keeps Markup"
        "sub_gross_pct"     -> "Subcontractor"
        "split_v2"          -> "Split"
        else                -> scenario
    }
    val scenarioColor = when (scenario) {
        "company_supplied"  -> AppColors.Blue
        "tech_reimbursed"   -> AppColors.Orange
        "tech_keeps_markup" -> AppColors.Purple
        "sub_gross_pct"     -> AppColors.Slate
        else                -> AppColors.Blue
    }

    fun d(key: String): Double = when (val v = r[key]) { is Number -> v.toDouble(); is String -> v.toDoubleOrNull() ?: 0.0; else -> 0.0 }  // P2.23 string-or-number

    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        border = androidx.compose.foundation.BorderStroke(2.dp, scenarioColor.copy(alpha = 0.4f))) {
        Column(Modifier.padding(16.dp)) {

            // Header
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(scenarioColor))
                Spacer(Modifier.width(8.dp))
                Text(scenarioLabel, fontWeight = FontWeight.Bold, color = scenarioColor)
            }

            r["description"]?.toString()?.let { desc ->
                Spacer(Modifier.height(6.dp))
                Text(desc, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Spacer(Modifier.height(16.dp))
            HorizontalDivider()
            Spacer(Modifier.height(12.dp))

            // Big 3 tiles
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                ResultTile("Tech Gets",    formatMoney(d("total_tech_payout")), AppColors.Purple)
                ResultTile("Company Gets", formatMoney(d("company_profit")),    AppColors.Green)
                ResultTile("Source Cost",  formatMoney(d("source_cost")),       AppColors.Orange)
            }

            Spacer(Modifier.height(14.dp))
            HorizontalDivider()
            Spacer(Modifier.height(10.dp))

            // Full breakdown
            val rows = buildList {
                add("Gross Job Total"    to d("gross_job_total"))
                if (d("parts_company") > 0) add("Company parts" to -d("parts_company"))
                if (d("parts_tech") > 0) add("Tech parts" to -d("parts_tech"))
                if (d("fees") > 0) add("Card fees" to -d("fees"))
                if (d("parts_company") == 0.0 && d("parts_tech") == 0.0 && d("material_cost") > 0) add("Material Cost"    to -d("material_cost"))
                if (scenario == "tech_keeps_markup" && d("markup_kept") > 0)
                    add("Markup Kept by Tech" to d("markup_kept"))
                if (scenario != "sub_gross_pct") add("Net Profit" to d("net_profit"))
                if (d("source_cost") > 0)  add("Source Cost"  to -d("source_cost"))
                add((if (r["overridden"] == true) "Tech pay (overridden rate)" else "Tech pay") to d("tech_profit"))
                if (d("tech_reimbursement") > 0)
                    add("+ Parts back to tech" to d("tech_reimbursement"))
                add("Company Profit"    to d("company_profit"))
            }

            rows.forEach { (label, value) ->
                val isSummary = label in listOf("Company Profit", "Net Profit")
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(label,
                        style = if (isSummary) MaterialTheme.typography.bodyMedium
                                else MaterialTheme.typography.bodySmall,
                        fontWeight = if (isSummary) FontWeight.SemiBold else FontWeight.Normal,
                        color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        (if (value < 0) "-" else "") + formatMoney(Math.abs(value)),
                        style = if (isSummary) MaterialTheme.typography.bodyMedium
                                else MaterialTheme.typography.bodySmall,
                        fontWeight = if (isSummary) FontWeight.Bold else FontWeight.Normal,
                        color = when {
                            label == "Company Profit"      -> AppColors.Green
                            label.contains("Tech")         -> AppColors.Purple
                            label.contains("Reimbursement")-> AppColors.Orange
                            value < 0                      -> AppColors.Red
                            else                           -> MaterialTheme.colorScheme.onSurface
                        }
                    )
                }
            }

            r["rule_name"]?.let {
                Spacer(Modifier.height(8.dp))
                Text("Rule applied: $it", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ResultTile(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = color)
        Text(label, style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun fmtSimPct(v: Double): String = if (v == Math.floor(v)) v.toLong().toString() else v.toString()
