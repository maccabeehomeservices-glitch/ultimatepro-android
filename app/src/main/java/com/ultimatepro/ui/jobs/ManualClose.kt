package com.ultimatepro.ui.jobs

// David 2026-12-18 (2): (1) the office closes a job by hand when the closing came in outside the
// app (a roster tech texted it): amount charged, who collected it, how it was paid, parts, fees,
// notes, then Completed. No invoice is sent (POST /jobs/:id/manual-close). (2) A closed job shows
// the posted profit split inside its Profit Allocation card (GET /jobs/:id/split).
// Same on web (JobDetail). testTags match the web data-testids.
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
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
import com.ultimatepro.ui.payments.PaymentMethodsViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ManualCloseViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _split = MutableStateFlow<Map<String, Any?>?>(null)
    val split = _split.asStateFlow()

    fun save(jobId: String, body: Map<String, Any?>, onDone: (ok: Boolean, msg: String) -> Unit) = viewModelScope.launch {
        _busy.value = true
        when (val r = repo.manualCloseJob(jobId, body)) {
            is Result.Success -> onDone(true, r.data["message"]?.toString() ?: "Job closed")
            is Result.Error -> onDone(false, r.message ?: "Could not close the job")
            else -> {}
        }
        _busy.value = false
    }

    // David 2026-12-19: the tax the closing starts with ({decision, area}) and whether this person sets tax.
    private val _tax = MutableStateFlow<Map<String, Any?>?>(null)
    val tax = _tax.asStateFlow()
    private val _canTax = MutableStateFlow(true)
    val canTax = _canTax.asStateFlow()
    fun loadTax(jobId: String) = viewModelScope.launch {
        _canTax.value = com.ultimatepro.domain.model.canChangeTax(repo.getMyPermissions().ifEmpty { repo.getStoredPermissions() })
        _tax.value = (repo.getTaxDefault(jobId, null) as? Result.Success)?.data
    }

    /** 403 (people who only see their own pay) or posted:false: nothing to show. */
    fun loadSplit(jobId: String) = viewModelScope.launch {
        _split.value = (repo.getJobSplit(jobId) as? Result.Success)?.data?.takeIf { it["posted"] == true }
    }
}

private class PartRow(name: String = "", cost: String = "", provider: String) {
    var name by mutableStateOf(name)
    var cost by mutableStateOf(cost)
    var provider by mutableStateOf(provider)
}

private val PROVIDER_LABEL = mapOf("company" to "Company", "tech" to "Tech", "source" to "Job source")

@Composable
fun ManualCloseDialog(
    jobId: String,
    partChoices: List<String>,
    closedOn: String? = null,
    onDismiss: () -> Unit,
    onClosed: (String) -> Unit,
    vm: ManualCloseViewModel = hiltViewModel(),
    pmVm: PaymentMethodsViewModel = hiltViewModel(),
) {
    val busy by vm.busy.collectAsState()
    val all by pmVm.methods.collectAsState()
    val methods = remember(all) { all.filter { it.enabled && it.key != "payment_link" } }
    var amount by remember { mutableStateOf("") }
    var collectedBy by remember { mutableStateOf("tech") }
    var method by remember { mutableStateOf("") }
    LaunchedEffect(methods) { if (methods.none { it.key == method }) method = methods.firstOrNull()?.key ?: "cash" }
    val parts = remember { mutableStateListOf<PartRow>() }
    var fees by remember { mutableStateOf("") }
    var feesBy by remember { mutableStateOf("company") }   // David 2026-12-19: who paid the fee, like parts
    var notes by remember { mutableStateOf("") }
    var closeDate by remember { mutableStateOf(closedOn?.take(10) ?: com.ultimatepro.ui.common.todayIso()) }   // David 2026-12-23
    var error by remember { mutableStateOf<String?>(null) }
    val providers = partChoices.ifEmpty { listOf("company") }
    // David 2026-12-19: the amount includes tax. Starts with the company's tax for a company-money job;
    // for a tech who charges on his own the office sets it. Same as web; the server applies it.
    LaunchedEffect(jobId) { vm.loadTax(jobId) }
    val taxInfo by vm.tax.collectAsState()
    val canTax by vm.canTax.collectAsState()
    @Suppress("UNCHECKED_CAST") val decision = taxInfo?.get("decision") as? Map<String, Any?>
    @Suppress("UNCHECKED_CAST") val area = taxInfo?.get("area") as? Map<String, Any?>
    var taxOn by remember { mutableStateOf(false) }
    var taxRateText by remember { mutableStateOf("") }
    LaunchedEffect(taxInfo) {
        taxOn = decision?.get("tax_enabled") == true
        // David 2026-12-19: a team member's money is the company's; a roster tech (or 1099 on his own) holds his.
        if (taxInfo != null) collectedBy = if (taxInfo?.get("charges_through_company") == false) "tech" else "company"
    }
    val taxName = decision?.get("tax_area_name")?.toString() ?: area?.get("name")?.toString()
    val namedRate = sNum(decision?.get("tax_rate")) ?: sNum(area?.get("rate"))
    val rateNow = if (!taxOn) 0.0 else (if (taxName != null) namedRate else taxRateText.toDoubleOrNull()) ?: 0.0

    val amt = amount.toDoubleOrNull()
    val partsOk = parts.all { it.name.isBlank() || it.cost.toDoubleOrNull()?.let { c -> c >= 0 } == true }
    val canSave = amt != null && amt >= 0 && partsOk && (fees.isBlank() || fees.toDoubleOrNull() != null) && !busy

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Manual closing", fontWeight = FontWeight.Bold) },
        text = {
            @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
            Column(Modifier.semantics { testTagsAsResourceId = true }.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("No invoice is sent. The amounts go to the tech's report like a normal close.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(amount, { amount = it.filter { c -> c.isDigit() || c == '.' } }, label = { Text("Amount charged") },
                    prefix = { Text("$") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("manual-close-amount"),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                if (canTax) {
                    Text("Tax included", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !taxOn, onClick = { taxOn = false }, label = { Text("No tax") }, modifier = Modifier.testTag("manual-close-tax-off"))
                        FilterChip(selected = taxOn, onClick = { taxOn = true }, modifier = Modifier.testTag("manual-close-tax-on"),
                            label = { Text(if (taxName != null) "$taxName ${com.ultimatepro.ui.settings.fmtRate(namedRate ?: 0.0)}%" else "Add tax") })
                    }
                    if (taxOn && taxName == null) OutlinedTextField(taxRateText, { taxRateText = it.filter { c -> c.isDigit() || c == '.' } },
                        label = { Text("Tax rate % (city in no tax area)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    val a = amt ?: 0.0
                    val taxPart = if (rateNow > 0 && a > 0) a - a / (1 + rateNow / 100) else 0.0
                    Text(if (taxOn) "Of the amount, ${formatMoney(taxPart)} is tax. Used when the job has no invoice yet."
                         else "No tax on this job. Used when the job has no invoice yet.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("Who collected it", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("tech" to "Tech", "company" to "Company").forEach { (k, l) ->
                        FilterChip(selected = collectedBy == k, onClick = { collectedBy = k }, label = { Text(l) })
                    }
                }
                Text("How it was paid", style = MaterialTheme.typography.labelMedium)
                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(methods.size) { i -> val m = methods[i]
                        FilterChip(selected = method == m.key, onClick = { method = m.key }, label = { Text(m.label) })
                    }
                }
                Text("Parts", style = MaterialTheme.typography.labelMedium)
                parts.forEachIndexed { i, p ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(p.name, { p.name = it }, label = { Text("Part name") }, singleLine = true, modifier = Modifier.weight(1.4f))
                            OutlinedTextField(p.cost, { p.cost = it.filter { c -> c.isDigit() || c == '.' } }, label = { Text("Cost") },
                                prefix = { Text("$") }, singleLine = true, modifier = Modifier.weight(1f),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                            IconButton(onClick = { parts.removeAt(i) }, modifier = Modifier.size(32.dp)) { Icon(Icons.Default.Close, "Remove part") }
                        }
                        if (providers.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            providers.forEach { k ->
                                FilterChip(selected = p.provider == k, onClick = { p.provider = k }, label = { Text(PROVIDER_LABEL[k] ?: k) })
                            }
                        }
                    }
                }
                AppButton(onClick = { parts.add(PartRow(provider = providers.first())) }, label = "Add part", leadingIcon = Icons.Default.Add)
                OutlinedTextField(fees, { fees = it.filter { c -> c.isDigit() || c == '.' } }, label = { Text("Fees (optional)") },
                    supportingText = { Text("Card or processing fee") }, prefix = { Text("$") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Who paid it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    listOf("company" to "Company", "tech" to "Tech").forEach { (k, l) ->
                        FilterChip(selected = feesBy == k, onClick = { feesBy = k }, label = { Text(l) })
                    }
                }
                com.ultimatepro.ui.common.CloseDateField(closeDate, { closeDate = it })
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                error?.let { Text(it, color = AppColors.Red, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
            Box(Modifier.semantics { testTagsAsResourceId = true }) {
            AppButton(onClick = {
                error = null
                val body = buildMap<String, Any?> {
                    put("amount", amt ?: 0.0)
                    put("collected_by", collectedBy)
                    put("method", method)
                    put("parts", parts.filter { it.name.isNotBlank() }.map { mapOf("name" to it.name.trim(), "cost" to (it.cost.toDoubleOrNull() ?: 0.0), "provider" to it.provider) })
                    fees.toDoubleOrNull()?.let { put("fees", it) }
                    put("fees_by", feesBy)
                    if (notes.isNotBlank()) put("notes", notes.trim())
                    put("close_date", closeDate)
                    if (canTax) {
                        put("tax_enabled", taxOn)
                        if (taxOn && taxName == null) put("tax_rate", taxRateText.toDoubleOrNull() ?: 0.0)
                    }
                }
                vm.save(jobId, body) { ok, msg -> if (ok) onClosed(msg) else error = msg }
            }, label = "Save and complete", enabled = canSave, loading = busy, labelColor = AppColors.Green,
                modifier = Modifier.testTag("manual-close-save"))
            }
        },
        dismissButton = { AppButton(onClick = onDismiss, label = "Cancel", enabled = !busy) },
    )
}

private fun sNum(v: Any?): Double? = when (v) { is Number -> v.toDouble(); is String -> v.toDoubleOrNull(); else -> null }
private fun pct(d: Double) = if (d % 1.0 == 0.0) "${d.toInt()}%" else "%.1f%%".format(d)

/** The posted split of a completed job, inside the Profit Allocation card (office only). */
@Composable
fun JobSplitBlock(jobId: String, refreshKey: Any? = null, vm: ManualCloseViewModel = hiltViewModel()) {
    LaunchedEffect(jobId, refreshKey) { vm.loadSplit(jobId) }
    val sp by vm.split.collectAsState()
    val s = sp ?: return
    val lines = buildList<Pair<String, String>> {
        add("Collected" to formatMoney(sNum(s["gross_job_total"]) ?: 0.0))
        add("- Parts" to formatMoney(sNum(s["material_cost"]) ?: 0.0))
        add("- Card fee" to formatMoney(sNum(s["fees"]) ?: 0.0))
        sNum(s["custom_fee"])?.takeIf { it > 0 }?.let { add("- Other fee" to formatMoney(it)) }
        add("Net" to formatMoney(sNum(s["net_profit"]) ?: 0.0))
        sNum(s["source_cost"])?.takeIf { it > 0 }?.let { add("Source" + (sNum(s["source_pct_used"])?.let { p -> " (${pct(p)})" } ?: "") to formatMoney(it)) }
        val tn = s["tech_name"]?.toString()?.takeIf { it.isNotBlank() } ?: "Tech"
        add("Tech: $tn" + (sNum(s["tech_pct_used"])?.let { p -> " (${pct(p)})" } ?: "") to formatMoney(sNum(s["tech_profit"]) ?: 0.0))
        add("Company" to formatMoney(sNum(s["company_profit"]) ?: 0.0))
        sNum(s["tech_collected"])?.takeIf { it > 0 }?.let { add("The tech collected" to formatMoney(it)) }
    }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).testTag("job-split"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        HorizontalDivider()
        Text("Posted split" + if (s["overridden"] == true) " (custom)" else "", style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
        lines.forEach { (l, v) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(l, style = MaterialTheme.typography.bodySmall)
                Text(v, style = MaterialTheme.typography.bodySmall, fontWeight = if (l == "Net" || l == "Company") FontWeight.SemiBold else FontWeight.Normal)
            }
        }
        // David 2026-12-23: who owes whom, worked out on the server from the tech report's balance.
        val paid = s["paid"] == true
        val ok = paid || s["direction"] == "even"
        val text = s["settle_text"]?.toString()?.takeIf { it.isNotBlank() } ?: if (paid) "Tech share: Paid" else "Tech share: Not paid yet"
        Text(text, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold,
            color = if (ok) AppColors.Green else AppColors.Orange, modifier = Modifier.testTag("job-split-settle"))
    }
}
