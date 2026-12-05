package com.ultimatepro.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.ui.common.AppSwitch
import com.ultimatepro.ui.common.CRMCard
import com.ultimatepro.ui.common.ShineHairline
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

// QA#57 (David 2026-12-05): tax rate per area + whether labor is taxed. Same as web
// settings/TaxSettings.jsx, same server route GET/PUT /company/tax-settings.
data class TaxRateOpt(val id: String, val name: String, val rate: Double)

data class TaxSettings(
    val laborTaxable: Boolean = false,
    val rates: List<TaxRateOpt> = emptyList(),
    val defaultRateId: String? = null,
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "labor_taxable" to laborTaxable,
        "rates" to rates.map { mapOf("id" to it.id, "name" to it.name, "rate" to it.rate) },
        "default_rate_id" to defaultRateId,
    )
    companion object {
        fun fromMap(m: Map<String, Any>?): TaxSettings {
            if (m == null) return TaxSettings()
            val rates = (m["rates"] as? List<*>).orEmpty().mapNotNull { r ->
                val x = r as? Map<*, *> ?: return@mapNotNull null
                TaxRateOpt(x["id"]?.toString() ?: return@mapNotNull null, x["name"]?.toString() ?: "",
                    (x["rate"] as? Number)?.toDouble() ?: x["rate"]?.toString()?.toDoubleOrNull() ?: 0.0)
            }
            return TaxSettings(m["labor_taxable"] == true, rates, m["default_rate_id"]?.toString())
        }
    }
}

/** "12.5" for 12.5, "7" for 7.0 */
fun fmtRate(r: Double): String = if (r % 1.0 == 0.0) r.toLong().toString() else r.toString()

data class TaxSettingsState(val loading: Boolean = true, val saving: Boolean = false,
                            val tax: TaxSettings = TaxSettings(), val error: String? = null)

@HiltViewModel
class TaxSettingsViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _s = MutableStateFlow(TaxSettingsState()); val state = _s.asStateFlow()
    init { load() }
    private fun load() = viewModelScope.launch {
        when (val r = repo.getTaxSettings()) {
            is Result.Success -> _s.update { it.copy(loading = false, tax = r.data) }
            is Result.Error -> _s.update { it.copy(loading = false, error = r.message) }
        }
    }
    fun save(next: TaxSettings, onDone: () -> Unit = {}) = viewModelScope.launch {
        _s.update { it.copy(saving = true, error = null) }
        when (val r = repo.updateTaxSettings(next)) {
            is Result.Success -> { _s.update { it.copy(saving = false, tax = r.data) }; onDone() }
            is Result.Error -> _s.update { it.copy(saving = false, error = r.message) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaxSettingsScreen(onBack: () -> Unit, vm: TaxSettingsViewModel = hiltViewModel()) {
    val s by vm.state.collectAsState()
    var editing by remember { mutableStateOf<TaxRateOpt?>(null) }   // id "" = new
    var name by remember { mutableStateOf("") }
    var rate by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("Tax Rates", fontWeight = FontWeight.Bold) },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Back") } },
                )
                ShineHairline()
            }
        },
        floatingActionButton = {
            if (!s.loading) AppButton(onClick = { editing = TaxRateOpt("", "", 0.0); name = ""; rate = "" },
                label = "Add Rate", leadingIcon = Icons.Default.Add)
        }
    ) { pad ->
        if (s.loading) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            CRMCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Tax labor", fontWeight = FontWeight.SemiBold)
                        Text("Parts and materials are always taxed. Turn this on to tax labor too.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    AppSwitch(checked = s.tax.laborTaxable, onCheckedChange = { vm.save(s.tax.copy(laborTaxable = it)) })
                }
            }
            Text("Rates by area", fontWeight = FontWeight.SemiBold)
            if (s.tax.rates.isEmpty()) {
                CRMCard { Text("No tax rates yet. Tap Add Rate to create one.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            s.tax.rates.forEach { r ->
                CRMCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable { editing = r; name = r.name; rate = fmtRate(r.rate) }.padding(vertical = 6.dp)) {
                            Text(r.name, fontWeight = FontWeight.SemiBold)
                            Text("${fmtRate(r.rate)}%" + if (r.id == s.tax.defaultRateId) " · Default" else "",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (r.id != s.tax.defaultRateId)
                            AppButton(onClick = { vm.save(s.tax.copy(defaultRateId = r.id)) }, label = "Make default", enabled = !s.saving)
                    }
                }
            }
            Spacer(Modifier.height(72.dp))
        }
    }

    editing?.let { ed ->
        val n = rate.toDoubleOrNull()
        val ok = name.isNotBlank() && n != null && n in 0.0..100.0 && !s.saving
        AlertDialog(
            onDismissRequest = { if (!s.saving) editing = null },
            title = { Text(if (ed.id.isEmpty()) "New Tax Rate" else "Edit Tax Rate") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Area name (e.g. Broward County)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(rate, { rate = it }, label = { Text("Rate (%)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                    if (ed.id.isNotEmpty()) AppButton(onClick = { confirmDelete = true }, label = "Delete rate",
                        labelColor = MaterialTheme.colorScheme.error, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                AppButton(onClick = {
                    val rates = if (ed.id.isEmpty()) s.tax.rates + TaxRateOpt("r${System.currentTimeMillis()}", name.trim(), n!!)
                        else s.tax.rates.map { if (it.id == ed.id) it.copy(name = name.trim(), rate = n!!) else it }
                    vm.save(s.tax.copy(rates = rates)) { editing = null }
                }, label = "Save", enabled = ok, loading = s.saving)
            },
            dismissButton = { AppButton(onClick = { editing = null }, label = "Cancel", enabled = !s.saving) },
        )
    }
    if (confirmDelete) editing?.let { ed ->
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this tax rate?") },
            text = { Text("Estimates that already have tax keep their amounts.") },
            confirmButton = {
                AppButton(onClick = {
                    confirmDelete = false
                    vm.save(s.tax.copy(rates = s.tax.rates.filter { it.id != ed.id },
                        defaultRateId = if (s.tax.defaultRateId == ed.id) null else s.tax.defaultRateId)) { editing = null }
                }, label = "Delete", labelColor = MaterialTheme.colorScheme.error)
            },
            dismissButton = { AppButton(onClick = { confirmDelete = false }, label = "Cancel") },
        )
    }
}
