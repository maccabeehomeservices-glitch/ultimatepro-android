@file:OptIn(ExperimentalMaterial3Api::class)

package com.ultimatepro.ui.payments

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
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
import com.ultimatepro.ui.common.AppSwitch
import com.ultimatepro.ui.common.ShineHairline
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

// David's 91 (+85 card fees) and 90, 2026-12-13: ONE payment method list (GET /company/payment-methods).
// The owner switches methods on/off and adds custom ones; every payment screen shows only the enabled
// ones. "Who collected the money" (Tech / Company) is asked on manual payments. Same as web
// (web/src/hooks/usePaymentMethods.js, components/CollectedBy.jsx, pages/settings/PaymentMethods.jsx).

// feeAllowed: false = no card fee on this method (David 2026-12-16: fees only on card charges; the server decides).
data class PayMethodDef(val key: String, val label: String, val enabled: Boolean, val feePct: Double, val builtin: Boolean, val feeAllowed: Boolean = true)

val FALLBACK_METHODS = listOf(
    PayMethodDef("cash", "Cash", true, 0.0, true), PayMethodDef("check", "Check", true, 0.0, true),
    PayMethodDef("credit_card", "Card", true, 0.0, true), PayMethodDef("other", "Other", true, 0.0, true),
)

private fun parseMethods(list: List<Map<String, Any?>>): List<PayMethodDef> = list.map {
    PayMethodDef(it["key"].toString(), it["label"]?.toString() ?: it["key"].toString(), it["enabled"] == true,
        (it["fee_pct"] as? Number)?.toDouble() ?: it["fee_pct"]?.toString()?.toDoubleOrNull() ?: 0.0, it["builtin"] != false,
        it["fee_allowed"] != false)
}

@HiltViewModel
class PaymentMethodsViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _methods = MutableStateFlow<List<PayMethodDef>>(FALLBACK_METHODS)
    val methods = _methods.asStateFlow()
    private val _loaded = MutableStateFlow(false)
    val loaded = _loaded.asStateFlow()
    private val _canEdit = MutableStateFlow(false)
    val canEdit = _canEdit.asStateFlow()
    private val _msg = MutableStateFlow<String?>(null)
    val msg = _msg.asStateFlow()
    private val _saving = MutableStateFlow(false)
    val saving = _saving.asStateFlow()
    // Card payments: this company's own ScanPay team. Card buttons stay hidden without it.
    private val _cardReady = MutableStateFlow(false)
    val cardReady = _cardReady.asStateFlow()
    private val _acct = MutableStateFlow<Map<String, Any?>?>(null)
    val acct = _acct.asStateFlow()
    private val _acctBusy = MutableStateFlow(false)
    val acctBusy = _acctBusy.asStateFlow()

    init { load() }

    fun load(force: Boolean = false) = viewModelScope.launch {
        val list = repo.getPaymentMethods(force)
        if (list.isNotEmpty()) _methods.value = parseMethods(list)
        _cardReady.value = repo.getCardReady()
        _loaded.value = true
        _canEdit.value = com.ultimatepro.domain.model.canDo(repo.getMyPermissions().ifEmpty { repo.getStoredPermissions() }, "company_payments")
    }

    /** Enabled methods someone records by hand (the in-app card / payment link is charged through ScanPay). */
    fun manual(): List<PayMethodDef> = _methods.value.filter { it.enabled && it.key != "payment_link" }
    /** Card in the app (ScanPay QR / link) shows unless the owner switched it off. */
    fun inAppCardOn(): Boolean = _cardReady.value && (_methods.value.firstOrNull { it.key == "payment_link" }?.enabled ?: true)

    fun set(list: List<PayMethodDef>) { _methods.value = list }

    fun save() = viewModelScope.launch {
        _saving.value = true
        val body = _methods.value.map { mapOf("key" to it.key, "label" to it.label, "enabled" to it.enabled, "fee_pct" to it.feePct) }
        when (val r = repo.putPaymentMethods(body)) {
            is Result.Success -> {
                @Suppress("UNCHECKED_CAST")
                (r.data["methods"] as? List<Map<String, Any?>>)?.let { _methods.value = parseMethods(it) }
                _msg.value = "Payment methods saved"
            }
            is Result.Error -> _msg.value = r.message
        }
        _saving.value = false
    }
    // David's 102 item 22: Who supplies parts? (company | tech | both)
    private val _partsSupplier = MutableStateFlow<String?>(null)
    val partsSupplier = _partsSupplier.asStateFlow()
    fun loadPartsSupplier() = viewModelScope.launch { _partsSupplier.value = ((repo.getPartsSettings() as? Result.Success)?.data?.get("parts_supplier") as? String) ?: "both" }
    fun setPartsSupplier(v: String) = viewModelScope.launch {
        val prev = _partsSupplier.value
        _partsSupplier.value = v
        when (val r = repo.putPartsSettings(v)) {
            is Result.Success -> _msg.value = "Saved"
            is Result.Error -> { _partsSupplier.value = prev; _msg.value = r.message }
        }
    }
    fun loadAccount() = viewModelScope.launch { _acct.value = (repo.getPaymentAccount() as? Result.Success)?.data }
    fun saveAccount(apiKey: String, memberId: String, teamId: String, done: () -> Unit) = viewModelScope.launch {
        _acctBusy.value = true
        when (val r = repo.putPaymentAccount(mapOf("api_key" to apiKey.trim(), "member_id" to memberId.trim(), "team_id" to teamId.trim().ifBlank { null }))) {
            is Result.Success -> { _acct.value = r.data; _cardReady.value = r.data["card_ready"] == true; _msg.value = "Card account checked with ScanPay and saved"; done() }
            is Result.Error -> _msg.value = r.message
        }
        _acctBusy.value = false
    }
    fun removeAccount() = viewModelScope.launch {
        _acctBusy.value = true
        when (val r = repo.deletePaymentAccount()) {
            is Result.Success -> { _acct.value = r.data; _cardReady.value = r.data["card_ready"] == true; _msg.value = "Card account removed. Card payments are off." }
            is Result.Error -> _msg.value = r.message
        }
        _acctBusy.value = false
    }
    fun clearMsg() { _msg.value = null }
    fun say(m: String) { _msg.value = m }
}

const val NO_CARD_TEXT = "Card payments are not set up for your company. An admin can add your ScanPay account in Settings, Payment Methods."

/** Who is holding the money (David's 90). Empty = the server default. Hidden for the in-app card. */
@Composable
// David's 102: showSource adds "Source" (the job's lead source took the money; their statement nets it).
fun CollectedByPicker(value: String, method: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, showSource: Boolean = false) {
    if (method == "payment_link" || method.startsWith("scanpay")) return
    Column(modifier) {
        Text("Who collected the money", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (listOf("tech" to "Tech", "company" to "Company") + if (showSource) listOf("source" to "Source") else emptyList()).forEach { (v, l) ->
                AppButton(onClick = { onChange(if (value == v) "" else v) }, label = (if (value == v) "✓ " else "") + l,
                    labelColor = if (value == v) AppColors.Blue else Color(0xFF1D1C18), modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun PaymentMethodsScreen(onBack: () -> Unit, vm: PaymentMethodsViewModel = hiltViewModel()) {
    val methods by vm.methods.collectAsState()
    val loaded by vm.loaded.collectAsState()
    val canEdit by vm.canEdit.collectAsState()
    val saving by vm.saving.collectAsState()
    val msg by vm.msg.collectAsState()
    var newName by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.load(force = true); vm.loadAccount(); vm.loadPartsSupplier() }
    val partsSupplier by vm.partsSupplier.collectAsState()
    val acct by vm.acct.collectAsState()
    val acctBusy by vm.acctBusy.collectAsState()
    var apiKey by remember { mutableStateOf("") }
    var memberId by remember { mutableStateOf("") }
    var teamId by remember { mutableStateOf("") }
    LaunchedEffect(msg) { msg?.let { snack.showSnackbar(it); vm.clearMsg() } }

    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = {
        Column {
            TopAppBar(title = { Text("Payment Methods", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = { if (canEdit) AppButton(onClick = { vm.save() }, label = "Save", loading = saving, enabled = !saving) })
            ShineHairline()
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Who supplies parts?", fontWeight = FontWeight.Bold)
                    Text("The choices on Add Part. Parts a tech buys are paid back to him before the split. Anyone whose own \"See job source\" switch is on can also mark a part as bought by the job source, on jobs with a source.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("company" to "Company only", "tech" to "Tech only", "both" to "Both").forEach { (v, l) ->
                            AppButton(onClick = { if (partsSupplier != null) vm.setPartsSupplier(v) }, label = (if (partsSupplier == v) "✓ " else "") + l,
                                labelColor = if (partsSupplier == v) AppColors.Blue else Color(0xFF1D1C18), modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Card payments (ScanPay)", fontWeight = FontWeight.Bold)
                    Text("Card money goes to your company's own ScanPay team, with your tax ID and your payout bank. Set those up in ScanPay, then paste that team's API key here.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val a = acct
                    if (a?.get("card_ready") == true) {
                        Text("✓ Card payments are on. Key ending ${a["key_last4"] ?: ""}" + (a["member_id"]?.let { " · member $it" } ?: "") +
                            (a["team_id"]?.let { " · team $it" } ?: "") + (if (a["source"] == "server") " · set up by UltimatePro" else ""), style = MaterialTheme.typography.bodySmall)
                        a["verified_at"]?.let { Text("Checked with ScanPay $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        if (canEdit && a["source"] == "company") AppButton(onClick = { vm.removeAccount() }, label = "Remove card account", loading = acctBusy, enabled = !acctBusy)
                    } else Text("Card payments are off until your account is added. Card buttons stay hidden.", style = MaterialTheme.typography.bodySmall)
                    if (canEdit) {
                        OutlinedTextField(apiKey, { apiKey = it }, label = { Text("ScanPay API key") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), shape = RoundedCornerShape(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(memberId, { memberId = it }, label = { Text("Member ID") }, singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp))
                            OutlinedTextField(teamId, { teamId = it }, label = { Text("Team ID") }, singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp))
                        }
                        AppButton(onClick = { vm.saveAccount(apiKey, memberId, teamId) { apiKey = ""; memberId = ""; teamId = "" } },
                            label = if (a?.get("card_ready") == true) "Replace card account" else "Check and save", fillMaxWidth = true,
                            enabled = apiKey.isNotBlank() && memberId.isNotBlank() && !acctBusy, loading = acctBusy)
                    }
                }
            }
            // David 2026-12-18: Zelle for the roster tech report link.
            ZelleSetupCard(canEdit = canEdit, onMessage = { m -> vm.say(m) })
            Text("Only the methods switched on show when someone takes a payment. A card fee comes off the job before the tech split.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!loaded) CircularProgressIndicator()
            methods.forEach { m ->
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(m.label, fontWeight = FontWeight.Medium)
                            if (!m.builtin) Text("Custom", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (m.feeAllowed) OutlinedTextField(
                            value = if (m.feePct == 0.0) "" else m.feePct.toString().removeSuffix(".0"),
                            onValueChange = { v -> val d = v.filter { c -> c.isDigit() || c == '.' }.toDoubleOrNull() ?: 0.0
                                vm.set(methods.map { if (it.key == m.key) it.copy(feePct = d) else it }) },
                            enabled = canEdit, label = { Text("% fee") }, placeholder = { Text("0") }, singleLine = true, modifier = Modifier.width(96.dp),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), shape = RoundedCornerShape(10.dp))
                        AppSwitch(checked = m.enabled, onCheckedChange = { on -> if (canEdit) vm.set(methods.map { if (it.key == m.key) it.copy(enabled = on) else it }) })
                    }
                    if (!m.builtin && canEdit) AppButton(onClick = { vm.set(methods.filter { it.key != m.key }) }, label = "Remove",
                        labelColor = AppColors.Red, modifier = Modifier.padding(start = 12.dp, bottom = 12.dp))
                }
            }
            if (canEdit) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(newName, { newName = it; err = "" }, label = { Text("Add a method") }, placeholder = { Text("e.g. Cash App Business") },
                        singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp))
                    AppButton(onClick = {
                        val label = newName.trim()
                        if (label.isNotEmpty()) {
                            val key = "custom_" + label.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(40)
                            if (methods.any { it.key == key }) err = "That method is already on the list"
                            else { vm.set(methods + PayMethodDef(key, label, true, 0.0, false)); newName = "" }
                        }
                    }, label = "Add")
                }
                if (err.isNotEmpty()) Text(err, color = AppColors.Red, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
